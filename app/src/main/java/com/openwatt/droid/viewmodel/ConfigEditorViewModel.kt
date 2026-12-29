package com.openwatt.droid.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import com.openwatt.droid.model.CollectionSchema
import com.openwatt.droid.model.SyncItem
import com.openwatt.droid.network.CliClient
import com.openwatt.droid.network.SyncClient
import com.openwatt.droid.network.SyncClientManager
import com.openwatt.droid.model.PropertySchema
import com.openwatt.droid.repository.ServerRepository
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ConfigEditorViewModel(application: Application) : AndroidViewModel(application) {
    private val serverRepository = ServerRepository(application)
    private val cliClient = CliClient()

    private val _saveResult = MutableLiveData<SaveResult?>()
    val saveResult: LiveData<SaveResult?> = _saveResult

    private val _isSaving = MutableLiveData(false)
    val isSaving: LiveData<Boolean> = _isSaving

    /** Every enum loaded so far: enumName -> {displayName -> value} */
    private val _enums = MutableLiveData<Map<String, Map<String, Any>>>(emptyMap())
    val enums: LiveData<Map<String, Map<String, Any>>> = _enums

    private val _refLoaded = MutableLiveData<Pair<String, List<String>>>()
    val refLoaded: LiveData<Pair<String, List<String>>> = _refLoaded

    /** Emits updated item from the sync store (for refreshing non-dirty fields) */
    private val _liveItem = MutableLiveData<SyncItem?>()
    val liveItem: LiveData<SyncItem?> = _liveItem

    private val _commentResult = MutableLiveData<SaveResult?>()
    val commentResult: LiveData<SaveResult?> = _commentResult

    private var serverId: String? = null
    private var schema: CollectionSchema? = null
    private var itemHandle: Long? = null
    private var itemType: String? = null
    private var itemName: String? = null
    private var itemPattern: String? = null
    private var syncClient: SyncClient? = null

    /** Read-only traffic/rate fields charted in the editor (auto-detected). */
    private var chartKeys: List<String> = emptyList()
    /** Rate-history ring buffers for the open item: fieldKey -> samples. */
    private val rateHistory = mutableMapOf<String, FloatArray>()
    private var sampleJob: Job? = null

    private val _rateHistoryVersion = MutableLiveData(0L)
    val rateHistoryVersion: LiveData<Long> = _rateHistoryVersion

    private val storeObserver = Observer<Map<Long, SyncItem>> { snapshot ->
        val handle = itemHandle
        var item = handle?.let { snapshot[it] }
        if (item == null) {
            // Handles are session-scoped: after a reconnect the item comes
            // back under a fresh handle. Re-acquire it by (type, name).
            val type = itemType
            val name = itemName
            if (type != null && name != null) {
                item = snapshot.values.firstOrNull { it.type == type && it.name == name }
                if (item != null) itemHandle = item.handle
            }
        }
        // Track renames so later writes (comment, save) still resolve.
        item?.name?.let { itemName = it }
        _liveItem.value = item
    }

    fun initialize(serverId: String, schema: CollectionSchema) {
        this.serverId = serverId
        this.schema = schema
        val server = serverRepository.getServer(serverId) ?: return
        syncClient = SyncClientManager.get(server)

        // Auto-detect chartable traffic metrics: read-only numeric/quantity
        // fields that look like a rate or a timing/back-pressure measure.
        chartKeys = schema.properties.entries
            .filter { (key, prop) -> isChartable(key, prop) }
            .map { it.key }
    }

    private fun isChartable(key: String, prop: PropertySchema): Boolean {
        if (!prop.isReadOnly) return false
        val type = prop.primaryType
        val numeric = type == "num" || type == "int" || type == "uint" || type.startsWith("q_")
        if (!numeric) return false
        val k = key.lowercase()
        if (k.endsWith("-max")) return false
        return k.endsWith("-rate") || k.contains("queue") || k.contains("service") ||
            k.contains("backpressure") || k.contains("back-pressure") || k.contains("latency")
    }

    /**
     * Start observing live updates for a single item. Installs a narrow
     * `=<type>:<name>` subscription so the server only pushes updates for
     * this one item while the editor is open (`=` pins the exact concrete
     * type). Identity is (type, name) — the session [handle] is only a
     * fast-path key that a reconnect invalidates; the store observer
     * re-acquires the fresh handle by name. Idempotent against repeat
     * calls for the same item (the fragment currently calls twice).
     *
     * NOTE: the pattern is stable only until a rename — renaming an item
     * while it's open in the editor orphans this sub (same limitation as
     * the web client's editor windows).
     */
    fun startObserving(handle: Long, type: String, name: String?) {
        if (itemHandle == handle && itemPattern != null) return
        stopObserving()
        itemHandle = handle
        itemType = type
        itemName = name
        val client = syncClient ?: return
        _liveItem.value = client.store.getItem(handle)
        val pattern = if (name != null) "=$type:$name" else "$type:*"
        itemPattern = pattern
        client.subscribe(pattern)
        client.store.items.observeForever(storeObserver)
        startRateSampling()
    }

    fun stopObserving() {
        sampleJob?.cancel()
        sampleJob = null
        val client = syncClient ?: return
        client.store.items.removeObserver(storeObserver)
        itemPattern?.let { client.unsubscribe(it) }
        itemPattern = null
    }

    /**
     * Sample the open item's chartable fields on a fixed cadence so the ring
     * buffers stay on an even time axis (sync pushes arrive at arbitrary rates).
     */
    private fun startRateSampling() {
        sampleJob?.cancel()
        if (chartKeys.isEmpty()) return
        rateHistory.clear()
        sampleJob = viewModelScope.launch {
            while (true) {
                delay(ConfigListViewModel.SAMPLE_INTERVAL_MS)
                recordSample()
            }
        }
    }

    private fun recordSample() {
        val handle = itemHandle ?: return
        val item = syncClient?.store?.getItem(handle) ?: return
        val size = ConfigListViewModel.HISTORY_SIZE
        for (key in chartKeys) {
            val value = extractNumericValue(item.properties[key]) ?: continue
            val buf = rateHistory.getOrPut(key) { FloatArray(size) }
            System.arraycopy(buf, 1, buf, 0, size - 1)
            buf[size - 1] = value
            rateHistory[key] = buf
        }
        _rateHistoryVersion.value = (_rateHistoryVersion.value ?: 0) + 1
    }

    private fun extractNumericValue(value: Any?): Float? = when (value) {
        is Number -> value.toFloat()
        is Map<*, *> -> (value["q"] as? Number)?.toFloat()
        else -> null
    }

    /** Rate-history ring buffers for the open item, keyed by field. */
    fun getRateHistory(): Map<String, FloatArray> = rateHistory

    fun currentItem(): SyncItem? = itemHandle?.let { syncClient?.store?.getItem(it) }

    override fun onCleared() {
        super.onCleared()
        stopObserving()
    }

    /**
     * Create an item: send `create{type, props}` over the sync socket; the
     * matching `bind{seq}` installs the proxy and returns the new CID. Settings
     * that are left out get the server's defaults.
     */
    fun create(values: Map<String, Any?>) = launchSave { client ->
        val typeName = schema?.typeName.orEmpty()
        if (typeName.isEmpty()) return@launchSave SaveResult.Error("Schema has no type name")
        val blank = missingValues(values, schema)
        if (blank.isNotEmpty()) return@launchSave SaveResult.Refused(blank.associateWith { "can't be blank" })
        val props = values.entries
            .filter { (k, v) -> k != "flags" && k != "_originalName" && v != null }
            .associate { (k, v) -> k to wireValue(typeOf(k), v) }

        client.create(typeName, props).fold(
            onSuccess = { SaveResult.Success },
            onFailure = { SaveResult.Error(it.message ?: "Failed to add item") },
        )
    }

    /**
     * Send the settings the user changed: a set, or a reset for one that was
     * cleared. All are sent at once, in order, and each is answered.
     */
    fun saveChanges(changes: Map<String, Any?>) = launchSave { client ->
        val handle = itemHandle ?: return@launchSave SaveResult.Error("No target item")
        val writes = writeOrder(changes, schema)
        val results = coroutineScope {
            writes.map { (key, value) ->
                // Undispatched, so each is sent before the next one starts.
                async(start = CoroutineStart.UNDISPATCHED) {
                    if (value == "") client.resetProperty(handle, key)
                    else client.setProperty(handle, key, wireValue(typeOf(key), value))
                }
            }.awaitAll()
        }
        val refused = writes.zip(results).mapNotNull { (write, result) ->
            result.exceptionOrNull()?.let { write.first to (it.message ?: "refused") }
        }.toMap()
        if (refused.isEmpty()) SaveResult.Success else SaveResult.Refused(refused)
    }

    private fun launchSave(save: suspend (SyncClient) -> SaveResult) {
        val client = syncClient
        if (client == null) {
            _saveResult.value = SaveResult.Error("No sync client")
            return
        }
        viewModelScope.launch {
            _isSaving.value = true
            _saveResult.value = null
            try {
                _saveResult.value = save(client)
            } catch (e: Exception) {
                _saveResult.value = SaveResult.Error(e.message ?: "Save failed")
            } finally {
                _isSaving.value = false
            }
        }
    }

    private fun typeOf(key: String): String? = schema?.properties?.get(key)?.primaryType

    /**
     * Load enum values asynchronously via the sync socket.
     */
    fun loadEnum(enumName: String) {
        if (_enums.value.orEmpty().containsKey(enumName)) return

        val client = syncClient ?: return

        viewModelScope.launch {
            try {
                client.getEnum(enumName).onSuccess { options ->
                    _enums.value = _enums.value.orEmpty() + (enumName to options)
                }
            } catch (_: Exception) {
                // Silently fail — field will show raw value
            }
        }
    }

    /**
     * Load collection item names for reference field suggestions, via the
     * collection's auto-generated `list` command over the sync socket
     * (`result.value` is a plain name array). Falls back to the CLI REST
     * endpoint while the socket is down. Without choices the field still
     * takes a typed name.
     */
    fun loadCollectionRef(refType: String) {
        val server = serverId?.let { serverRepository.getServer(it) } ?: return
        val client = syncClient

        val path = referenceListPath(refType, client?.collectionPaths.orEmpty())

        viewModelScope.launch {
            try {
                val names = client?.cmd("$path/list")?.getOrNull()
                    ?.let { (it.value as? List<*>)?.filterIsInstance<String>() }
                    ?: cliClient.listCollection(server, path).getOrNull()
                        ?.map { it.name }
                    ?: return@launch
                _refLoaded.value = refType to names
            } catch (_: Exception) {
                // Silently fail
            }
        }
    }

    /**
     * Set/clear the comment on an existing item immediately.
     */
    fun setComment(comment: String) {
        val handle = itemHandle ?: return
        val client = syncClient ?: return

        viewModelScope.launch {
            val result = if (comment.isNotEmpty()) client.setProperty(handle, "comment", comment)
                else client.resetProperty(handle, "comment")
            _commentResult.value = result.fold(
                onSuccess = { SaveResult.Success },
                onFailure = { SaveResult.Error(it.message ?: "refused") },
            )
            _commentResult.value = null
        }
    }

    fun clearSaveResult() {
        _saveResult.value = null
    }

    sealed class SaveResult {
        data object Success : SaveResult()
        data class Error(val message: String) : SaveResult()
        /** Changes the server refused, with its message for each property. */
        data class Refused(val messages: Map<String, String>) : SaveResult()
    }
}

/**
 * Coerce a form-field value into the type the sync API expects on the wire.
 * Strings that parse cleanly as numbers/booleans are converted; everything
 * else passes through so the backend can handle unit-suffixed strings etc.
 * An enum member's name stays text even if it looks like a number.
 */
internal fun wireValue(type: String?, value: Any?): Any? {
    if (value !is String || type?.startsWith("enum_") == true) return value
    when (value.lowercase()) {
        "true" -> return true
        "false" -> return false
    }
    value.toLongOrNull()?.let { return it }
    value.toDoubleOrNull()?.let { return it }
    return value
}

/**
 * Where the items a `#type` or `#type[]` reference may name are listed. A
 * collection can sit anywhere in the command tree, so its path comes from the
 * schema. Interface references are typed `iface`, which the schema lists as
 * `interface`.
 */
internal fun referenceListPath(refType: String, collectionPaths: Map<String, String>): String {
    val name = refType.removeSuffix("[]")
    return collectionPaths[name]
        ?: collectionPaths["interface"]?.takeIf { name == "iface" }
        ?: "/$name"
}

/**
 * Settings of a new item whose default was cleared, though only text can be blank.
 * Leaving them out would bring the default back without a word.
 */
internal fun missingValues(values: Map<String, Any?>, schema: CollectionSchema?): Set<String> =
    values.filter { (key, value) ->
        val prop = schema?.properties?.get(key)
        value == "" && !(prop?.primaryType == "str" && prop.default is String)
    }.keys

/**
 * The changes to send, in order. Setting an Ethernet speed or duplex turns
 * negotiation off, so auto-negotiate goes last to have the final say.
 */
internal fun writeOrder(changes: Map<String, Any?>, schema: CollectionSchema?): List<Pair<String, Any?>> =
    changes.toList()
        .filter { (key, _) -> key != "flags" && schema?.properties?.get(key)?.isReadOnly != true }
        .sortedBy { (key, _) -> key == "auto-negotiate" }

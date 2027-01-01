package com.openwatt.droid.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import com.openwatt.droid.model.Device
import com.openwatt.droid.model.DeviceManager
import com.openwatt.droid.network.ModelMirror
import com.openwatt.droid.network.OpenWattClient
import com.openwatt.droid.network.SyncClient
import com.openwatt.droid.network.SyncClientManager
import com.openwatt.droid.repository.ServerRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Drives the Devices tab.
 *
 * Device *structure* still comes from `POST /api/list` on a slow refresh —
 * the model plane's `add` frames carry no component templates (which drive
 * archetype/Switch/DeviceInfo detection), and removal is only visible through
 * a re-list. *Values* ride live model-plane subscriptions: every device
 * holds one narrow pattern for each thing its tile shows, and the device that
 * is open swaps them for a single `device:<id>.**`. Static identity
 * (info elements) is read via one-shot fetches, re-read on every sync attach
 * because a one-shot served nothing if the socket was down at mount.
 */
class DevicesViewModel(application: Application) : AndroidViewModel(application) {
    private val serverRepository = ServerRepository(application)
    private val apiClient = OpenWattClient()
    private val deviceManager = DeviceManager()

    private val _devices = MutableLiveData<List<Device>>(emptyList())
    val devices: LiveData<List<Device>> = _devices

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _error = MutableLiveData<String?>()
    val error: LiveData<String?> = _error

    /**
     * A write that did not succeed, with the value the element last reported.
     * [refused] is false when the write was sent and no answer came, so the
     * node may have applied it.
     */
    data class FailedWrite(
        val deviceId: String,
        val elementPath: String,
        val path: String,
        val reason: String,
        val refused: Boolean,
        val reported: Any?,
        val unit: String?,
    )

    /** The writes that failed, by path: each until it is put away or the same value is written again. */
    private val failed = LinkedHashMap<String, FailedWrite>()
    private val _failedWrites = MutableLiveData<List<FailedWrite>>(emptyList())
    val failedWrites: LiveData<List<FailedWrite>> = _failedWrites

    /** The failure of the write to [path] was put away. */
    fun failureShown(path: String) {
        if (failed.remove(path) != null) _failedWrites.value = failed.values.toList()
    }

    /**
     * Counts the accepted writes where the node applied another value than the
     * one asked for. A switch then shows the tap, not the node's state, and the
     * list has to be drawn again.
     */
    private val _appliedOtherwise = MutableLiveData(0)
    val appliedOtherwise: LiveData<Int> = _appliedOtherwise

    /** False while the live connection to the node is down, so what is shown is the last readings. */
    private val _reachable = MutableLiveData(true)
    val reachable: LiveData<Boolean> = _reachable

    /** The device whose every reading is wanted, if one is open. */
    private var openId: String? = null

    /** The writes sent and not yet answered, by full path. */
    private val pending = mutableSetOf<String>()

    /**
     * For each element, which connection the reading last copied into the
     * devices here came over. It is kept by the same step that copies the
     * reading, and only for a reading that has a value. The mirror starts a
     * new session each time the connection is made or lost, and each of its
     * nodes says which one it was added over. A reading copied from an earlier
     * connection, however late it arrives, carries that earlier session.
     */
    private val shown = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * True when the state shown for this element was copied over the same
     * connection as the node the mirror holds for it now, and that node has a
     * value: the node reported it over the connection as it is now.
     */
    fun isFresh(deviceId: String, elementPath: String): Boolean {
        val path = "$deviceId.$elementPath"
        val held = syncClient?.model?.getNode(path) ?: return false
        return shown[path] == held.session && held.value != null
    }

    /** True while a write to this element is waiting for the node's answer. */
    fun isPending(deviceId: String, elementPath: String) = "$deviceId.$elementPath" in pending

    private var serverId: String? = null
    private var syncClient: SyncClient? = null
    private var listPollingJob: Job? = null
    private var attached = false

    /** Live value feeds, keyed by pattern. */
    private val valueSubs = mutableMapOf<String, ModelMirror.Subscription>()

    /** Coalesced UI refresh after live updates. */
    private var refreshJob: Job? = null
    private var lastConnected: Boolean? = null

    private val mirrorListener = object : ModelMirror.Listener {
        override fun onChange(dirty: Set<ModelMirror.Node>) {
            val nodes = dirty.filter { it.ns == "device" && !it.isDevice }
            val entries = nodes.associate { it.path to mapOf("value" to it.value, "unit" to it.unit) }
            if (entries.isEmpty()) return
            deviceManager.updateValues(entries)
            for (node in nodes) {
                if (entries.getValue(node.path)["value"] != null) shown[node.path] = node.session else shown.remove(node.path)
            }
            scheduleRefresh()
        }
    }

    /**
     * Re-read static identity and re-arm after every sync attach: handles
     * (and one-shot fetches) don't survive the socket, and a fetch that raced
     * a down socket at mount served nothing.
     */
    private val connectedObserver = Observer<Boolean> { connected ->
        val was = lastConnected
        lastConnected = connected
        // No reading shown outlives the connection it came over.
        if (!connected) shown.clear()
        _reachable.value = connected
        if (was == false && connected && attached) {
            viewModelScope.launch { fetchStaticInfo() }
        }
    }

    /** Attach to the live feeds. Idempotent; re-attaches after [stopPolling]. */
    fun initialize(serverId: String) {
        this.serverId = serverId
        if (attached) return
        attached = true

        val server = serverRepository.getServer(serverId) ?: return
        val client = SyncClientManager.get(server)
        syncClient = client
        client.model.addListener(mirrorListener)
        lastConnected = null
        client.connected.observeForever(connectedObserver)

        loadDevices()
    }

    private fun loadDevices() {
        val server = serverId?.let { serverRepository.getServer(it) } ?: return

        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                val structureResult = apiClient.listDevices(server)
                structureResult.onSuccess { structure ->
                    deviceManager.initFromList(structure)
                    fetchStaticInfo()
                    reconcileSubscriptions()
                    _devices.value = deviceManager.getAll()
                    readConstants()
                    startListPolling()
                }.onFailure { e ->
                    _error.value = e.message ?: "Failed to load devices"
                }
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to load devices"
            } finally {
                _isLoading.value = false
            }
        }
    }

    /**
     * One-shot read of the static identity elements (DeviceInfo + switch
     * types). The burst lands in the mirror; fold the values into the device
     * model from there.
     */
    private suspend fun fetchStaticInfo() {
        val client = syncClient ?: return
        val paths = deviceManager.getInfoPaths()
        if (paths.isEmpty()) return
        client.model.fetch(paths.map { "device:$it" })
        applyMirrorValues(paths)
        _devices.value = deviceManager.getAll()
    }

    /** Fold current mirror values for [paths] into the device model. */
    private fun applyMirrorValues(paths: List<String>) {
        val client = syncClient ?: return
        val entries = mutableMapOf<String, Map<String, Any?>>()
        for (path in paths) {
            val node = client.model.getNode(path) ?: continue
            entries[path] = mapOf("value" to node.value, "unit" to node.unit)
        }
        if (entries.isNotEmpty()) deviceManager.updateValues(entries)
    }

    /**
     * Diff the wanted pattern set against the held one. A device holds one
     * narrow pattern for each thing its tile shows: its summary and the state
     * of its switches. The open device holds a single `device:<id>.**` (which
     * subsumes them — and every surviving pattern is re-walked on unsub, so
     * the narrow ones are dropped while it's open).
     * The mirror batches the resulting sub/unsub into one frame each way.
     */
    private fun reconcileSubscriptions() {
        val client = syncClient ?: return
        if (!attached) return
        val wanted = mutableSetOf<String>()
        for (device in deviceManager.getAll()) {
            if (device.id == openId) {
                wanted.add("device:${device.id}.**")
            } else {
                device.getSummaryPaths().forEach { wanted.add("device:$it") }
                device.getSwitchComponents().forEach { wanted.add("device:${device.id}.${it.path}.switch") }
            }
        }

        for (pattern in valueSubs.keys.toList()) {
            if (pattern !in wanted) valueSubs.remove(pattern)?.release()
        }
        for (pattern in wanted) {
            if (pattern !in valueSubs) valueSubs[pattern] = client.model.subscribe(pattern)
        }
    }

    private fun scheduleRefresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            delay(REFRESH_MS)
            _devices.value = deviceManager.getAll()
        }
    }

    /**
     * Slow structure refresh: the model plane has no `gone` verb and its
     * `add` frames carry no component templates, so device addition/removal
     * is only visible through a re-list.
     */
    private fun startListPolling() {
        listPollingJob?.cancel()
        listPollingJob = viewModelScope.launch {
            while (isActive) {
                delay(LIST_REFRESH_MS)
                try {
                    refreshDeviceList()
                } catch (_: Exception) {
                    // Silently continue polling
                }
            }
        }
    }

    /** Detach from the live feeds while the screen is off-stage. */
    fun stopPolling() {
        attached = false
        listPollingJob?.cancel()
        listPollingJob = null
        refreshJob?.cancel()
        refreshJob = null
        valueSubs.values.forEach { it.release() }
        valueSubs.clear()
        syncClient?.model?.removeListener(mirrorListener)
        syncClient?.connected?.removeObserver(connectedObserver)
        syncClient = null
    }

    private suspend fun refreshDeviceList() {
        val server = serverId?.let { serverRepository.getServer(it) } ?: return

        apiClient.listDevices(server).onSuccess { structure ->
            val previousIds = deviceManager.getAll().map { it.id }.toSet()
            // Any structural change matters — not just add/remove. A zigbee
            // device is listed as soon as it joins the mesh, and grows its
            // components when the interview finishes and a profile matches.
            val changed = deviceManager.initFromList(structure)
            val currentIds = deviceManager.getAll().map { it.id }.toSet()

            val added = currentIds - previousIds
            if (changed) {
                // Load static identity for new (or restructured) devices
                val newInfoPaths = (if (added.isNotEmpty()) added else currentIds)
                    .flatMap { id ->
                        val device = deviceManager.get(id)
                        (device?.getInfoPaths() ?: emptyList()) + (device?.getSwitchTypePaths() ?: emptyList())
                    }
                if (newInfoPaths.isNotEmpty()) {
                    syncClient?.model?.fetch(newInfoPaths.map { "device:$it" })
                    applyMirrorValues(newInfoPaths)
                }
                reconcileSubscriptions()
                _devices.value = deviceManager.getAll()
            }
        }
    }

    /** Ask for every reading of one device, or of none. */
    fun open(deviceId: String?) {
        if (openId == deviceId) return
        openId = deviceId
        reconcileSubscriptions()
        readConstants()
    }

    /**
     * Constant/config elements are excluded from the live feed set; read them
     * once each time a device is opened.
     */
    private fun readConstants() {
        val device = openId?.let { deviceManager.get(it) } ?: return
        viewModelScope.launch {
            val paths = device.getConstantPaths()
            if (paths.isNotEmpty()) {
                syncClient?.model?.fetch(paths.map { "device:$it" })
                applyMirrorValues(paths)
                _devices.value = deviceManager.getAll()
            }
        }
    }

    /** Set an element value; `res` carries the applied value, no read-back. */
    fun setValue(deviceId: String, elementPath: String, newValue: Any) {
        val client = syncClient ?: return
        val fullPath = "$deviceId.$elementPath"

        pending.add(fullPath)
        failureShown(fullPath)
        viewModelScope.launch {
            val answer = client.model.setValue(fullPath, newValue)
            pending.remove(fullPath)
            answer.onSuccess { applied ->
                // The node may have reported again since it answered; show what it says now.
                val reading = client.model.getReading(fullPath)
                val entry = reading?.let { mapOf("value" to it.first, "unit" to it.second) } ?: mapOf("value" to applied)
                deviceManager.updateValues(mapOf(fullPath to entry))
                _devices.value = deviceManager.getAll()
                val current = if (reading != null) reading.first else applied
                if (current != newValue) _appliedOtherwise.value = (_appliedOtherwise.value ?: 0) + 1
            }.onFailure { e ->
                // Say why, then revert UI to actual state. The write is not sent again.
                val device = deviceManager.get(deviceId)
                failed.remove(fullPath)
                failed[fullPath] = FailedWrite(
                    deviceId = deviceId,
                    elementPath = elementPath,
                    path = fullPath,
                    reason = e.message?.takeIf { it.isNotBlank() } ?: "no reason given",
                    refused = e is SyncClient.RequestRefused || e is SyncClient.RequestNotSent,
                    reported = device?.getValue(elementPath),
                    unit = device?.getUnit(elementPath) ?: device?.getElementUnit(elementPath),
                )
                _failedWrites.value = failed.values.toList()
                _devices.value = deviceManager.getAll()
            }
        }
    }

    fun retry() {
        loadDevices()
    }

    override fun onCleared() {
        super.onCleared()
        stopPolling()
    }

    companion object {
        /** Slow structure re-list cadence (matches the web client). */
        private const val LIST_REFRESH_MS = 15_000L

        /** Coalescing window between live-update list rebuilds. */
        private const val REFRESH_MS = 500L
    }
}

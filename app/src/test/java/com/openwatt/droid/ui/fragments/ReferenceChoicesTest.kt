package com.openwatt.droid.ui.fragments

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ListPopupWindow
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.ViewModelProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.openwatt.droid.R
import com.openwatt.droid.model.CollectionSchema
import com.openwatt.droid.model.PropertySchema
import com.openwatt.droid.model.Server
import com.openwatt.droid.network.SyncClientManager
import com.openwatt.droid.repository.ServerRepository
import com.openwatt.droid.ui.config.FieldState
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Drives the real editor against a stand-in node that knows two collections:
 * every interface at `/interface`, and address pools nested at `/protocol/ip/pool`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReferenceChoicesTest {
    private val items = mapOf(
        "/interface" to listOf("ether1", "bridge1"),
        "/protocol/ip/pool" to listOf("lan", "guest"),
    )

    private fun prop(type: String) = PropertySchema(listOf(type), "rw", null, null, null)
    private fun collection(name: String, path: String, vararg props: Pair<String, PropertySchema>) =
        name to CollectionSchema(path, mapOf("name" to prop("str")) + props, true, false, 0, name)

    private val schemas = mapOf(
        collection("interface", "/interface"),
        collection("ip-pool", "/protocol/ip/pool"),
        collection("widget", "/apps/widget", "uplink" to prop("#iface"), "pool" to prop("#ip-pool")),
    )

    private val node = MockWebServer()
    private var socketUp = true
    private val socketFrames = CopyOnWriteArrayList<JsonObject>()
    private val restCommands = CopyOnWriteArrayList<String>()
    private lateinit var server: Server

    private val socket = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val parsed = JsonParser.parseString(text)
            val frames = if (parsed.isJsonArray) parsed.asJsonArray.toList() else listOf(parsed)
            frames.filter { it.isJsonObject }.forEach { answer(webSocket, it.asJsonObject) }
        }

        private fun answer(webSocket: WebSocket, frame: JsonObject) {
            socketFrames += frame
            val reply = mutableMapOf<String, Any?>("seq" to frame.get("seq")?.takeIf { !it.isJsonNull }?.asInt)
            when (kind(frame)) {
                "cmd" -> {
                    reply["kind"] = "result"
                    items[frame.get("text").asString.removeSuffix("/list")]?.let { reply["value"] = it }
                }
                "create" -> {
                    reply["kind"] = "error"
                    reply["text"] = "the stand-in node creates nothing"
                }
                else -> return
            }
            webSocket.send(Gson().toJson(reply))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
    }

    /**
     * The library hands every editor the application it saw first, in a static.
     * Each test has a new application, so a second test would look for its
     * server in the first test's settings and load nothing.
     */
    @Before
    fun forgetLastApplication() {
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("sInstance")
            .apply { isAccessible = true }.set(null, null)
    }

    @Before
    fun startNode() {
        node.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/sync" -> if (socketUp) MockResponse().withWebSocketUpgrade(socket) else MockResponse().setResponseCode(503)
                "/api/health" -> MockResponse().setResponseCode(if (socketUp) 200 else 503)
                "/api/cli/execute" -> {
                    val command = JsonParser.parseString(request.body.readUtf8()).asJsonObject.get("command").asString
                    restCommands += command
                    val names = items[command.removeSuffix("/print --json")].orEmpty()
                    MockResponse().setBody(Gson().toJson(mapOf("output" to "", "result" to names.map { mapOf("name" to it) })))
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        node.start()
        server = ServerRepository(RuntimeEnvironment.getApplication()).addServer("stand-in", node.hostName, node.port)
    }

    @After
    fun stopNode() {
        SyncClientManager.remove(server.id)
        node.shutdown()
    }

    private fun pump(ms: Long = 300) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(10)
        }
    }

    private fun pumpUntil(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            if (System.currentTimeMillis() > end) {
                throw AssertionError("timed out waiting for $what; socket saw $socketFrames, REST saw $restCommands")
            }
            pump(100)
        }
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    /** The editor for a new widget, opened the way the config list opens it. */
    private inner class Editor {
        private val activity = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()
        private val fragment = ConfigEditorFragment.newInstance(server.id, "widget", schemas.getValue("widget"), null)

        init {
            val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)
            activity.supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
            pump()
        }

        private fun field(key: String) = all(fragment.requireView()).first { (it.tag as? FieldState)?.key == key }
        private fun box(key: String) = all(field(key)).filterIsInstance<AutoCompleteTextView>().first()

        fun choices(key: String): List<String> =
            box(key).adapter?.let { a -> (0 until a.count).map { a.getItem(it).toString() } }.orEmpty()

        fun type(key: String, text: String) = all(field(key)).filterIsInstance<EditText>().first().setText(text)

        /** Open the list under the box and tap one of its rows. */
        fun pick(key: String, name: String) {
            val box = box(key)
            box.showDropDown()
            pump(200)
            val popup = AutoCompleteTextView::class.java.getDeclaredField("mPopup")
                .apply { isAccessible = true }.get(box) as ListPopupWindow
            assertTrue("the list did not take the tap", popup.performItemClick(choices(key).indexOf(name)))
            pump(200)
        }

        fun value(key: String) = (field(key).tag as FieldState).getValue()

        fun save() {
            fragment.requireView().findViewById<View>(R.id.btn_save).performClick()
        }
    }

    private fun kind(frame: JsonObject) = frame.get("kind")?.takeIf { !it.isJsonNull }?.asString

    private fun socketCommands() = socketFrames.filter { kind(it) == "cmd" }.map { it.get("text").asString }

    @Test
    fun `interface and nested collection references offer the items the node lists`() {
        val client = SyncClientManager.get(server)
        client.setSchemas(schemas)
        pumpUntil("the sync socket") { client.connected.value == true }

        val editor = Editor()
        pumpUntil("choices") { editor.choices("uplink").isNotEmpty() && editor.choices("pool").isNotEmpty() }

        assertEquals(listOf("bridge1", "ether1"), editor.choices("uplink"))
        assertEquals(listOf("guest", "lan"), editor.choices("pool"))
        assertEquals(setOf("/interface/list", "/protocol/ip/pool/list"), socketCommands().toSet())
        assertEquals(emptyList<String>(), restCommands)

        editor.pick("pool", "guest")
        assertEquals("guest", editor.value("pool"))

        editor.type("uplink", "vlan7")
        assertEquals("vlan7", editor.value("uplink"))

        editor.type("name", "w1")
        editor.save()
        pumpUntil("the create request") { socketFrames.any { kind(it) == "create" } }
        val created = socketFrames.first { kind(it) == "create" }
        assertEquals("widget", created.get("type").asString)
        assertEquals(
            mapOf("name" to "w1", "uplink" to "vlan7", "pool" to "guest"),
            created.getAsJsonObject("props").entrySet().associate { it.key to it.value.asString },
        )
    }

    @Test
    fun `choices come over REST while the sync socket is down`() {
        socketUp = false
        SyncClientManager.get(server).setSchemas(schemas)
        pumpUntil("the refused socket") { node.requestCount > 0 }
        pump(500)

        val editor = Editor()
        pumpUntil("choices") { editor.choices("uplink").isNotEmpty() && editor.choices("pool").isNotEmpty() }

        assertEquals(listOf("bridge1", "ether1"), editor.choices("uplink"))
        assertEquals(listOf("guest", "lan"), editor.choices("pool"))
        assertEquals(setOf("/interface/print --json", "/protocol/ip/pool/print --json"), restCommands.toSet())
        assertEquals(emptyList<String>(), socketCommands())

        editor.pick("uplink", "ether1")
        assertEquals("ether1", editor.value("uplink"))
    }
}

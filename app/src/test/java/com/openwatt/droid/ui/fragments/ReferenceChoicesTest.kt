package com.openwatt.droid.ui.fragments

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.ListPopupWindow
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.ViewModelProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.openwatt.droid.R
import com.openwatt.droid.model.CollectionSchema
import com.openwatt.droid.model.PropertySchema
import com.openwatt.droid.model.Server
import com.openwatt.droid.model.SyncItem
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
 * It also holds one widget, `w0`, whose `ports` are `ether1` then `bridge1`.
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
        collection(
            "widget", "/apps/widget",
            "uplink" to prop("#iface"), "pool" to prop("#ip-pool"), "ports" to prop("#iface[]"),
        ),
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
                "sub" -> {
                    if (frame.get("pattern")?.asString != "=widget:w0") return
                    reply.remove("seq")
                    reply["kind"] = "bind"
                    reply["target"] = W0
                    reply["type"] = "widget"
                    reply["props"] = mapOf("name" to "w0", "flags" to 0, "ports" to listOf("ether1", "bridge1"))
                }
                "set" -> {
                    // The app cites the node's handle plus one; the node answers with its own.
                    reply["kind"] = "set"
                    reply["target"] = frame.get("target").asLong - 1
                    reply["prop"] = frame.get("prop").asString
                    reply["value"] = frame.get("value")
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
    private inner class Editor(item: SyncItem? = null) {
        private val activity = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()
        private val fragment = ConfigEditorFragment.newInstance(server.id, "widget", schemas.getValue("widget"), item)

        init {
            val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)
            activity.supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
            pump()
        }

        private fun field(key: String) = all(fragment.requireView()).first { (it.tag as? FieldState)?.key == key }
        private fun box(key: String) = rows(key).first()

        /** The boxes of a field: one for a reference, one per item for a list. */
        fun rows(key: String) = all(field(key)).filterIsInstance<AutoCompleteTextView>()

        fun choices(key: String): List<String> = choices(box(key))

        fun choices(box: AutoCompleteTextView): List<String> =
            box.adapter?.let { a -> (0 until a.count).map { a.getItem(it).toString() } }.orEmpty()

        private fun buttons(key: String, text: String) =
            all(field(key)).filterIsInstance<Button>().filter { it.text.toString() == text }

        fun add(key: String): AutoCompleteTextView {
            buttons(key, "+ Add").single().performClick()
            return rows(key).last()
        }

        fun remove(key: String, row: Int) {
            buttons(key, "×")[row].performClick()
        }

        fun type(key: String, text: String) = all(field(key)).filterIsInstance<EditText>().first().setText(text)

        /** Open the list under the box and tap one of its rows. */
        fun pick(key: String, name: String) = pick(box(key), name)

        fun pick(box: AutoCompleteTextView, name: String) {
            box.showDropDown()
            pump(200)
            val popup = AutoCompleteTextView::class.java.getDeclaredField("mPopup")
                .apply { isAccessible = true }.get(box) as ListPopupWindow
            assertTrue("the list did not take the tap", popup.performItemClick(choices(box).indexOf(name)))
            pump(200)
        }

        fun value(key: String) = (field(key).tag as FieldState).getValue()

        private fun label(key: String) = all(field(key)).filterIsInstance<TextView>().first { it.tag == "field_label" }

        /** Whether the field's label has the colour of an edited field. */
        fun marked(key: String) = label(key).currentTextColor == ContextCompat.getColor(activity, R.color.purple_500)

        fun labelColors(key: String) = label(key).textColors

        fun save() {
            fragment.requireView().findViewById<View>(R.id.btn_save).performClick()
        }
    }

    private fun kind(frame: JsonObject) = frame.get("kind")?.takeIf { !it.isJsonNull }?.asString

    /** The settings the app wrote, as the node received them. */
    private fun writes() = socketFrames.filter { kind(it) == "set" }.map { it.get("prop").asString to it.get("value").toString() }

    /** The editor for `w0`, once the node has handed it over and the boxes have their choices. */
    private fun editW0(): Editor {
        val client = SyncClientManager.get(server)
        client.setSchemas(schemas)
        pumpUntil("the sync socket") { client.connected.value == true }
        client.subscribe("=widget:w0")
        pumpUntil("w0") { client.store.items.value?.containsKey(W0) == true }
        val editor = Editor(client.store.items.value!!.getValue(W0))
        pumpUntil("choices") {
            editor.choices("pool").isNotEmpty() && editor.rows("ports").let { rows -> rows.size == 2 && rows.all { editor.choices(it).isNotEmpty() } }
        }
        return editor
    }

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

    @Test
    fun `a list of references is edited one row at a time`() {
        val editor = editW0()
        assertEquals(listOf("ether1", "bridge1"), editor.rows("ports").map { it.text.toString() })
        editor.rows("ports").forEach { assertEquals(listOf("bridge1", "ether1"), editor.choices(it)) }

        editor.remove("ports", 0)
        val typed = editor.add("ports")
        assertEquals(listOf("bridge1", "ether1"), editor.choices(typed))
        typed.setText("vlan7")
        editor.pick(editor.add("ports"), "ether1")
        assertEquals(listOf("bridge1", "vlan7", "ether1"), editor.value("ports"))

        editor.save()
        pumpUntil("the write") { writes().isNotEmpty() }
        pump()
        assertEquals(listOf("ports" to """["bridge1","vlan7","ether1"]"""), writes())
    }

    @Test
    fun `the label of a list follows each edit and its undoing`() {
        val editor = editW0()
        val unedited = editor.labelColors("ports")
        assertFalse(editor.marked("ports"))

        val first = editor.rows("ports")[0]
        first.setText("vlan7")
        assertTrue("typing", editor.marked("ports"))
        first.setText("ether1")
        assertSame("typing the old name back", unedited, editor.labelColors("ports"))

        val second = editor.rows("ports")[1]
        editor.pick(second, "ether1")
        assertTrue("picking", editor.marked("ports"))
        editor.pick(second, "bridge1")
        assertSame("picking the old name back", unedited, editor.labelColors("ports"))

        val blank = editor.add("ports")
        assertSame("a blank row", unedited, editor.labelColors("ports"))
        blank.setText("vlan7")
        assertTrue("filling the blank row", editor.marked("ports"))
        blank.setText("")
        assertSame("emptying it again", unedited, editor.labelColors("ports"))

        blank.setText("vlan7")
        editor.save()
        pumpUntil("the write") { writes().isNotEmpty() }
        pump()
        assertEquals(listOf("ports" to """["ether1","bridge1","vlan7"]"""), writes())
    }

    @Test
    fun `the label of a text field follows an edit and its undoing`() {
        val editor = editW0()
        val unedited = editor.labelColors("name")
        assertFalse(editor.marked("name"))

        editor.type("name", "w9")
        assertTrue("typing", editor.marked("name"))
        editor.type("name", "w0")
        assertSame("typing the old name back", unedited, editor.labelColors("name"))
    }

    @Test
    fun `an emptied list is sent as an empty list`() {
        val editor = editW0()
        editor.remove("ports", 0)
        editor.remove("ports", 0)
        assertEquals(emptyList<String>(), editor.value("ports"))

        editor.save()
        pumpUntil("the write") { writes().isNotEmpty() }
        pump()
        assertEquals(listOf("ports" to "[]"), writes())
    }

    @Test
    fun `an untouched list is not sent`() {
        val editor = editW0()
        editor.pick("pool", "lan")

        editor.save()
        pumpUntil("the write") { writes().isNotEmpty() }
        pump()
        assertEquals(listOf("pool" to "\"lan\""), writes())
    }

    @Test
    fun `a new item is created with the list that was built`() {
        val client = SyncClientManager.get(server)
        client.setSchemas(schemas)
        pumpUntil("the sync socket") { client.connected.value == true }

        val editor = Editor()
        assertEquals(emptyList<AutoCompleteTextView>(), editor.rows("ports"))
        val row = editor.add("ports")
        pumpUntil("choices") { editor.choices(row).isNotEmpty() }
        editor.pick(row, "ether1")
        editor.type("name", "w1")

        editor.save()
        pumpUntil("the create request") { socketFrames.any { kind(it) == "create" } }
        val props = socketFrames.first { kind(it) == "create" }.getAsJsonObject("props")
        assertEquals(
            mapOf("name" to "\"w1\"", "ports" to """["ether1"]"""),
            props.entrySet().associate { it.key to it.value.toString() },
        )
    }

    private companion object {
        /** The node's handle for `w0`. */
        const val W0 = 56L
    }
}

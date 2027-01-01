package com.openwatt.droid.ui.fragments

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.ViewModelProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.openwatt.droid.R
import com.openwatt.droid.model.Server
import com.openwatt.droid.model.ValueFormatter
import com.openwatt.droid.network.ModelMirror
import com.openwatt.droid.network.SyncClientManager
import com.openwatt.droid.repository.ServerRepository
import com.openwatt.droid.theme.ThemedToggle
import com.openwatt.droid.viewmodel.DevicesViewModel
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
 * Drives the real Devices screen against a stand-in node with one device, `car`.
 * The device list says its `charge.setpoint` can be written. The node has since
 * made it read-only: it reports 16 A and refuses every write. It also refuses to
 * turn off the car's `socket` switch, which it reports as on. [onWrite] can make
 * it take a write and say nothing, close the connection instead of answering,
 * accept the write, or accept it but keep the switch on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefusedWriteTest {
    private val deviceList = mapOf(
        "car" to mapOf(
            "components" to mapOf(
                "charge" to mapOf(
                    "elements" to mapOf("setpoint" to mapOf("name" to "Setpoint", "unit" to "A", "access" to "rw")),
                ),
                "socket" to mapOf(
                    "template" to "Switch",
                    "elements" to mapOf("switch" to mapOf("name" to "Switch", "access" to "rw")),
                ),
            ),
        ),
    )

    private val node = MockWebServer()
    private var onWrite = "refuse"

    /** The state of the car's switch on the node, which it reports whenever it is asked. */
    private var socketOn = true
    private var acksClose = true

    /** True while the node takes no connection. */
    private var down = false

    /** True while the node, asked for the car, names its switch but keeps the switch's state to itself. */
    private var holdsSwitch = false

    /** Sends what the node last held back. */
    @Volatile
    private var release: (() -> Unit)? = null
    private val socketFrames = CopyOnWriteArrayList<JsonObject>()
    private lateinit var server: Server

    private val connections = CopyOnWriteArrayList<WebSocket>()

    private val socket = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            connections += webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val parsed = JsonParser.parseString(text)
            val frames = if (parsed.isJsonArray) parsed.asJsonArray.toList() else listOf(parsed)
            frames.filter { it.isJsonObject }.forEach { answer(webSocket, it.asJsonObject) }
        }

        private fun answer(webSocket: WebSocket, frame: JsonObject) {
            socketFrames += frame
            val seq = frame.get("seq")?.takeIf { !it.isJsonNull }?.asInt ?: return
            fun send(reply: Map<String, Any?>) = webSocket.send(Gson().toJson(reply))
            when (kind(frame)) {
                "sub" -> {
                    val wantsCar = frame.getAsJsonArray("patterns").any { it.asString.startsWith("device:car") }
                    if (wantsCar) {
                        send(
                            mapOf(
                                "kind" to "add", "h" to 2, "path" to "device:car.charge.setpoint",
                                "class" to "element", "access" to "read", "v" to 16,
                            ),
                        )
                        val reportSwitch = {
                            send(
                                mapOf(
                                    "kind" to "add", "h" to 4, "path" to "device:car.socket.switch",
                                    "class" to "element", "access" to "read_write", "v" to socketOn,
                                ),
                            )
                            Unit
                        }
                        if (holdsSwitch) {
                            // The switch is named with no value; its state follows only when released.
                            send(
                                mapOf(
                                    "kind" to "add", "h" to 4, "path" to "device:car.socket.switch",
                                    "class" to "element", "access" to "read_write",
                                ),
                            )
                            release = {
                                send(mapOf("kind" to "val", "h" to 4, "s" to listOf(listOf(System.currentTimeMillis(), socketOn))))
                                Unit
                            }
                        } else {
                            reportSwitch()
                        }
                    }
                    send(mapOf("kind" to "res", "seq" to seq))
                }
                "set" -> when (onWrite) {
                    "refuse" -> send(mapOf("kind" to "err", "seq" to seq, "code" to "denied", "text" to REASON))
                    "refuse when released" -> release = {
                        send(mapOf("kind" to "err", "seq" to seq, "code" to "denied", "text" to REASON))
                        Unit
                    }
                    "drop" -> webSocket.close(1001, "going away")
                    "accept" -> {
                        // Only the answer carries the new state: the node reports nothing more.
                        socketOn = frame.get("value").asBoolean
                        send(mapOf("kind" to "res", "seq" to seq, "value" to socketOn))
                    }
                    "keep" -> send(mapOf("kind" to "res", "seq" to seq, "value" to socketOn))
                    // The node accepts, and in the same message reports the switch on again.
                    "accept, then on again" -> webSocket.send(
                        Gson().toJson(
                            listOf(
                                mapOf("kind" to "res", "seq" to seq, "value" to frame.get("value").asBoolean),
                                mapOf("kind" to "val", "h" to 4, "s" to listOf(listOf(System.currentTimeMillis(), true))),
                            ),
                        ),
                    )
                    // The node answers with the number asked for, in another unit.
                    "accept the number in milliamps" -> send(
                        mapOf("kind" to "res", "seq" to seq, "value" to mapOf("q" to frame.get("value").asNumber, "u" to "mA")),
                    )
                    // The node reports the old setpoint, then answers in another unit.
                    "accept in milliamps" -> webSocket.send(
                        Gson().toJson(
                            listOf(
                                mapOf("kind" to "val", "h" to 2, "s" to listOf(listOf(System.currentTimeMillis(), 16))),
                                mapOf("kind" to "res", "seq" to seq, "value" to mapOf("q" to 8000, "u" to "mA")),
                            ),
                        ),
                    )
                    else -> Unit
                }
                else -> send(mapOf("kind" to "res", "seq" to seq))
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (acksClose) webSocket.close(code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
    }

    /**
     * The library hands every screen the application it saw first, in a static.
     * Each test has a new application, so a later test would look for its
     * server in an earlier test's settings and load nothing.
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
                "/sync" -> if (down) MockResponse().setResponseCode(503) else MockResponse().withWebSocketUpgrade(socket)
                "/api/health" -> MockResponse().setResponseCode(200)
                "/api/list" -> MockResponse().setBody(Gson().toJson(deviceList))
                else -> MockResponse().setResponseCode(404)
            }
        }
        node.start()
        server = ServerRepository(RuntimeEnvironment.getApplication()).addServer("stand-in", node.hostName, node.port)
    }

    @After
    fun stopNode() {
        SyncClientManager.remove(server.id)
        // A connection left half closed would keep the node from stopping.
        connections.forEach { it.close(1000, null) }
        node.shutdown()
    }

    private fun kind(frame: JsonObject) = frame.get("kind")?.takeIf { !it.isJsonNull }?.asString

    private fun writes() = socketFrames.filter { kind(it) == "set" }

    private fun pump(ms: Long = 300) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(10)
        }
    }

    private fun pumpUntil(what: String, seconds: Int = 10, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            if (System.currentTimeMillis() > end) {
                throw AssertionError("timed out waiting for $what; socket saw $socketFrames; screen shows ${texts()}")
            }
            pump(100)
        }
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private lateinit var screen: View
    private lateinit var page: DevicesFragment

    /** Every view of the screen, laid out as on an upright phone, where an open device covers the list. */
    private fun views(): List<View> {
        screen.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY),
        )
        screen.layout(0, 0, 400, 4000)
        return all(screen)
    }

    private fun texts() = views().filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotEmpty() }

    /** The setpoint's row among the car's readings: its label, then its value. */
    private fun tile(): ViewGroup? = views().firstOrNull { it.tag == "row:charge.setpoint" } as? ViewGroup

    private fun tileTexts() = tile()?.let { all(it) }.orEmpty().filterIsInstance<TextView>().map { it.text.toString() }

    private fun tagged(tag: String): View? = views().firstOrNull { it.tag == tag }

    /** The failure the screen tells, as its title and its words: in a notice, or in the box the value was typed in. */
    private fun failure(): Pair<String, String>? {
        val title = tagged("failure-title") as? TextView ?: return null
        return title.text.toString() to (tagged("failure-text") as TextView).text.toString()
    }

    /** Open the setpoint's box, type [value] and save it. */
    private fun saveSetpoint(value: String) {
        tile()!!.performClick()
        pump()
        (tagged("edit-box") as EditText).setText(value)
        tagged("edit-save")!!.performClick()
    }

    /** The switch on the car's own page. The one on its tile in the list is covered. */
    private fun toggle() = views().filterIsInstance<ThemedToggle>().singleOrNull { it.contentDescription == "Socket" }

    /** Open the Devices screen, the car, and the readings of its `charge` part, and wait for what the node reports. */
    private fun openCar() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()
        val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
        activity.setContentView(container)
        val fragment = DevicesFragment.newInstance(server.id).also { page = it }
        activity.supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
        screen = fragment.requireView()

        pumpUntil("the car's tile") { views().any { it.tag == "tile:car" } }
        views().first { it.tag == "tile:car" }.performClick()
        pumpUntil("the car's readings") { views().any { it.tag == "group:charge" } }
        views().first { it.tag == "group:charge" }.performClick()
        pumpUntil("the setpoint tile with its value") { tileTexts().size == 2 && tileTexts()[1] != "--" }
        pumpUntil("the switch, on") { toggle()?.isChecked == true }
    }

    @Test
    fun `a refused write shows the node's reason and the value still reported`() {
        openCar()

        // The device list still calls the setpoint writable, so the row offers to change it.
        assertEquals("Setpoint", tileTexts()[0])
        val reported = tileTexts()[1]
        assertTrue("the row shows $reported", reported.startsWith("16"))
        assertEquals("Change Setpoint, now $reported", tile()!!.contentDescription.toString())

        saveSetpoint("32")

        // The box the value was typed in says so itself, and stays open with what was typed.
        pumpUntil("the refusal") { failure() != null }
        assertEquals("Not changed" to "car.charge.setpoint: $REASON\n\nIt still reports $reported.", failure())
        assertNull("the box tells it, so no notice does", tagged("failure"))
        assertEquals("32", (tagged("edit-box") as EditText).text.toString())

        // The write went once and is not sent again; leaving the box shows the reported value.
        pump(1500)
        assertEquals(listOf("32"), writes().map { it.get("value").toString() })
        tagged("edit-cancel")!!.performClick()
        pump()
        assertNull(tagged("edit-box"))
        assertNull(failure())
        assertEquals(reported, tileTexts()[1])
    }

    @Test
    fun `a refused switch goes back to the state still reported`() {
        openCar()

        toggle()!!.performClick()
        pumpUntil("the refusal") { failure() != null }
        assertEquals("Not changed" to "car.socket.switch: $REASON\n\nIt still reports on.", failure())
        // The notice stays until it is put away.
        pump(1500)
        assertEquals("Not changed", failure()?.first)
        tagged("failure-dismiss")!!.performClick()
        pump()
        assertNull(failure())

        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertEquals("the switch shows what the node reports", true, toggle()!!.isChecked)
    }

    @Test
    fun `a write with no answer is called unconfirmed and is not sent again`() {
        onWrite = "silent"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        pumpUntil("the message, once the app stops waiting", seconds = 20) { failure() != null }
        assertEquals(
            "Not confirmed" to "car.socket.switch: request timed out\n\nThe node may have made the change. It last reported on.",
            failure(),
        )
        tagged("failure-dismiss")!!.performClick()

        pump(1500)
        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertEquals("the switch shows what the node last reported", true, toggle()!!.isChecked)
    }

    @Test
    fun `a switch the node accepts changes without a message`() {
        onWrite = "accept"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        // Longer than the app waits for an answer, so a missed answer would show.
        pump(12_000)
        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertNull(failure())
        assertEquals("the node saw $socketFrames", false, toggle()!!.isChecked)

        // The tap alone turns the switch off on screen. A second tap asks for on
        // only if the screen took the node's answer; otherwise it would ask for off again.
        toggle()!!.performClick()
        pumpUntil("the second write") { writes().size == 2 }
        assertEquals(listOf("false", "true"), writes().map { it.get("value").toString() })
    }

    @Test
    fun `a switch the node accepts but keeps on goes back to on without a message`() {
        onWrite = "keep"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        pumpUntil("the switch, back on") { toggle()?.isChecked == true }
        pump(12_000)
        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertEquals(true, toggle()!!.isChecked)
        assertNull(failure())
    }

    @Test
    fun `a state the node reports after its answer is the one shown`() {
        onWrite = "accept, then on again"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        pumpUntil("the switch, back on") { toggle()?.isChecked == true }
        pump(1500)
        assertEquals(true, toggle()!!.isChecked)
        assertEquals(true, SyncClientManager.get(server).model.getReading("car.socket.switch")?.first)
        assertNull(failure())

        // The next tap asks for off, as the switch is on.
        toggle()!!.performClick()
        pumpUntil("the second write") { writes().size == 2 }
        assertEquals(listOf("false", "false"), writes().map { it.get("value").toString() })
    }

    @Test
    fun `an answer in another unit is shown with that unit`() {
        onWrite = "accept in milliamps"
        openCar()

        saveSetpoint("8")
        pumpUntil("the write") { writes().isNotEmpty() }
        // Long enough for the report that came before the answer to be passed on.
        pump(1500)
        assertNull("the box closed on the node's answer", tagged("edit-box"))
        assertNull(failure())

        val reading = SyncClientManager.get(server).model.getReading("car.charge.setpoint")
        assertEquals(8000.0, (reading?.first as Number).toDouble(), 0.0)
        assertEquals("mA", reading.second)
        val inMilliamps = ValueFormatter.format(8000, "default", "mA")
        assertNotEquals(inMilliamps, ValueFormatter.format(8000, "default", ""))
        assertNotEquals(inMilliamps, ValueFormatter.format(8000, "default", "A"))
        assertEquals(inMilliamps, tileTexts()[1])
        assertEquals(1, writes().size)
    }

    @Test
    fun `an answer with the same number in another unit is shown with that unit`() {
        onWrite = "accept the number in milliamps"
        openCar()
        val before = tileTexts()[1]

        saveSetpoint("16")
        pumpUntil("the write") { writes().isNotEmpty() }
        pump(1500)
        assertNull("the box closed on the node's answer", tagged("edit-box"))

        val reading = SyncClientManager.get(server).model.getReading("car.charge.setpoint")
        assertEquals(16.0, (reading?.first as Number).toDouble(), 0.0)
        assertEquals("mA", reading.second)
        val inMilliamps = ValueFormatter.format(16, "default", "mA")
        assertNotEquals(inMilliamps, before)
        assertEquals(inMilliamps, tileTexts()[1])
        assertEquals(1, writes().size)
    }

    @Test
    fun `a write after the connection is lost is called unconfirmed and is not sent again`() {
        onWrite = "drop"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the message") { failure() != null }
        assertEquals(
            "Not confirmed" to "car.socket.switch: disconnected\n\nThe node may have made the change. It last reported on.",
            failure(),
        )
        tagged("failure-dismiss")!!.performClick()

        // The app connects again and asks for the car again, but does not repeat the write.
        pumpUntil("the app to connect again") { socketFrames.count { kind(it) == "sub" } > subscriptionsBeforeWrite() }
        pump(1500)
        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertEquals("the switch shows what the node reports", true, toggle()!!.isChecked)
    }

    @Test
    fun `a write the closing socket would not take is called not changed`() {
        openCar()

        // Close the app's socket from its own side. The node does not acknowledge,
        // so the app still holds the socket, which now takes no more frames.
        acksClose = false
        val client = SyncClientManager.get(server)
        val socket = client.javaClass.getDeclaredField("ws").apply { isAccessible = true }.get(client) as WebSocket
        assertTrue(socket.close(1000, "closing"))

        toggle()!!.performClick()
        pumpUntil("the message") { failure() != null }
        assertEquals("Not changed" to "car.socket.switch: sync socket is closing\n\nIt still reports on.", failure())
        tagged("failure-dismiss")!!.performClick()

        pump(1500)
        assertEquals(emptyList<JsonObject>(), writes())
        assertEquals("the switch shows what the node reports", true, toggle()!!.isChecked)
    }

    /** How many subscriptions the node had seen when the first write arrived. */
    private fun subscriptionsBeforeWrite() =
        socketFrames.takeWhile { kind(it) != "set" }.count { kind(it) == "sub" }

    @Test
    fun `while the node is out of reach the switch cannot be used, and it comes back with what the node then reports`() {
        onWrite = "accept"
        openCar()

        // The node goes away and takes no new connection. The last state stays on show, and a press sends nothing.
        down = true
        connections.forEach { it.close(1001, "going away") }
        pumpUntil("the switch, out of use") { toggle()?.isEnabled == false }
        assertEquals(true, toggle()!!.isChecked)
        toggle()!!.performClick()
        pump(3000)
        assertEquals(emptyList<JsonObject>(), writes())
        assertEquals(false, toggle()!!.isEnabled)

        // It comes back with the switch off, and is slow to say so: it names the switch with no state. The link
        // is up, but the switch does not show what the node holds, so it cannot be pressed, and sends nothing.
        socketOn = false
        holdsSwitch = true
        val asked = socketFrames.count { kind(it) == "sub" }
        down = false
        pumpUntil("the app to connect again and ask for the car", seconds = 30) { release != null && socketFrames.count { kind(it) == "sub" } > asked }
        pump(2000)
        assertEquals(false, toggle()!!.isEnabled)
        toggle()!!.performClick()
        pump(1000)
        assertEquals(emptyList<JsonObject>(), writes())

        // The node reports the switch's state: it shows off, can be used again, and a press asks for on.
        holdsSwitch = false
        release!!.invoke()
        pumpUntil("the switch, in use again and off") { toggle()?.isEnabled == true && toggle()?.isChecked == false }
        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        assertEquals(listOf("true"), writes().map { it.get("value").toString() })
    }

    @Test
    fun `a refusal that comes after the value's group was closed is told by the page, and the write is not sent again`() {
        onWrite = "refuse when released"
        openCar()
        val reported = tileTexts()[1]

        saveSetpoint("32")
        pumpUntil("the write") { writes().isNotEmpty() }
        assertEquals(false, (tagged("edit-box") as EditText).isEnabled)

        // The group is closed while the node has not answered, which takes the box off the page.
        tagged("group:charge")!!.performClick()
        pump()
        assertNull(tagged("edit-box"))
        assertNull(failure())

        release!!.invoke()
        pumpUntil("the refusal") { failure() != null }
        assertTrue("a notice tells it", tagged("failure") != null)
        assertEquals("Not changed" to "car.charge.setpoint: $REASON\n\nIt still reports $reported.", failure())
        pump(1500)
        assertEquals(listOf("32"), writes().map { it.get("value").toString() })
    }

    @Test
    fun `two changes that were not taken are both told until each is put away`() {
        openCar()
        val reported = tileTexts()[1]
        val setpoint = "car.charge.setpoint: $REASON\n\nIt still reports $reported."
        val switch = "car.socket.switch: $REASON\n\nIt still reports on."
        fun told() = views().filter { it.tag == "failure-text" }.map { (it as TextView).text.toString() }.toSet()

        saveSetpoint("32")
        pumpUntil("the first refusal") { told() == setOf(setpoint) }
        toggle()!!.performClick()
        pumpUntil("both refusals") { told().size == 2 }
        assertEquals(setOf(setpoint, switch), told())
        // The box still tells its own; a notice tells the switch's.
        assertEquals(1, views().count { it.tag == "failure" })
        assertEquals("32", (tagged("edit-box") as EditText).text.toString())

        // Each is put away on its own.
        tagged("failure-dismiss")!!.performClick()
        pump()
        assertEquals(setOf(setpoint), told())
        tagged("edit-cancel")!!.performClick()
        pump()
        assertTrue(told().isEmpty())

        pump(1500)
        assertEquals(listOf("32", "false"), writes().map { it.get("value").toString() })
    }

    @Test
    fun `a reading from before the connection was made again cannot put the switch back in use`() {
        onWrite = "accept"
        openCar()
        val model = SyncClientManager.get(server).model
        val viewModel = ViewModelProvider(page)[DevicesViewModel::class.java]
        val before = model.getNode("car.socket.switch")!!
        assertEquals(true, before.value)
        assertTrue(viewModel.isFresh("car", "socket.switch"))

        // Let every notice of change already on its way be delivered, so the order of what follows is known.
        pump(500)

        // The mirror starts over, as it does when the connection is made again. A notice of change from
        // before the break arrives late, carrying the old reading, and puts on back on the page.
        model.handleClose()
        val listeners = model.javaClass.getDeclaredField("listeners").apply { isAccessible = true }.get(model) as Iterable<*>
        listeners.forEach { (it as ModelMirror.Listener).onChange(setOf(before)) }

        // The node reports the switch off. Until that reaches the page it shows on while the node holds
        // off, so the old reading must not vouch for the switch.
        val report = """{"kind":"add","h":9,"path":"device:car.socket.switch","class":"element","access":"read_write","v":false}"""
        model.handleFrame("add", JsonParser.parseString(report).asJsonObject)
        assertEquals(false, model.getNode("car.socket.switch")!!.value)
        assertEquals(false, viewModel.isFresh("car", "socket.switch"))

        // The new report reaches the page: the switch shows off, can be used, and a press asks for on.
        pumpUntil("the switch, off and in use") { toggle()?.isEnabled == true && toggle()?.isChecked == false }
        assertTrue(viewModel.isFresh("car", "socket.switch"))
        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        assertEquals(listOf("true"), writes().map { it.get("value").toString() })
    }

    private companion object {
        const val REASON = "setpoint is read-only"
    }
}

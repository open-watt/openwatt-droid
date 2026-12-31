package com.openwatt.droid.ui.fragments

import android.app.AlertDialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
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
import com.openwatt.droid.network.SyncClientManager
import com.openwatt.droid.repository.ServerRepository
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
import org.robolectric.shadows.ShadowAlertDialog
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Drives the real Devices screen against a stand-in node with one device, `car`.
 * The device list says its `charge.setpoint` can be written. The node has since
 * made it read-only: it reports 16 A and refuses every write. It also refuses to
 * turn off the car's `socket` switch, which it reports as on. [onWrite] can make
 * it take a write and say nothing, or close the connection instead of answering.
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
    private var acksClose = true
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
                        send(
                            mapOf(
                                "kind" to "add", "h" to 4, "path" to "device:car.socket.switch",
                                "class" to "element", "access" to "read_write", "v" to true,
                            ),
                        )
                    }
                    send(mapOf("kind" to "res", "seq" to seq))
                }
                "set" -> when (onWrite) {
                    "refuse" -> send(mapOf("kind" to "err", "seq" to seq, "code" to "denied", "text" to REASON))
                    "drop" -> webSocket.close(1001, "going away")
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
                "/sync" -> MockResponse().withWebSocketUpgrade(socket)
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

    /** Every view of the screen, after giving the list room to draw its cards. */
    private fun views(): List<View> {
        val list = screen.findViewById<View>(R.id.devices_recycler)
        list.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY),
        )
        list.layout(0, 0, 1080, 4000)
        return all(screen)
    }

    private fun texts() = views().filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotEmpty() }

    /** The setpoint's tile: its label, then its value. */
    private fun tile(): ViewGroup? =
        views().filterIsInstance<TextView>().firstOrNull { it.text.toString().endsWith("Setpoint") }?.parent as? ViewGroup

    private fun tileTexts() = tile()?.let { all(it) }.orEmpty().filterIsInstance<TextView>().map { it.text.toString() }

    private fun toggle() = views().filterIsInstance<CompoundButton>().singleOrNull()

    /** Open the Devices screen and the car's card, and wait for what the node reports. */
    private fun openCar() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()
        val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
        activity.setContentView(container)
        val fragment = DevicesFragment.newInstance(server.id)
        activity.supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
        screen = fragment.requireView()

        pumpUntil("the device card") { views().any { it.id == R.id.card_header } }
        views().first { it.id == R.id.card_header }.performClick()
        pumpUntil("the setpoint tile with its value") { tileTexts().size == 2 && tileTexts()[1] != "--" }
        pumpUntil("the switch, on") { toggle()?.isChecked == true }
    }

    @Test
    fun `a refused write shows the node's reason and the value still reported`() {
        openCar()

        // The device list still calls the setpoint writable, so the tile offers to edit it.
        assertEquals("\u270E Setpoint", tileTexts()[0])
        val reported = tileTexts()[1]
        assertTrue("the tile shows $reported", reported.startsWith("16"))

        tile()!!.performClick()
        pump()
        val edit = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals("Setpoint", shadowOf(edit).title.toString())
        all(shadowOf(edit).view).filterIsInstance<EditText>().single().setText("32")
        edit.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        pumpUntil("the refusal") { ShadowAlertDialog.getLatestAlertDialog() !== edit }
        val refusal = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not changed", refusal.title.toString())
        assertEquals("car.charge.setpoint: $REASON\n\nIt still reports $reported.", refusal.message.toString())

        // The write went once and is not sent again; the tile keeps the reported value.
        pump(1500)
        assertEquals(listOf("32"), writes().map { it.get("value").toString() })
        assertEquals(reported, tileTexts()[1])
    }

    @Test
    fun `a refused switch goes back to the state still reported`() {
        openCar()

        toggle()!!.performClick()
        pumpUntil("the refusal") { ShadowAlertDialog.getLatestAlertDialog() != null }
        val refusal = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not changed", refusal.title.toString())
        assertEquals("car.socket.switch: $REASON\n\nIt still reports on.", refusal.message.toString())
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

        pump(1500)
        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertEquals("the switch shows what the node reports", true, toggle()!!.isChecked)
    }

    @Test
    fun `a write with no answer is called unconfirmed and is not sent again`() {
        onWrite = "silent"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        pumpUntil("the message, once the app stops waiting", seconds = 20) { ShadowAlertDialog.getLatestAlertDialog() != null }
        val message = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not confirmed", message.title.toString())
        assertEquals(
            "car.socket.switch: request timed out\n\nThe node may have made the change. It last reported on.",
            message.message.toString(),
        )
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

        pump(1500)
        assertEquals(listOf("false"), writes().map { it.get("value").toString() })
        assertEquals("the switch shows what the node last reported", true, toggle()!!.isChecked)
    }

    @Test
    fun `a write after the connection is lost is called unconfirmed and is not sent again`() {
        onWrite = "drop"
        openCar()

        toggle()!!.performClick()
        pumpUntil("the message") { ShadowAlertDialog.getLatestAlertDialog() != null }
        val message = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not confirmed", message.title.toString())
        assertEquals(
            "car.socket.switch: disconnected\n\nThe node may have made the change. It last reported on.",
            message.message.toString(),
        )
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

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
        pumpUntil("the message") { ShadowAlertDialog.getLatestAlertDialog() != null }
        val message = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not changed", message.title.toString())
        assertEquals("car.socket.switch: sync socket is closing\n\nIt still reports on.", message.message.toString())
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

        pump(1500)
        assertEquals(emptyList<JsonObject>(), writes())
        assertEquals("the switch shows what the node reports", true, toggle()!!.isChecked)
    }

    /** How many subscriptions the node had seen when the first write arrived. */
    private fun subscriptionsBeforeWrite() =
        socketFrames.takeWhile { kind(it) != "set" }.count { kind(it) == "sub" }

    private companion object {
        const val REASON = "setpoint is read-only"
    }
}

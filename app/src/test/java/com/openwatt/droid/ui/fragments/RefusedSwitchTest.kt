package com.openwatt.droid.ui.fragments

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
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
import org.junit.Assert.assertNull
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
 * Drives the real Home screen against a stand-in node with one device, `kettle`,
 * whose `socket` switch the node reports as on, unless [reportsState] is false.
 * The node refuses a change, accepts it, accepts it but keeps the switch on,
 * or takes it and says nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefusedSwitchTest {
    private val deviceList = mapOf(
        "kettle" to mapOf(
            "components" to mapOf(
                "socket" to mapOf(
                    "template" to "Switch",
                    "elements" to mapOf("switch" to mapOf("name" to "Switch", "access" to "rw")),
                ),
            ),
        ),
    )

    private val node = MockWebServer()
    private var answer = "refuse"
    private var reportsState = true
    private val socketFrames = CopyOnWriteArrayList<JsonObject>()
    private lateinit var server: Server

    private val socket = object : WebSocketListener() {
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
                    val wantsKettle = frame.getAsJsonArray("patterns").any { it.asString.startsWith("device:kettle") }
                    if (wantsKettle && reportsState) {
                        send(
                            mapOf(
                                "kind" to "add", "h" to 2, "path" to "device:kettle.socket.switch",
                                "class" to "element", "access" to "read_write", "v" to true,
                            ),
                        )
                    }
                    send(mapOf("kind" to "res", "seq" to seq))
                }
                "set" -> when (answer) {
                    "refuse" -> send(mapOf("kind" to "err", "seq" to seq, "code" to "denied", "text" to REASON))
                    "accept" -> send(mapOf("kind" to "res", "seq" to seq, "value" to frame.get("value").asBoolean))
                    "keep" -> send(mapOf("kind" to "res", "seq" to seq, "value" to true))
                    else -> false
                }
                else -> send(mapOf("kind" to "res", "seq" to seq))
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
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
        node.shutdown()
    }

    private fun kind(frame: JsonObject) = frame.get("kind")?.takeIf { !it.isJsonNull }?.asString

    private fun writes() = socketFrames.filter { kind(it) == "set" }.map { it.get("value").toString() }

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

    /** Every view of the screen, after giving the grid room to draw its cards. */
    private fun views(): List<View> {
        val grid = screen.findViewById<View>(R.id.switchesRecycler)
        grid.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY),
        )
        grid.layout(0, 0, 1080, 4000)
        return all(screen)
    }

    private fun texts() = views().filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotEmpty() }

    private fun toggle() = views().firstOrNull { it.id == R.id.switchToggle } as? CompoundButton

    /** Open the Home screen and wait for the kettle's switch: on, or off if the node reports no state. */
    private fun openHome() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()
        val container = FragmentContainerView(activity).apply { id = View.generateViewId() }
        activity.setContentView(container)
        val fragment = HomeFragment.newInstance(server.id)
        activity.supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
        screen = fragment.requireView()
        pumpUntil("the switch") { toggle()?.isChecked == reportsState }
    }

    @Test
    fun `a refused switch shows the node's reason and goes back to the state still reported`() {
        openHome()

        toggle()!!.performClick()
        pumpUntil("the refusal") { ShadowAlertDialog.getLatestAlertDialog() != null }
        val refusal = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not changed", refusal.title.toString())
        assertEquals("kettle, Socket: $REASON\n\nIt is still on.", refusal.message.toString())
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

        // The write went once and is not sent again; the switch shows what the node reports.
        pump(1500)
        assertEquals(listOf("false"), writes())
        assertEquals(true, toggle()!!.isChecked)
    }

    @Test
    fun `a switch the node accepts changes without a message`() {
        answer = "accept"
        openHome()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        // Longer than the app waits for an answer, so a missed answer would show.
        pump(12_000)
        assertEquals(listOf("false"), writes())
        assertEquals(false, toggle()!!.isChecked)
        assertNull(ShadowAlertDialog.getLatestAlertDialog())

        // The tap alone turns the switch off on screen. A second tap asks for on
        // only if Home took the node's answer; otherwise it would ask for off again.
        toggle()!!.performClick()
        pumpUntil("the second write") { writes().size == 2 }
        assertEquals(listOf("false", "true"), writes())
    }

    @Test
    fun `a switch the node accepts but keeps on goes back to on without a message`() {
        answer = "keep"
        openHome()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        pumpUntil("the switch, back on") { toggle()?.isChecked == true }
        // Longer than the app waits for an answer, so a missed answer would show.
        pump(12_000)
        assertEquals(listOf("false"), writes())
        assertEquals(true, toggle()!!.isChecked)
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test
    fun `a refused switch that has reported no state is not called on or off`() {
        reportsState = false
        openHome()
        pump(500)

        toggle()!!.performClick()
        pumpUntil("the refusal") { ShadowAlertDialog.getLatestAlertDialog() != null }
        val refusal = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not changed", refusal.title.toString())
        assertEquals("kettle, Socket: $REASON\n\nIts state is not known.", refusal.message.toString())
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

        pump(1500)
        assertEquals(listOf("true"), writes())
        assertEquals(false, toggle()!!.isChecked)
    }

    @Test
    fun `a switch change with no answer is called unconfirmed and is not sent again`() {
        answer = "none"
        openHome()

        toggle()!!.performClick()
        pumpUntil("the write") { writes().isNotEmpty() }
        pumpUntil("the message, once the app stops waiting", seconds = 20) { ShadowAlertDialog.getLatestAlertDialog() != null }
        val message = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals("Not confirmed", message.title.toString())
        assertEquals(
            "kettle, Socket: request timed out\n\nThe node may have made the change. It last reported on.",
            message.message.toString(),
        )
        ShadowAlertDialog.getLatestAlertDialog().dismiss()

        pump(1500)
        assertEquals(listOf("false"), writes())
        assertEquals(true, toggle()!!.isChecked)
    }

    private companion object {
        const val REASON = "socket is locked"
    }
}

package com.openwatt.droid.network

import android.os.Looper
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.openwatt.droid.model.Server
import com.openwatt.droid.repository.ServerRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in node answers a history read as a real one does: the samples in
 * `val` frames that cite the request, then the answer, which carries none.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryReadTest {
    private val node = MockWebServer()
    private val connections = CopyOnWriteArrayList<WebSocket>()
    private lateinit var server: Server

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
            val seq = frame.get("seq")?.takeIf { !it.isJsonNull }?.asInt ?: return
            fun send(reply: Map<String, Any?>) = webSocket.send(Gson().toJson(reply))
            if (frame.has("from")) {
                send(mapOf("kind" to "val", "seq" to seq, "h" to 2, "s" to listOf(listOf(1000, 6), listOf(2000, 10))))
                send(mapOf("kind" to "val", "seq" to seq, "h" to 2, "s" to listOf(listOf(3000, 16))))
            }
            send(mapOf("kind" to "res", "seq" to seq))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
    }

    @Before
    fun startNode() {
        node.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/sync" -> MockResponse().withWebSocketUpgrade(socket)
                "/api/health" -> MockResponse().setResponseCode(200)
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

    @Test
    fun `a history read returns the samples sent before the answer`() {
        val client = SyncClientManager.get(server)
        val end = System.currentTimeMillis() + 10_000
        while (client.connected.value != true) {
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for the connection")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(10)
        }

        val samples = runBlocking { client.history("car.charge.setpoint", from = 1) }.getOrThrow()

        assertEquals(listOf(1000L, 2000L, 3000L), samples.map { it.time })
        assertEquals(listOf(6.0, 10.0, 16.0), samples.map { (it.value as Number).toDouble() })
    }
}

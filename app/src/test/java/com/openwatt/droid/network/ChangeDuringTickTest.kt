package com.openwatt.droid.network

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.openwatt.droid.model.Server
import com.openwatt.droid.repository.ServerRepository
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A stand-in node announces one element, `car.first`, as soon as the app
 * connects, and nothing after it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChangeDuringTickTest {
    private val node = MockWebServer()
    private val connections = CopyOnWriteArrayList<WebSocket>()
    private lateinit var server: Server

    private val socket = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            connections += webSocket
            webSocket.send(Gson().toJson(add(2, "first")))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
    }

    private fun add(handle: Int, element: String) =
        mapOf("kind" to "add", "h" to handle, "path" to "device:car.$element", "v" to 1)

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
    fun `an element announced while listeners hear of a change is told in a further change`() {
        val model = SyncClientManager.get(server).model
        val announced = AtomicBoolean()
        val told = CountDownLatch(1)
        model.addListener(object : ModelMirror.Listener {
            override fun onChange(dirty: Set<ModelMirror.Node>) {
                if (dirty.any { it.path == "car.second" }) told.countDown()
                if (dirty.any { it.path == "car.first" } && announced.compareAndSet(false, true)) {
                    model.handleFrame("add", JsonParser.parseString(Gson().toJson(add(4, "second"))).asJsonObject)
                }
            }
        })

        assertTrue("the second element was never told as changed", told.await(5, TimeUnit.SECONDS))
    }
}

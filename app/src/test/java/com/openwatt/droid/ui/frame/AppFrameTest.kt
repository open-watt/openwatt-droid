package com.openwatt.droid.ui.frame

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.ViewModelProvider
import com.openwatt.droid.R
import com.openwatt.droid.network.SyncClientManager
import com.openwatt.droid.repository.ServerRepository
import com.openwatt.droid.theme.FaceDrawable
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.ui.DashboardActivity
import com.openwatt.droid.ui.devices.DeviceFacts
import com.openwatt.droid.ui.devices.DevicesView
import com.openwatt.droid.ui.fragments.DevicesFragment
import com.openwatt.droid.ui.fragments.HomeFragment
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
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
import org.robolectric.shadows.ShadowWindowManagerGlobal
import java.time.Duration

/** The frame: where the navigation sits, what it shows, and the Appearance sheet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppFrameTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun forgetChoice() {
        context.getSharedPreferences("openwatt.theme", Context.MODE_PRIVATE).edit().clear().commit()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("sInstance")
            .apply { isAccessible = true }.set(null, null)
    }

    private fun activity(): AppCompatActivity = Robolectric.buildActivity(AppCompatActivity::class.java)
        .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()

    private fun frame(host: Context): AppFrame = AppFrame(host).apply {
        setDestinations(DashboardActivity.DESTINATIONS)
        dress(Skin(host, ThemeStore.theme(host)))
    }

    @Test
    fun `the navigation sits where the window has room for it`() {
        assertEquals(AppFrame.Placement.BOTTOM, AppFrame.placementFor(390, 800))
        // a phone on its side
        assertEquals(AppFrame.Placement.STRIP, AppFrame.placementFor(800, 390))
        // a small tablet upright
        assertEquals(AppFrame.Placement.STRIP, AppFrame.placementFor(720, 1100))
        assertEquals(AppFrame.Placement.BOTTOM, AppFrame.placementFor(719, 1100))
        // wider than tall, but tall enough to keep the bar along the bottom
        assertEquals(AppFrame.Placement.BOTTOM, AppFrame.placementFor(700, 600))
        assertEquals(AppFrame.Placement.RAIL, AppFrame.placementFor(1100, 700))
    }

    @Test
    fun `the four pages are offered in the web's order and the current one is marked`() {
        val frame = frame(activity())
        assertEquals(listOf("Home", "Devices", "Energy", "Config"), frame.navLabels())

        val asked = mutableListOf<String>()
        frame.onDestination = { asked += it }
        frame.link("devices")!!.performClick()
        assertEquals(listOf("devices"), asked)
        // The frame shows the place only when it is told the page changed.
        assertNull(frame.current)

        frame.setCurrent("devices")
        assertEquals("Devices", frame.titleShown())
        assertTrue(frame.link("devices")!!.isSelected)
        assertFalse(frame.link("home")!!.isSelected)
        // Signal marks the current place with a bar and stronger text, not a fill.
        val mark = frame.link("devices")!!.background as FaceDrawable
        assertEquals(ThemeStore.theme(context).accent, mark.topBar)
        assertNull(frame.link("home")!!.background)
        assertEquals(ThemeStore.theme(context).text, frame.link("devices")!!.currentTextColor)
        assertEquals(ThemeStore.theme(context).muted, frame.link("home")!!.currentTextColor)
    }

    @Test
    fun `the navigation moves to the left when the window is wide`() {
        val frame = frame(activity())
        assertEquals(AppFrame.Placement.BOTTOM, frame.placement)
        assertEquals(LinearLayout.VERTICAL, frame.orientation)
        // page above, navigation below
        assertTrue(frame.getChildAt(0).findViewById<View>(R.id.nav_host_fragment) != null)

        frame.place(AppFrame.Placement.STRIP)
        assertEquals(LinearLayout.HORIZONTAL, frame.orientation)
        assertNull(frame.getChildAt(0).findViewById<View>(R.id.nav_host_fragment))
        assertNotNull(frame.getChildAt(1).findViewById<View>(R.id.nav_host_fragment))
        assertEquals(listOf("Home", "Devices", "Energy", "Config"), frame.navLabels())

        frame.place(AppFrame.Placement.RAIL)
        assertEquals(listOf("Home", "Devices", "Energy", "Config"), frame.navLabels())
        frame.place(AppFrame.Placement.BOTTOM)
        assertEquals(LinearLayout.VERTICAL, frame.orientation)
    }

    @Test
    fun `the bar names the node and offers the way back only when a page asks`() {
        val frame = frame(activity())
        assertEquals(View.GONE, frame.backButton.visibility)
        frame.setBack("Devices")
        assertEquals(View.VISIBLE, frame.backButton.visibility)
        assertEquals("Back to Devices", frame.backButton.contentDescription)
        frame.setBack(null)
        assertEquals(View.GONE, frame.backButton.visibility)

        frame.setNode("Garage", "offline")
        assertEquals("Garage", frame.nodeShown())
        assertEquals("Garage, not reachable", frame.nodeButton.contentDescription)
        frame.setNode(null, "none")
        assertEquals("No node", frame.nodeShown())
    }

    @Test
    fun `the Appearance sheet changes style, colours and mode, each on its own`() {
        val sheet = AppearanceSheet(activity())
        sheet.show()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(9, sheet.styleChips.size)
        assertEquals(9, sheet.colourSwatches.size)
        assertTrue(sheet.styleChips.getValue("signal").isSelected)
        assertEquals(listOf("Match device" to true, "Light" to false, "Dark" to false), sheet.modes.shown())

        sheet.styleChips.getValue("paper").performClick()
        assertEquals(ThemeStore.Choice("paper", "signal", "auto"), ThemeStore.choice(context))
        // The sheet is drawn again with the new choice marked.
        assertTrue(sheet.styleChips.getValue("paper").isSelected)
        assertFalse(sheet.styleChips.getValue("signal").isSelected)

        sheet.colourSwatches.getValue("earth").performClick()
        assertEquals(ThemeStore.Choice("paper", "earth", "auto"), ThemeStore.choice(context))
        assertTrue(sheet.colourSwatches.getValue("earth").isSelected)

        (sheet.modes.getChildAt(2) as TextView).performClick()
        assertEquals(ThemeStore.Choice("paper", "earth", "dark"), ThemeStore.choice(context))
        assertEquals(listOf("Match device" to false, "Light" to false, "Dark" to true), sheet.modes.shown())
        sheet.dismiss()
    }

    @Test
    fun `the keyboard stays on the choice it made when the Appearance sheet is drawn again`() {
        // A person using keys: the window is not in touch mode, so a control can hold the keyboard.
        touchMode(false)
        val sheet = AppearanceSheet(activity())
        sheet.show()
        shadowOf(Looper.getMainLooper()).idle()

        val paper = sheet.styleChips.getValue("paper")
        assertTrue(paper.requestFocus())
        assertEquals("style:paper", sheet.focused())
        paper.performClick()
        assertEquals(ThemeStore.Choice("paper", "signal", "auto"), ThemeStore.choice(context))
        assertNotSame("the sheet was drawn again", paper, sheet.styleChips.getValue("paper"))
        assertTrue(sheet.styleChips.getValue("paper").isFocused)

        val earth = sheet.colourSwatches.getValue("earth")
        assertTrue(earth.requestFocus())
        earth.performClick()
        assertNotSame(earth, sheet.colourSwatches.getValue("earth"))
        assertTrue(sheet.colourSwatches.getValue("earth").isFocused)
        assertEquals("colours:earth", sheet.focused())

        val dark = sheet.modes.getChildAt(2)
        assertTrue(dark.requestFocus())
        dark.performClick()
        assertEquals(ThemeStore.Choice("paper", "earth", "dark"), ThemeStore.choice(context))
        assertNotSame(dark, sheet.modes.getChildAt(2))
        assertTrue(sheet.modes.getChildAt(2).isFocused)
        assertEquals("mode:2", sheet.focused())

        // A change made elsewhere draws the sheet again too, and the keyboard stays where it was.
        ThemeStore.set(context, ThemeStore.Choice("volt", "earth", "dark"))
        assertEquals("mode:2", sheet.focused())
        sheet.dismiss()
    }

    /** Whether new windows start in touch mode. The test library keeps the switch for this to itself. */
    private fun touchMode(on: Boolean) {
        ShadowWindowManagerGlobal::class.java.getDeclaredMethod("setInTouchMode", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(null, on)
    }

    @After
    fun backToTouch() {
        touchMode(true)
    }

    // ----- the whole activity, against a node that answers nothing -----

    private val node = MockWebServer()
    private var serverId: String? = null

    @After
    fun stopNode() {
        serverId?.let { SyncClientManager.remove(it) }
        runCatching { node.shutdown() }
    }

    private fun pump(ms: Long = 300) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(10)
        }
    }

    @Test
    fun `the app opens on Home, goes where the navigation says and redraws when the theme changes`() {
        node.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404)
        }
        node.start()
        val server = ServerRepository(context).addServer("Garage", node.hostName, node.port)
        serverId = server.id

        val intent = Intent(context, DashboardActivity::class.java).putExtra(DashboardActivity.EXTRA_SERVER_ID, server.id)
        val activity = Robolectric.buildActivity(DashboardActivity::class.java, intent).setup().get()
        pump()
        val frame = activity.findViewById<AppFrame>(R.id.frame)
        assertEquals("Home", frame.titleShown())
        assertEquals("Garage", frame.nodeShown())
        assertTrue(activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) is HomeFragment)

        frame.link("devices")!!.performClick()
        pump()
        assertEquals("Devices", frame.titleShown())
        assertTrue(frame.link("devices")!!.isSelected)
        assertTrue(activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) is DevicesFragment)

        // Another style: the frame is drawn again and stays on the same page.
        val before = frame.link("devices")!!.background
        ThemeStore.set(context, ThemeStore.Choice("blocks", "volt", "auto"))
        pump()
        val theme = ThemeStore.theme(context)
        assertEquals("filled", theme.choice("tabs"))
        val mark = frame.link("devices")!!.background as FaceDrawable
        assertTrue(mark !== before)
        assertEquals(theme.accent, mark.fill)
        assertEquals(theme.onAccent, frame.link("devices")!!.currentTextColor)
        assertEquals("Devices", frame.titleShown())
        assertTrue(activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) is DevicesFragment)
        assertEquals(theme.background, activity.window.statusBarColor)
    }

    @Test
    fun `the Appearance sheet comes back with the keyboard where it was when the activity is built again`() {
        touchMode(false)
        node.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404)
        }
        node.start()
        val server = ServerRepository(context).addServer("Garage", node.hostName, node.port)
        serverId = server.id
        val intent = Intent(context, DashboardActivity::class.java).putExtra(DashboardActivity.EXTRA_SERVER_ID, server.id)
        val controller = Robolectric.buildActivity(DashboardActivity::class.java, intent).setup()
        pump()

        controller.get().findViewById<AppFrame>(R.id.frame).appearanceButton.performClick()
        pump()
        val sheet = controller.get().appearance!!
        assertTrue(sheet.isShowing)
        assertTrue(sheet.colourSwatches.getValue("volt").requestFocus())

        // As when the phone is turned, or light or dark is changed.
        controller.recreate()
        pump()
        val again = controller.get().appearance!!
        assertNotSame(sheet, again)
        assertTrue(again.isShowing)
        assertEquals("colours:volt", again.focused())
        assertTrue(again.colourSwatches.getValue("volt").isFocused)
        again.dismiss()
    }

    @Test
    fun `an open device offers the way back in the bar, and stays open when the activity is built again`() {
        val list = """{"lamp":{"components":{"relay":{"template":"Switch","elements":{"switch":{"name":"Switch","access":"rw"}}}}},""" +
            """"probe":{"components":{"air":{"template":"Sensor","elements":{"temperature":{"name":"Temperature","unit":"degC"}}}}}}"""
        node.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/list") MockResponse().setBody(list) else MockResponse().setResponseCode(404)
        }
        node.start()
        val server = ServerRepository(context).addServer("Garage", node.hostName, node.port)
        serverId = server.id

        val intent = Intent(context, DashboardActivity::class.java).putExtra(DashboardActivity.EXTRA_SERVER_ID, server.id)
        val controller = Robolectric.buildActivity(DashboardActivity::class.java, intent).setup()
        var frame = controller.get().findViewById<AppFrame>(R.id.frame)
        fun tagged(tag: String): View? = frame.findViewWithTag(tag)
        fun waitFor(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 30_000
            while (!done()) {
                assertTrue("timed out waiting for $what", System.currentTimeMillis() < end)
                pump()
            }
        }

        frame.link("devices")!!.performClick()
        waitFor("the lamp's tile") { tagged("tile:lamp") != null }
        assertEquals(View.GONE, frame.backButton.visibility)

        // Opening a device on a phone covers the list, so the bar offers the way back.
        tagged("tile:lamp")!!.performClick()
        pump()
        assertEquals("lamp", (tagged("device-name") as TextView).text.toString())
        assertEquals(View.VISIBLE, frame.backButton.visibility)
        assertEquals("Back to Devices", frame.backButton.contentDescription)
        assertEquals("Devices", frame.titleShown())

        // The arrow in the bar goes back to the list.
        frame.backButton.performClick()
        pump()
        assertNull(tagged("device-name"))
        assertEquals(View.GONE, frame.backButton.visibility)

        // So does the system's back, without leaving the app.
        tagged("tile:lamp")!!.performClick()
        pump()
        assertNotNull(tagged("device-name"))
        controller.get().onBackPressedDispatcher.onBackPressed()
        pump()
        assertNull(tagged("device-name"))
        assertEquals(View.GONE, frame.backButton.visibility)
        assertTrue(!controller.get().isFinishing)

        // Built again, as when the phone is turned, the app is on the same device with the way back still offered.
        tagged("tile:lamp")!!.performClick()
        pump()
        controller.recreate()
        frame = controller.get().findViewById(R.id.frame)
        assertEquals("Devices", frame.titleShown())
        waitFor("the lamp, open again") { tagged("device-name") != null }
        assertEquals("lamp", (tagged("device-name") as TextView).text.toString())
        assertEquals(View.VISIBLE, frame.backButton.visibility)

        // So are the kind and the words the list was narrowed by, though the page is put back before its list comes.
        frame.backButton.performClick()
        pump()
        val kind = (DeviceFacts.KINDS.map { it.first }).first { tagged("chip:$it") != null }
        tagged("chip:$kind")!!.performClick()
        val search = generateSequence(listOf<View>(frame)) { level ->
            level.flatMap { if (it is ViewGroup) (0 until it.childCount).map(it::getChildAt) else emptyList() }.ifEmpty { null }
        }.flatten().filterIsInstance<EditText>().first()
        search.setText("lam")
        pump()
        controller.recreate()
        frame = controller.get().findViewById(R.id.frame)
        waitFor("the lamp's tile, after the second rebuild") { tagged("tile:lamp") != null }
        val page = generateSequence(tagged("tile:lamp")!!.parent) { it.parent }.filterIsInstance<DevicesView>().first()
        assertEquals(kind, page.filter)
        assertEquals("lam", page.query)
        assertTrue(tagged("chip:$kind")!!.isSelected)

        // Another page has nothing open, so the offer goes.
        frame.link("home")!!.performClick()
        pump()
        assertEquals("Home", frame.titleShown())
        assertEquals(View.GONE, frame.backButton.visibility)
    }
}

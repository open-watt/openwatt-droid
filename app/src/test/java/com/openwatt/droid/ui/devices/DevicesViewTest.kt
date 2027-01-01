package com.openwatt.droid.ui.devices

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.openwatt.droid.R
import com.openwatt.droid.model.Device
import com.openwatt.droid.theme.FocusRing
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.theme.ThemedToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/**
 * The Devices page drawn from a made-up house, with no node behind it: what
 * each tile says, how a device is opened and left, and what a press asks for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DevicesViewTest {
    @Before
    fun forgetChoice() {
        RuntimeEnvironment.getApplication().getSharedPreferences("openwatt.theme", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val writes = mutableListOf<Triple<String, String, Any>>()
    private val edits = mutableListOf<String>()
    private val histories = mutableListOf<String>()
    private val opened = mutableListOf<String?>()
    private val backOffers = mutableListOf<Boolean>()
    private val pending = mutableSetOf<String>()

    private fun page(devices: List<Device> = SampleHouse.all(), width: Int = 400, height: Int = 3000): DevicesView {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()
        val page = DevicesView(host)
        page.onWrite = { device, path, wanted -> writes += Triple(device.id, path, wanted) }
        page.isPending = { device, path -> "${device.id}.$path" in pending }
        page.onEdit = { device, path, _, _, _ -> edits += "${device.id}.$path" }
        page.onHistory = { device, path, _, _ -> histories += "${device.id}.$path" }
        page.onOpen = { opened += it }
        page.onBackOffer = { backOffers += it }
        page.dress(Skin(host, ThemeStore.theme(host)))
        page.show(devices, loading = false, error = null, reachable = true)
        lay(page, width, height)
        return page
    }

    /** Lay the page out at a size in dp, twice: a change of width is acted on after the first pass. */
    private fun lay(page: View, width: Int, height: Int) {
        repeat(2) {
            page.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            page.layout(0, 0, width, height)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    /** Every view that is on show: nothing inside something hidden. */
    private fun shown(v: View): List<View> =
        if (v.visibility != View.VISIBLE) emptyList()
        else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { shown(v.getChildAt(it)) } else emptyList()

    private fun texts(v: View) = shown(v).filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotEmpty() }

    private fun tile(page: View, id: String): DeviceTile = page.findViewWithTag("tile:$id")

    private fun tagged(page: View, tag: String): View? = shown(page).firstOrNull { it.tag == tag }

    @Test
    fun `each tile says what the device is doing, and carries its switch only when it has exactly one`() {
        val page = page()

        assertEquals(
            listOf("Lights and switches · 3", "Energy · 1", "Vehicles and charging · 1", "Heating and cooling · 1", "Sensors · 1"),
            shown(page).filter { (it.tag as? String)?.startsWith("group:") == true }.map { (it as TextView).text.toString() },
        )
        assertEquals(
            listOf("hall", "kettle", "pump", "grid-meter", "charger", "boiler", "door"),
            shown(page).filterIsInstance<DeviceTile>().map { (it.tag as String).removePrefix("tile:") },
        )

        // One switch: the tile carries it, and says on or off with the first reading.
        val kettle = tile(page, "kettle")
        assertEquals("Kettle", kettle.name.text.toString())
        assertTrue(kettle.state.text.toString(), kettle.state.text.startsWith("On · "))
        assertEquals(View.VISIBLE, kettle.toggle.visibility)
        assertTrue(kettle.toggle.isChecked)
        assertEquals("Kettle, Relay", kettle.toggle.contentDescription)

        // Two switches: no switch on the tile, and a count of those that are on.
        val hall = tile(page, "hall")
        assertEquals("1 of 2 on", hall.state.text.toString())
        assertEquals(View.GONE, hall.toggle.visibility)

        // A switch that has not said is not called on or off.
        val pump = tile(page, "pump")
        assertEquals("pump", pump.name.text.toString())
        assertEquals("Unknown", pump.state.text.toString())
        assertFalse(pump.toggle.isChecked)

        // No switch: the first two readings.
        val meter = tile(page, "grid-meter")
        assertEquals(SampleHouse.gridMeter().getSummaryMetrics().take(2).joinToString(" · ") { it.formatted }, meter.state.text.toString())
        assertEquals(View.GONE, meter.toggle.visibility)

        // Not reachable: it says so, and its switch cannot be pressed.
        val boiler = tile(page, "boiler")
        assertEquals("Offline", boiler.state.text.toString())
        assertFalse(boiler.toggle.isEnabled)
        boiler.toggle.performClick()
        assertTrue(writes.isEmpty())

        assertEquals("No readings yet", tile(page, "door").state.text.toString())
    }

    @Test
    fun `a device is known by its kind and its icon`() {
        val kinds = SampleHouse.all().associate { it.id to (DeviceFacts.kindOf(it) to DeviceFacts.iconOf(it)) }
        assertEquals("lights" to "plug", kinds["kettle"])
        assertEquals("lights" to "bulb", kinds["hall"])
        assertEquals("lights" to "plug", kinds["pump"])
        assertEquals("energy" to "meter", kinds["grid-meter"])
        assertEquals("vehicles" to "charger", kinds["charger"])
        assertEquals("climate" to "drop", kinds["boiler"])
        assertEquals("sensors" to "door", kinds["door"])

        assertEquals("Heat Pump 2", DeviceFacts.titleCase("heat_pump-2"))
        assertEquals("1d 2h 3m", DeviceFacts.duration(93784.0))
        assertEquals("2m 5s", DeviceFacts.duration(125.0))

        // What a device is, how it is doing and how it is set up are not readings.
        val parts = DeviceFacts.partsOf(SampleHouse.kettle())
        assertEquals(listOf("info"), parts.getValue("info").map { it.path })
        assertEquals(listOf("status"), parts.getValue("status").map { it.path })
        assertEquals(listOf("config"), parts.getValue("settings").map { it.path })
    }

    @Test
    fun `the list is narrowed by kind and by words`() {
        val page = page()
        fun tiles() = shown(page).filterIsInstance<DeviceTile>().map { (it.tag as String).removePrefix("tile:") }

        assertEquals("All  7", (tagged(page, "chip:all") as TextView).text.toString())
        assertEquals("Energy  1", (tagged(page, "chip:energy") as TextView).text.toString())
        tagged(page, "chip:energy")!!.performClick()
        assertEquals(listOf("grid-meter"), tiles())
        assertEquals("energy", page.filter)
        assertTrue(tagged(page, "chip:energy")!!.isSelected)

        tagged(page, "chip:all")!!.performClick()
        val search = shown(page).filterIsInstance<android.widget.EditText>().single()
        search.setText("LIGHT")
        assertEquals(listOf("hall"), tiles())
        // The device's id and what kind of thing it is are searched too.
        search.setText("boiler")
        assertEquals(listOf("boiler"), tiles())
        search.setText("charger")
        assertEquals(listOf("charger"), tiles())

        search.setText("zzz")
        assertEquals(emptyList<String>(), tiles())
        assertTrue(texts(page).contains("Nothing matches"))
        shown(page).filterIsInstance<TextView>().first { it.text.toString() == "Show everything" }.performClick()
        assertEquals(7, tiles().size)
        assertEquals("", page.query)
    }

    @Test
    fun `on a phone an open device covers the list, and back returns to it`() {
        val page = page()
        assertFalse(page.wide)
        assertNull(page.openId)

        tile(page, "kettle").performClick()
        lay(page, 400, 3000)
        assertEquals(listOf<String?>("kettle"), opened)
        assertEquals(true, backOffers.last())
        assertTrue("the list is covered", shown(page).filterIsInstance<DeviceTile>().isEmpty())
        assertEquals("Kettle", (tagged(page, "device-name") as TextView).text.toString())
        assertEquals("Online", tagged(page, "reach")!!.contentDescription)

        // Its controls come first, then what it is doing now, then every reading.
        val shownTexts = texts(page)
        val order = listOf("Controls", "Now", "All readings").map { shownTexts.indexOf(it) }
        assertTrue("$shownTexts", order.all { it >= 0 } && order == order.sorted())
        assertEquals("On", (tagged(page, "switch-state:relay") as TextView).text.toString())
        assertNotNull(shown(page).firstOrNull { it.contentDescription == "About Kettle" })
        assertNotNull(shown(page).firstOrNull { it.contentDescription == "Kettle settings" })

        assertTrue(page.back())
        lay(page, 400, 3000)
        assertEquals(listOf("kettle", null), opened)
        assertEquals(false, backOffers.last())
        assertEquals(7, shown(page).filterIsInstance<DeviceTile>().size)
        assertFalse("nothing is left to go back from", page.back())
    }

    @Test
    fun `in a wide window the list and the open device sit side by side`() {
        val page = page(width = 1000, height = 2000)
        assertTrue(page.wide)
        assertTrue(texts(page).contains("Choose a device"))

        tile(page, "hall").performClick()
        lay(page, 1000, 2000)
        assertEquals(7, shown(page).filterIsInstance<DeviceTile>().size)
        assertEquals("Hall lights", (tagged(page, "device-name") as TextView).text.toString())
        assertEquals("the list is still there, so no way back is offered", false, backOffers.last())
        assertFalse(page.back())
        assertEquals("hall", page.openId)

        // The open device's tile keeps a ring; the others have none until they have the keyboard.
        assertTrue((tile(page, "hall").foreground as FocusRing).shown() != 0)
        assertEquals(0, (tile(page, "kettle").foreground as FocusRing).shown())

        // Two switches, each with its own row; a device with no settings has no cog.
        assertEquals("On", (tagged(page, "switch-state:left") as TextView).text.toString())
        assertEquals("Off", (tagged(page, "switch-state:right") as TextView).text.toString())
        assertTrue(texts(page).containsAll(listOf("Ceiling", "Wall lamps")))
        assertNull(shown(page).firstOrNull { it.contentDescription == "Hall lights settings" })

        // A device with nothing to control shows its readings without a Controls card.
        tile(page, "grid-meter").performClick()
        lay(page, 1000, 2000)
        assertFalse(texts(page).contains("Controls"))
        assertTrue(texts(page).contains("Now"))

        // Unknown and unreachable devices say so on their own pages.
        tile(page, "pump").performClick()
        lay(page, 1000, 2000)
        assertEquals("Unknown", (tagged(page, "switch-state:relay") as TextView).text.toString())
        assertEquals("Not heard from yet", tagged(page, "reach")!!.contentDescription)
        tile(page, "boiler").performClick()
        lay(page, 1000, 2000)
        assertEquals("Offline", tagged(page, "reach")!!.contentDescription)
        assertFalse(shown(page).filterIsInstance<ThemedToggle>().first { it.contentDescription == "Element" }.isEnabled)
    }

    @Test
    fun `a switch asks and waits, and a reading redraws what shows it without rebuilding the page`() {
        val kettle = SampleHouse.kettle()
        val devices = listOf(kettle, SampleHouse.hall())
        val page = page(devices)
        val tile = tile(page, "kettle")

        tile.toggle.performClick()
        assertEquals(listOf(Triple("kettle", "relay.switch", false as Any)), writes)
        assertTrue("the switch does not move on its own", tile.toggle.isChecked)
        assertTrue(tile.toggle.busy)

        // The node answers and reports the switch off.
        SampleHouse.report(kettle, mapOf("relay.switch" to false, "meter.power" to 0))
        page.show(devices, loading = false, error = null, reachable = true)
        assertSame("the tile is the same view", tile, tile(page, "kettle"))
        assertFalse(tile.toggle.isChecked)
        assertFalse(tile.toggle.busy)
        assertTrue(tile.state.text.toString(), tile.state.text.startsWith("Off · "))

        // The same on the device's own page.
        tile.performClick()
        lay(page, 400, 3000)
        val toggle = shown(page).filterIsInstance<ThemedToggle>().single { it.contentDescription == "Relay" }
        val state = tagged(page, "switch-state:relay") as TextView
        val power = tagged(page, "stat:meter.power") as TextView
        val before = power.text.toString()
        assertFalse(toggle.isChecked)
        toggle.performClick()
        assertEquals(Triple("kettle", "relay.switch", true as Any), writes.last())
        assertFalse(toggle.isChecked)

        pending += "kettle.relay.switch"
        page.refresh()
        assertTrue(toggle.busy)
        pending.clear()
        SampleHouse.report(kettle, mapOf("relay.switch" to true, "meter.power" to 2100))
        page.show(devices, loading = false, error = null, reachable = true)
        assertSame(toggle, shown(page).filterIsInstance<ThemedToggle>().single { it.contentDescription == "Relay" })
        assertTrue(toggle.isChecked)
        assertFalse(toggle.busy)
        assertEquals("On", state.text.toString())
        assertTrue("$before became ${power.text}", power.text.toString() != before)

        // A device that stops answering is shown as unreachable, and its switch cannot be pressed.
        SampleHouse.report(kettle, mapOf("status.online" to false))
        page.show(devices, loading = false, error = null, reachable = true)
        assertEquals("Offline", tagged(page, "reach")!!.contentDescription)
        assertFalse(shown(page).filterIsInstance<ThemedToggle>().single { it.contentDescription == "Relay" }.isEnabled)
    }

    @Test
    fun `every reading is a tap away, and what a device is and its settings sit behind their buttons`() {
        val page = page(listOf(SampleHouse.kettle()))
        tile(page, "kettle").performClick()
        lay(page, 400, 3000)

        // The parts that are not readings are left out of the readings.
        assertEquals(
            listOf("group:relay", "group:meter"),
            shown(page).mapNotNull { it.tag as? String }.filter { it.startsWith("group:") },
        )
        assertNull(tagged(page, "row:meter.power"))
        tagged(page, "group:meter")!!.performClick()
        lay(page, 400, 3000)
        val row = tagged(page, "row:meter.power")!!
        assertTrue(row.contentDescription.toString(), row.contentDescription.startsWith("Power, "))
        row.performClick()
        assertEquals(listOf("kettle.meter.power"), histories)

        // A value that can be written is changed by a tap.
        tagged(page, "group:relay")!!.performClick()
        lay(page, 400, 3000)
        tagged(page, "row:relay.switch")!!.performClick()
        assertEquals(listOf("kettle.relay.switch"), edits)
        assertNotNull("the other group stayed open", tagged(page, "row:meter.power"))

        // About: what it is, and how it is doing.
        shown(page).first { it.contentDescription == "About Kettle" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val (aboutKind, about) = page.sheetShown()!!
        assertEquals("about", aboutKind)
        val aboutTexts = texts(about)
        assertTrue("$aboutTexts", aboutTexts.containsAll(listOf("About Kettle", "What it is", "Model", "Plug S", "Known to the node as", "kettle")))
        assertTrue("$aboutTexts", aboutTexts.containsAll(listOf("How it is doing", "Uptime", "1d 2h 3m")))

        // Settings: a switch for yes or no, a value to change, and a value that is only shown.
        shown(page).first { it.contentDescription == "Kettle settings" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val (settingsKind, settings) = page.sheetShown()!!
        assertEquals("settings", settingsKind)
        assertTrue(texts(settings).containsAll(listOf("Kettle settings", "Config", "Status light", "Off delay", "Firmware", "1.4.2")))
        val light = all(settings).filterIsInstance<ThemedToggle>().single()
        assertTrue(light.isChecked)
        light.performClick()
        assertEquals(Triple("kettle", "config.led", false as Any), writes.last())
        all(settings).first { it.contentDescription?.startsWith("Change Off delay, now ") == true }.performClick()
        assertEquals("kettle.config.delay", edits.last())
    }

    @Test
    fun `the page says when it is still looking, when it could not read, and when there is nothing`() {
        val page = page(emptyList())
        assertTrue(texts(page).contains("No devices yet"))

        page.show(emptyList(), loading = true, error = null, reachable = true)
        assertTrue(texts(page).contains("Looking for devices…"))

        var retried = 0
        page.onRetry = { retried++ }
        page.show(emptyList(), loading = false, error = "connection refused", reachable = true)
        assertTrue(texts(page).containsAll(listOf("Could not read the devices", "connection refused")))
        shown(page).filterIsInstance<TextView>().first { it.text.toString() == "Try again" }.performClick()
        assertEquals(1, retried)

        // With the live connection down, the last readings stay and the page says they are old.
        page.show(SampleHouse.all(), loading = false, error = null, reachable = false)
        assertTrue(texts(page).contains("Node not reachable. Showing the last readings."))
        assertEquals(7, shown(page).filterIsInstance<DeviceTile>().size)
    }

    @Test
    fun `while the node is out of reach no control can be used, and each comes back with it`() {
        val devices = SampleHouse.all()
        val page = page(devices, width = 1000)
        tile(page, "kettle").performClick()
        lay(page, 1000, 3000)
        shown(page).first { it.contentDescription == "Kettle settings" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val settings = page.sheetShown()!!.second
        fun switches(): List<ThemedToggle> {
            val onTile = tile(page, "kettle").toggle
            val onPage = all(page).filterIsInstance<ThemedToggle>().filter { it !== onTile && it.parent !is DeviceTile }
                .first { generateSequence(it.parent) { up -> up.parent }.none { up -> up is DeviceTile } }
            return listOf(onTile, onPage, all(settings).filterIsInstance<ThemedToggle>().single())
        }
        fun value() = all(settings).first { it.contentDescription?.startsWith("Change Off delay, now ") == true }
        assertTrue(switches().all { it.isEnabled } && value().isEnabled)

        // The node is lost: the last readings stay, and nothing is sent however a switch is pressed.
        page.show(devices, loading = false, error = null, reachable = false)
        lay(page, 1000, 3000)
        assertTrue(texts(page).contains("Node not reachable. Showing the last readings."))
        assertEquals("On · 1.85 kW", tile(page, "kettle").state.text.toString())
        for (toggle in switches()) {
            assertFalse("${toggle.contentDescription} can still be pressed", toggle.isEnabled)
            assertTrue("${toggle.contentDescription} keeps what was last reported", toggle.isChecked)
            toggle.performClick()
        }
        assertFalse(value().isEnabled)
        assertTrue(writes.isEmpty())

        // It is back, but has not yet said how the switches stand: they still show what was last known, and cannot be pressed.
        val unheard = mutableSetOf("kettle.relay.switch", "kettle.config.led")
        page.isFresh = { device, path -> "${device.id}.$path" !in unheard }
        page.show(devices, loading = false, error = null, reachable = true)
        lay(page, 1000, 3000)
        for (toggle in switches()) {
            assertFalse("${toggle.contentDescription} can be pressed before the node has reported it", toggle.isEnabled)
            toggle.performClick()
        }
        assertTrue(writes.isEmpty())

        // The node reports them: every control can be used again.
        unheard.clear()
        page.show(devices, loading = false, error = null, reachable = true)
        lay(page, 1000, 3000)
        assertTrue(switches().all { it.isEnabled } && value().isEnabled)
        switches()[1].performClick()
        assertEquals(listOf(Triple("kettle", "relay.switch", false as Any)), writes)
    }

    @Test
    fun `a kind and words put back before the list has come are kept for it`() {
        val page = page(emptyList())
        page.restore(null, "energy", "grid")
        page.show(emptyList(), loading = true, error = null, reachable = true)
        assertEquals("energy", page.filter)
        assertEquals("grid", page.query)

        page.show(SampleHouse.all(), loading = false, error = null, reachable = true)
        lay(page, 400, 3000)
        assertEquals("energy", page.filter)
        assertTrue(tagged(page, "chip:energy")!!.isSelected)
        assertEquals(listOf("grid-meter"), shown(page).filterIsInstance<DeviceTile>().map { it.tag.toString().removePrefix("tile:") })

        // A kind the list turns out not to have is not left chosen.
        val other = page(emptyList())
        other.restore(null, "climate", "")
        other.show(listOf(SampleHouse.all().first { it.id == "kettle" }), loading = false, error = null, reachable = true)
        assertEquals("all", other.filter)
    }
}

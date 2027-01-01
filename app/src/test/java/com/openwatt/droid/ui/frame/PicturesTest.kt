package com.openwatt.droid.ui.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.openwatt.droid.R
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.ui.DashboardActivity
import com.openwatt.droid.ui.devices.DevicesView
import com.openwatt.droid.ui.devices.SampleHouse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the app to pictures, so a person can look at a theme without a phone.
 *
 * The pictures land beside the test results, in `pictures/`. They are drawn
 * without a screen, so the shadows Android itself adds under a raised view are
 * missing from them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun forgetChoice() {
        context.getSharedPreferences("openwatt.theme", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun activity(): AppCompatActivity = Robolectric.buildActivity(AppCompatActivity::class.java)
        .also { it.get().setTheme(R.style.Theme_OpenWattDroid) }.setup().get()

    /** Lay [view] out at the window's size and save what it draws. */
    private fun picture(view: View, name: String, widthDp: Int, heightDp: Int): File {
        val density = view.resources.displayMetrics.density
        val width = Math.round(widthDp * density)
        val height = Math.round(heightDp * density)
        // Twice: a page may arrange itself again once it knows how wide it is.
        repeat(2) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, width, height)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/test-results/testDebugUnitTest/pictures/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun frame(host: Context, style: String, colours: String, mode: String, placement: AppFrame.Placement): AppFrame {
        val theme = ThemeStore.theme(host, ThemeStore.Choice(style, colours, mode))
        return AppFrame(host).apply {
            setDestinations(DashboardActivity.DESTINATIONS)
            place(placement)
            setCurrent("devices")
            setNode("Demo house", "online")
            dress(Skin(host, theme))
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h780dp-xhdpi")
    fun `the frame on an upright phone, in several themes`() {
        val host = activity()
        for ((style, colours, mode) in listOf(
            Triple("signal", "signal", "dark"),
            Triple("signal", "signal", "light"),
            Triple("volt", "volt", "dark"),
            Triple("paper", "paper", "light"),
            Triple("tactile", "tactile", "light"),
            Triple("glass", "glass", "dark"),
            Triple("blocks", "blocks", "light"),
        )) {
            val file = picture(frame(host, style, colours, mode, AppFrame.Placement.BOTTOM), "frame-phone-$style-$mode", 390, 780)
            assertTrue("${file.name} is ${file.length()} bytes", file.length() > 2000)
        }
    }

    @Test
    @Config(qualifiers = "w780dp-h390dp-land-xhdpi")
    fun `the frame on a phone turned on its side`() {
        val file = picture(frame(activity(), "blocks", "blocks", "light", AppFrame.Placement.STRIP), "frame-side-blocks-light", 780, 390)
        assertTrue(file.length() > 2000)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun `the frame on a wide screen`() {
        val file = picture(frame(activity(), "signal", "signal", "dark", AppFrame.Placement.RAIL), "frame-wide-signal-dark", 1280, 800)
        assertTrue(file.length() > 2000)
    }

    @Test
    @Config(qualifiers = "w390dp-h780dp-xhdpi")
    fun `the Appearance sheet`() {
        for ((style, colours, mode) in listOf(Triple("signal", "signal", "dark"), Triple("glow", "earth", "light"))) {
            ThemeStore.set(context, ThemeStore.Choice(style, colours, mode))
            val sheet = AppearanceSheet(activity())
            sheet.show()
            shadowOf(Looper.getMainLooper()).idle()
            val file = picture(sheet.content, "appearance-$style-$colours-$mode", 390, 640)
            assertTrue(file.length() > 2000)
            sheet.dismiss()
        }
    }

    /** The Devices page in the frame, drawn from a made-up house, with [openId] open if it is given. */
    private fun devices(
        host: Context, style: String, colours: String, mode: String, placement: AppFrame.Placement, openId: String? = null,
    ): Pair<AppFrame, DevicesView> {
        val frame = frame(host, style, colours, mode, placement)
        val page = DevicesView(host)
        // The frame's outlet takes only a fragment's view; the page stands in for one here.
        page.setTag(androidx.fragment.R.id.fragment_container_view_tag, Fragment())
        frame.outlet.addView(page)
        page.onBackOffer = { offered -> frame.setBack(if (offered) "Devices" else null) }
        page.dress(Skin(host, ThemeStore.theme(host, ThemeStore.Choice(style, colours, mode))))
        page.show(SampleHouse.all(), loading = false, error = null, reachable = true)
        if (openId != null) page.restore(openId, "all", "")
        return frame to page
    }

    @Test
    @Config(qualifiers = "w390dp-h780dp-xhdpi")
    fun `the Devices list on an upright phone, in several themes`() {
        val host = activity()
        for ((style, colours, mode) in listOf(
            Triple("signal", "signal", "dark"),
            Triple("signal", "signal", "light"),
            Triple("volt", "volt", "dark"),
            Triple("paper", "paper", "light"),
            Triple("tactile", "tactile", "light"),
            Triple("glass", "glass", "dark"),
            Triple("blocks", "blocks", "light"),
            Triple("glow", "glow", "dark"),
            Triple("terminal", "terminal", "dark"),
            Triple("earth", "earth", "light"),
        )) {
            val (frame, _) = devices(host, style, colours, mode, AppFrame.Placement.BOTTOM)
            val file = picture(frame, "devices-phone-$style-$mode", 390, 780)
            assertTrue("${file.name} is ${file.length()} bytes", file.length() > 2000)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h780dp-xhdpi")
    fun `a device open on an upright phone, and its settings`() {
        val host = activity()
        for ((style, mode, openId) in listOf(Triple("signal", "light", "kettle"), Triple("volt", "dark", "hall"), Triple("paper", "light", "grid-meter"))) {
            val (frame, _) = devices(host, style, style, mode, AppFrame.Placement.BOTTOM, openId)
            val file = picture(frame, "device-phone-$style-$mode", 390, 780)
            assertTrue(file.length() > 2000)
        }

        val (frame, page) = devices(host, "signal", "signal", "dark", AppFrame.Placement.BOTTOM, "kettle")
        picture(frame, "device-phone-signal-dark", 390, 780)
        fun all(v: View): List<View> =
            listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        for ((button, name) in listOf("Kettle settings" to "device-settings-signal-dark", "About Kettle" to "device-about-signal-dark")) {
            all(page).first { it.contentDescription == button }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val sheet = page.sheetShown()!!.second.parent as View
            val file = picture(sheet, name, 390, 420)
            assertTrue(file.length() > 2000)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h780dp-xhdpi")
    fun `a change the node did not take, on the device's page and in the box it was typed in`() {
        val host = activity()
        fun all(v: View): List<View> =
            listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        for ((style, mode) in listOf("signal" to "dark", "paper" to "light", "tactile" to "light")) {
            val (frame, page) = devices(host, style, style, mode, AppFrame.Placement.BOTTOM, "kettle")
            val house = SampleHouse.all()
            var waiting = false
            page.isPending = { _, path -> waiting && path == "config.delay" }
            page.onWrite = { _, _, _ -> waiting = true }

            page.show(
                house, loading = false, error = null, reachable = true,
                failures = listOf(DevicesView.Failure("kettle", "relay.switch", "Not changed", "kettle.relay.switch: the relay is locked\n\nIt still reports on.")),
            )
            assertTrue(picture(frame, "device-refused-$style-$mode", 390, 780).length() > 2000)

            page.show(house, loading = false, error = null, reachable = true)
            all(page).first { it.contentDescription == "Kettle settings" }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val body = page.sheetShown()!!.second
            all(body).first { it.contentDescription?.startsWith("Change Off delay") == true }.performClick()
            (all(body).first { it.tag == "edit-box" } as android.widget.EditText).setText("900")
            all(body).first { it.tag == "edit-save" }.performClick()
            assertTrue(picture(body.parent as View, "device-saving-$style-$mode", 390, 420).length() > 2000)
            waiting = false
            page.show(
                house, loading = false, error = null, reachable = true,
                failures = listOf(DevicesView.Failure("kettle", "config.delay", "Not changed", "kettle.config.delay: out of range\n\nIt still reports 5 s.")),
            )
            assertTrue(picture(body.parent as View, "device-editing-$style-$mode", 390, 460).length() > 2000)
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun `the Devices list beside an open device on a wide screen`() {
        val host = activity()
        for ((style, mode) in listOf("signal" to "dark", "tactile" to "light")) {
            val (frame, _) = devices(host, style, style, mode, AppFrame.Placement.RAIL, "kettle")
            val file = picture(frame, "devices-wide-$style-$mode", 1280, 800)
            assertTrue(file.length() > 2000)
        }
    }
}

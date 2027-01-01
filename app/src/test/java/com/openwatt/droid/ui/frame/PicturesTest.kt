package com.openwatt.droid.ui.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.openwatt.droid.R
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.ui.DashboardActivity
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
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        shadowOf(Looper.getMainLooper()).idle()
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
}

package com.openwatt.droid.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Views drawn from a theme: the colours a tile takes, the faces of widgets, the switch and the kept choice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeWidgetsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun forgetChoice() {
        context.getSharedPreferences("openwatt.theme", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun theme(style: String, colours: String, mode: String) =
        ThemeStore.theme(context, ThemeStore.Choice(style, colours, mode))

    /** [top] laid over the solid [under], as a screen shows it. */
    private fun over(top: Int, under: Int): Int {
        val a = (top ushr 24) / 255f
        fun channel(shift: Int) = Math.round(((top ushr shift) and 0xff) * a + ((under ushr shift) and 0xff) * (1 - a))
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Two ways of rounding the same sum may differ by one step of a channel. */
    private fun assertColour(what: String, expected: String, actual: Int) {
        val want = Theme.argb(expected)
        val close = listOf(16, 8, 0).all { abs(((want ushr it) and 0xff) - ((actual ushr it) and 0xff)) <= 1 }
        assertTrue("$what: expected $expected but was #${"%08x".format(actual)}", close)
    }

    @Test
    fun `a tile that is on takes the colours the web gives it, in every style with every solid colour file`() {
        val web = JsonParser.parseString(javaClass.classLoader!!.getResource("theme-web-cases.json")!!.readText())
        var compared = 0
        for (element in web.asJsonObject.getAsJsonArray("cases")) {
            val case = element.asJsonObject
            if (case.get("onTile").isJsonNull) continue
            val expected = case.getAsJsonObject("onTile")
            val mode = case.get("mode").asString
            val theme = theme(case.get("style").asString, case.get("colours").asString, mode)
            val label = "${case.get("style").asString} with ${case.get("colours").asString}, $mode"

            val look = theme.tile(on = true)
            val fill = over(look.fill, theme.background)
            assertColour("$label, fill", expected.get("fill").asString, fill)
            assertColour("$label, text", expected.get("ink").asString, over(look.palette.ink, fill))
            assertColour("$label, small text", expected.get("ink2").asString, over(look.palette.ink2, fill))

            // A tile that is off is a plain card.
            val off = theme.tile(on = false)
            assertEquals(label, theme.surface, off.fill)
            assertEquals(label, theme.base, off.palette)
            compared++
        }
        assertTrue("only $compared themes compared", compared > 100)
    }

    @Test
    fun `a tile filled by its kind keeps that colour whether it is on or off`() {
        val theme = theme("blocks", "blocks", "dark")
        val heat = theme.tile(on = false, kind = Theme.TileKind.HEAT)
        assertEquals(theme.heat, heat.fill)
        assertEquals(heat, theme.tile(on = true, kind = Theme.TileKind.HEAT))
        // Its controls are drawn in its own text colour, so they show on the fill.
        assertEquals(heat.palette.ink, heat.palette.accent)
        assertEquals(theme.heat, heat.palette.onAccent)

        // A style that does not fill by kind leaves such a tile a plain card.
        val plain = theme("signal", "blocks", "dark")
        assertEquals(plain.surface, plain.tile(on = false, kind = Theme.TileKind.HEAT).fill)
    }

    @Test
    fun `a raised card is the page itself and a swapped colour is the one drawn`() {
        val tactile = theme("tactile", "glow", "dark")
        assertEquals(tactile.background, tactile.surface)
        assertEquals(0, tactile.line)
        assertEquals(16f, tactile.radius, 0f)

        val signal = theme("signal", "signal", "light")
        assertEquals(listOf("accent words"), signal.swaps)
        assertEquals(signal.text, signal.accentText)
        assertEquals(Theme.argb("#ee4a15"), signal.accent)
    }

    @Test
    fun `a card, a chip and a label are drawn as the style says`() {
        val signal = Skin(context, theme("signal", "signal", "dark"))
        val density = context.resources.displayMetrics.density

        val card = View(context)
        signal.card(card)
        val face = card.background as FaceDrawable
        assertEquals(signal.theme.surface, face.fill)
        assertEquals(signal.theme.line, face.stroke)
        assertEquals(5 * density, face.radius, 0.01f)
        assertEquals(Math.round(14 * density), card.paddingLeft)

        val chip = TextView(context)
        signal.chip(chip, selected = true)
        assertEquals(signal.theme.text, (chip.background as FaceDrawable).fill)
        assertEquals(3 * density, (chip.background as FaceDrawable).radius, 0.01f)
        assertEquals(signal.theme.background, chip.currentTextColor)
        signal.chip(chip, warn = true)
        assertEquals(signal.theme.warnText, chip.currentTextColor)

        val label = TextView(context)
        signal.label(label)
        assertTrue("Signal sets labels in capitals", label.isAllCaps)
        assertEquals(signal.theme.muted, label.currentTextColor)
        Skin(context, theme("glow", "signal", "dark")).label(label)
        assertFalse(label.isAllCaps)

        // A ruled style draws a card as a line along its top, with no box.
        val paper = Skin(context, theme("paper", "paper", "light"))
        paper.card(card)
        val ruled = card.background as FaceDrawable
        assertEquals(0, ruled.fill)
        assertEquals(paper.theme.text, ruled.edgeLine)
        assertEquals(0, card.paddingLeft)
    }

    @Test
    fun `a switch takes the style's shape and the colours of where it sits`() {
        val toggle = ThemedToggle(context)
        val signal = theme("signal", "signal", "dark")
        toggle.use(signal)
        assertEquals("square", toggle.shape)
        assertEquals(signal.base.track, toggle.drawn()!!.track)
        assertEquals(signal.text, toggle.drawn()!!.knob)
        toggle.isChecked = true
        assertEquals(signal.accent, toggle.drawn()!!.track)
        assertEquals(signal.onAccent, toggle.drawn()!!.knob)
        assertTrue(toggle.drawn()!!.knobLeft > 20f)

        // On a tile filled with the `on` colour, the switch is drawn in the tile's text colour.
        val volt = theme("volt", "volt", "dark")
        assertEquals("fill", volt.choice("selected"))
        val tile = volt.tile(on = true)
        toggle.use(volt, tile.palette)
        assertEquals("pill", toggle.shape)
        assertEquals(volt.onText, toggle.drawn()!!.track)
        assertEquals(volt.on, toggle.drawn()!!.knob)

        val paper = theme("paper", "paper", "light")
        toggle.use(paper)
        assertEquals("outline", toggle.shape)
        assertEquals(paper.text, toggle.drawn()!!.rim)
        assertEquals(paper.background, toggle.drawn()!!.knob)

        // A round switch that is on draws its knob in the colour read on the accent. Glass in the dark has a
        // white accent, where a white knob would not show.
        val glass = theme("glass", "glass", "dark")
        toggle.use(glass)
        assertEquals("pill", toggle.shape)
        assertEquals(glass.accent, toggle.drawn()!!.track)
        assertEquals(glass.onAccent, toggle.drawn()!!.knob)
        assertTrue(Theme.contrast(toggle.drawn()!!.knob, toggle.drawn()!!.track) >= 3.0)

        // A raised style keeps a white knob.
        val tactile = theme("tactile", "tactile", "light")
        toggle.use(tactile)
        assertEquals(Theme.argb("#ffffff"), toggle.drawn()!!.knob)
    }

    @Test
    fun `a switch asks on a tap and does not move until it is told what the node holds`() {
        val toggle = ThemedToggle(context)
        toggle.use(theme("signal", "signal", "dark"))
        val asked = mutableListOf<Boolean>()
        toggle.onWanted = { asked += it }

        toggle.performClick()
        assertEquals(listOf(true), asked)
        assertFalse("the switch moved on its own", toggle.isChecked)
        assertTrue(toggle.busy)
        assertEquals(0.55f, toggle.alpha, 0.001f)

        // A second tap while waiting asks for nothing.
        toggle.performClick()
        assertEquals(listOf(true), asked)

        toggle.isChecked = true
        toggle.busy = false
        assertEquals(1f, toggle.alpha, 0.001f)
        toggle.performClick()
        assertEquals(listOf(true, false), asked)

        toggle.busy = false
        toggle.isEnabled = false
        toggle.performClick()
        assertEquals(listOf(true, false), asked)
        assertEquals(0.4f, toggle.alpha, 0.001f)
    }

    @Test
    fun `a switch says what it is and whether it is on to a screen reader, and is big enough to hit`() {
        val toggle = ThemedToggle(context)
        toggle.use(theme("glow", "glow", "dark"))
        toggle.isChecked = true
        assertEquals("android.widget.Switch", toggle.accessibilityClassName.toString())
        val info = AccessibilityNodeInfo.obtain()
        toggle.onInitializeAccessibilityNodeInfo(info)
        assertTrue(info.isCheckable)
        assertTrue(info.isChecked)

        toggle.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val density = context.resources.displayMetrics.density
        assertTrue("${toggle.measuredHeight} px high", toggle.measuredHeight >= 44 * density)
        assertTrue("${toggle.measuredWidth} px wide", toggle.measuredWidth >= 48 * density)
    }

    @Test
    fun `the choice is kept, follows the phone in auto, and ignores nonsense`() {
        assertEquals(ThemeStore.DEFAULT, ThemeStore.choice(context))
        assertEquals(9, ThemeStore.styles(context).size)
        assertEquals(ThemeStore.styles(context).keys, ThemeStore.colours(context).keys)

        val night = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        assertEquals("light", ThemeStore.mode(context))
        assertEquals("dark", ThemeStore.mode(context.createConfigurationContext(night)))

        var told = 0
        val stop = ThemeStore.onChange { told++ }
        ThemeStore.set(context, ThemeStore.Choice("paper", "earth", "light"))
        assertEquals(1, told)
        assertEquals(ThemeStore.Choice("paper", "earth", "light"), ThemeStore.choice(context))
        assertEquals("light", ThemeStore.mode(context.createConfigurationContext(night)))
        assertEquals(Theme.argb("#eee7d6"), ThemeStore.theme(context).background)
        assertEquals("rule", ThemeStore.theme(context).choice("card"))

        ThemeStore.set(context, ThemeStore.Choice("no-such-style", "earth", "light"))
        assertEquals(1, told)
        assertEquals("paper", ThemeStore.choice(context).style)

        stop()
        ThemeStore.set(context, ThemeStore.Choice("glow", "glow", "dark"))
        assertEquals(1, told)
        assertNull(ThemeStore.styles(context)["no-such-style"])
    }

    /**
     * Give [view] the focus as a keyboard would. A test's window is always in
     * touch mode, where only a view that takes the focus from a touch can have it.
     */
    private fun focus(view: View) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        assertTrue("the view took the focus", view.requestFocus())
    }

    @Test
    fun `whatever has the keyboard is ringed in a colour that stands out, light and dark`() {
        for (mode in listOf("light", "dark")) {
            val theme = theme("signal", "signal", mode)
            val skin = Skin(context, theme)
            val page = over(theme.surface, theme.background)
            assertTrue("$mode: the ring on a card", Theme.contrast(theme.ring, page) >= 3.0)
            assertTrue("$mode: the ring on the page", Theme.contrast(theme.ring, theme.background) >= 3.0)

            val chip = TextView(context).also { skin.chip(it) }
            val button = TextView(context).also { skin.button(it) }
            val tile = View(context).also { skin.tile(it, theme.tile(on = false)) }
            val nav = TextView(context).also { skin.navItem(it, current = false, alongLeft = false) }
            for (view in listOf(chip, button, tile, nav)) {
                val ring = view.foreground as FocusRing
                assertEquals("$mode: nothing is ringed until it has the focus", 0, ring.shown())
                focus(view)
                assertEquals(mode, theme.ring, ring.shown())
            }

            val toggle = ThemedToggle(context).also { it.use(theme) }
            assertNull(toggle.focusRing())
            focus(toggle)
            assertEquals(mode, theme.ring, toggle.focusRing())
        }

        // On a tile with a colour of its own, the ring is the tile's text colour, which is readable on it.
        val volt = theme("volt", "volt", "dark")
        val look = volt.tile(on = true)
        val onTile = ThemedToggle(context).also { it.use(volt, look.palette) }
        focus(onTile)
        assertEquals(volt.onText, onTile.focusRing())
        assertTrue(Theme.contrast(volt.onText, over(look.fill, volt.background)) >= 3.0)
        val tile = View(context).also { Skin(context, volt).tile(it, look) }
        focus(tile)
        assertEquals(volt.onText, (tile.foreground as FocusRing).shown())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the ring is drawn along the edge of a chip that has the keyboard`() {
        for (mode in listOf("light", "dark")) {
            val theme = theme("signal", "signal", mode)
            val chip = TextView(context).also { Skin(context, theme).chip(it) }
            chip.text = "Lights"
            chip.measure(
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY),
            )
            chip.layout(0, 0, 200, 56)
            fun edge(): Int {
                val bitmap = Bitmap.createBitmap(200, 56, Bitmap.Config.ARGB_8888)
                chip.draw(Canvas(bitmap))
                return bitmap.getPixel(100, 1)
            }
            val before = edge()
            focus(chip)
            val after = edge()
            assertTrue("$mode: the edge changed", before != after)
            assertColour("$mode: the edge of the chip", "#%06x".format(theme.ring and 0xffffff), after)
        }
    }

    @Test
    fun `a chosen chip and a primary button stay readable on a tile of inverted colours`() {
        for (mode in listOf("light", "dark")) {
            val theme = theme("paper", "paper", mode)
            val skin = Skin(context, theme)
            val look = theme.tile(on = true)
            assertEquals("$mode: the tile's text is the page's colour", theme.background, look.palette.ink)
            val tile = over(look.fill, theme.background)

            val chip = TextView(context).also { skin.chip(it, selected = true, palette = look.palette) }
            val chipFill = over((chip.background as FaceDrawable).fill, tile)
            assertTrue("$mode: the chip stands out from the tile", Theme.contrast(chipFill, tile) >= 3.0)
            assertTrue("$mode: the chip's label", Theme.contrast(chip.currentTextColor, chipFill) >= 4.5)

            val button = TextView(context).also { skin.button(it, Skin.ButtonKind.PRIMARY, look.palette) }
            val buttonFill = over((button.background as FaceDrawable).fill, tile)
            assertTrue("$mode: the button's label", Theme.contrast(button.currentTextColor, buttonFill) >= 4.5)

            // Off a tile, both are as before: the text colour filled, the page's colour on it.
            skin.chip(chip, selected = true)
            assertEquals(theme.text, (chip.background as FaceDrawable).fill)
            assertEquals(theme.background, chip.currentTextColor)
            skin.button(button, Skin.ButtonKind.PRIMARY)
            assertEquals(theme.background, button.currentTextColor)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the ring shows on a chosen chip that is filled with the ring's own colour`() {
        for (mode in listOf("light", "dark")) {
            val theme = theme("signal", "signal", mode)
            val chip = TextView(context).also { Skin(context, theme).chip(it, selected = true) }
            val fill = over((chip.background as FaceDrawable).fill, over(theme.surface, theme.background))
            chip.text = "Lights"
            chip.measure(
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY),
            )
            chip.layout(0, 0, 200, 56)
            // The ring's outer band is the top two rows of the chip, and its inner band starts at the third.
            fun rows(): List<Int> {
                val bitmap = Bitmap.createBitmap(200, 56, Bitmap.Config.ARGB_8888)
                chip.draw(Canvas(bitmap))
                return listOf(bitmap.getPixel(100, 1), bitmap.getPixel(100, 2))
            }
            val before = rows()
            focus(chip)
            val after = rows()
            assertTrue("$mode: the chip changed when it took the focus", before != after)
            val best = after.maxOf { Theme.contrast(it, fill) }
            assertTrue("$mode: the ring on the chip's own fill is $best to 1", best >= 3.0)
        }

        // In light Signal the ring colour is the very colour a chosen chip is filled with: only the inner band shows.
        val light = theme("signal", "signal", "light")
        val chip = TextView(context).also { Skin(context, light).chip(it, selected = true) }
        val ring = chip.foreground as FocusRing
        val fill = over((chip.background as FaceDrawable).fill, over(light.surface, light.background))
        assertTrue("the ring colour is lost on the fill", Theme.contrast(ring.colour, fill) < 3.0)
        assertTrue("the inner band is not", Theme.contrast(ring.inner, fill) >= 3.0)
    }

    @Test
    fun `the ring stands out on the face of every control, in every style with every colour file`() {
        var checked = 0
        for (style in ThemeStore.styles(context).keys) {
            for (colours in ThemeStore.colours(context).keys) {
                for (mode in listOf("light", "dark")) {
                    val theme = theme(style, colours, mode)
                    val skin = Skin(context, theme)
                    val on = theme.tile(on = true)
                    val controls = listOf(
                        Triple("a chip", TextView(context).also { skin.chip(it) }, theme.base),
                        Triple("a chosen chip", TextView(context).also { skin.chip(it, selected = true) }, theme.base),
                        Triple("a button", TextView(context).also { skin.button(it) }, theme.base),
                        Triple("a primary button", TextView(context).also { skin.button(it, Skin.ButtonKind.PRIMARY) }, theme.base),
                        Triple("the current navigation item", TextView(context).also { skin.navItem(it, current = true, alongLeft = false) }, theme.base),
                        Triple("a tile that is off", View(context).also { skin.tile(it, theme.tile(on = false)) }, theme.base),
                        Triple("a tile that is on", View(context).also { skin.tile(it, on) }, on.palette),
                        Triple("a chosen chip on a tile that is on", TextView(context).also { skin.chip(it, selected = true, palette = on.palette) }, on.palette),
                        Triple(
                            "a primary button on a tile that is on",
                            TextView(context).also { skin.button(it, Skin.ButtonKind.PRIMARY, on.palette) }, on.palette,
                        ),
                    )
                    for ((what, view, palette) in controls) {
                        val ring = view.foreground as FocusRing
                        val face = view.background as? FaceDrawable
                        val under = over(palette.face, theme.background)
                        for (fill in (face?.gradient?.toList() ?: listOf(face?.fill ?: 0)).map { over(it, under) }) {
                            val best = maxOf(Theme.contrast(ring.colour, fill), Theme.contrast(ring.inner, fill))
                            assertTrue("$style with $colours, $mode: the ring on the face of $what is $best to 1", best >= 3.0)
                            checked++
                        }
                    }
                }
            }
        }
        assertTrue("$checked faces were checked", checked >= 9 * 9 * 2 * 9)
    }
}

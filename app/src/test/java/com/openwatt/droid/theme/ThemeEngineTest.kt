package com.openwatt.droid.theme

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The engine against the web client's own tests, and against what the web's
 * engine makes of every built-in style with every built-in colour file.
 *
 * `theme-web-cases.json` and the theme files under `assets/themes` are written
 * from the web client's source; neither is edited by hand.
 */
class ThemeEngineTest {
    private fun files(kind: String): Map<String, String> =
        File("src/main/assets/themes/$kind").listFiles()!!.sortedBy { it.name }
            .associate { it.nameWithoutExtension to it.readText() }

    private val styles = files("style")
    private val colours = files("colours")

    private val web: JsonObject = JsonParser.parseString(
        javaClass.classLoader!!.getResource("theme-web-cases.json")!!.readText(),
    ).asJsonObject

    @Test
    fun `a style file takes defaults for what it leaves out`() {
        val read = ThemeEngine.readStyle("name Bare\nradius 3")
        assertEquals("Bare", read.style.name)
        assertEquals(3.0, read.style.number("radius"), 0.0)
        assertEquals(12.0, read.style.number("gap"), 0.0)
        for ((key, values) in ThemeEngine.CHOICES) assertEquals(key, values.first(), read.style.choice(key))
        assertEquals(emptyList<String>(), read.bad)
        assertEquals(emptyList<String>(), read.ignored)
    }

    @Test
    fun `an unknown line is skipped and a bad value is reported with its line`() {
        val read = ThemeEngine.readStyle("name Odd\nsparkle lots\ntoggle round\nradius wide\ngap 6")
        assertEquals(listOf("sparkle"), read.ignored)
        assertEquals("pill", read.style.choice("toggle"))
        assertEquals(12.0, read.style.number("radius"), 0.0)
        assertEquals(6.0, read.style.number("gap"), 0.0)
        assertEquals(
            listOf(
                "Line 3: toggle can be pill, square, outline. Using pill.",
                "Line 4: radius needs a number. Using 12.",
            ),
            read.bad,
        )
    }

    @Test
    fun `a colour file gives each mode its own colours`() {
        val light = ThemeEngine.readColours(colours.getValue("signal"), "light")
        val dark = ThemeEngine.readColours(colours.getValue("signal"), "dark")
        assertEquals("Signal", light.name)
        assertEquals("#e5e2da", light.colours["background"])
        assertEquals("#131314", dark.colours["background"])
        assertEquals(emptyList<String>(), light.bad)
        assertEquals(ThemeEngine.ROLES.sorted(), light.colours.keys.sorted())
    }

    @Test
    fun `a missing or malformed colour takes a plain default and is reported`() {
        val read = ThemeEngine.readColours("name Thin\nlight\ntext #101010\naccent orange\ndark\ntext #f0f0f0", "light")
        assertEquals("#101010", read.colours["text"])
        assertEquals("#3d7be0", read.colours["accent"])
        assertTrue("accent" in read.missing && "background" in read.missing)
        assertTrue(read.bad.first(), read.bad.first().startsWith("Line 4: accent needs a colour"))
        assertTrue(read.bad.last(), read.bad.last().startsWith("No light colour for "))
    }

    @Test
    fun `colour sums`() {
        assertEquals("#808080", ThemeEngine.over("#ffffff80", "#000000"))
        assertEquals("#404040", ThemeEngine.mix("#ffffff", "#000000", 0.25))
        assertEquals(21.0, ThemeEngine.contrast("#000000", "#ffffff"), 1e-12)
        assertTrue(abs(ThemeEngine.contrast("#777777", "#ffffff") - 4.48) < 0.01)
    }

    @Test
    fun `a colour too light to read as text is swapped for the text colour`() {
        val style = ThemeEngine.readStyle(styles.getValue("signal")).style
        val light = ThemeEngine.readColours(colours.getValue("signal"), "light").colours
        val resolved = ThemeEngine.resolve(style, light, "light")
        assertEquals(listOf("accent words"), resolved.swaps)
        assertEquals(light["text"], resolved.derived["accentText"])
        // in dark the orange reads well, so the theme's own colour is kept
        val dark = ThemeEngine.readColours(colours.getValue("signal"), "dark").colours
        assertEquals(dark["accent"], ThemeEngine.resolve(style, dark, "dark").derived["accentText"])
    }

    @Test
    fun `every style with every colour file resolves as it does on the web`() {
        val cases = web.getAsJsonArray("cases")
        assertEquals(styles.size * colours.size * 2, cases.size())
        for (element in cases) {
            val case = element.asJsonObject
            val mode = case.get("mode").asString
            val label = "${case.get("style").asString} with ${case.get("colours").asString}, $mode"
            val style = ThemeEngine.readStyle(styles.getValue(case.get("style").asString)).style
            val read = ThemeEngine.readColours(colours.getValue(case.get("colours").asString), mode)
            val resolved = ThemeEngine.resolve(style, read.colours, mode)

            val derived = case.getAsJsonObject("derived").entrySet().associate { it.key to it.value.asString }
            assertEquals(label, derived, resolved.derived)
            assertEquals(label, case.getAsJsonArray("swaps").map { it.asString }, resolved.swaps)

            val checks = case.getAsJsonArray("checks").map { it.asJsonObject }
            assertEquals(label, checks.map { it.get("what").asString }, resolved.checks.map { it.what })
            checks.forEachIndexed { i, check ->
                val what = "$label, ${check.get("what").asString}"
                assertEquals(what, check.get("ratio").asDouble, resolved.checks[i].ratio, 1e-9)
                assertEquals(what, check.get("floor").asDouble, resolved.checks[i].floor, 0.0)
            }
        }
    }

    @Test
    fun `every built-in colour file is readable with every style`() {
        val checked = ThemeEngine.checkColourFiles(colours)
        val expected = web.getAsJsonObject("check")
        assertEquals(emptyList<String>(), checked.faults)
        assertEquals(expected.get("checks").asInt, checked.checks)
        assertTrue("only ${checked.checks} checks ran", checked.checks > 4000)
        assertEquals(mapOf("signal light" to listOf("accent words")), checked.swaps)
        assertEquals(styles.keys, colours.keys)
        for ((name, text) in styles) assertEquals(name, emptyList<String>(), ThemeEngine.readStyle(text).bad)
    }

    @Test
    fun `a colour file with unreadable text or a missing colour is refused`() {
        val signal = colours.getValue("signal")
        val faded = signal.replace("muted #66635a", "muted #c9c6bc")
        val fadedFaults = ThemeEngine.checkColourFiles(mapOf("faded" to faded)).faults
        assertTrue(
            fadedFaults.joinToString("; "),
            fadedFaults.any { Regex("""^faded light: small text is \d\.\d\d:1, needs 4\.5:1$""").matches(it) },
        )

        val half = signal.substring(0, signal.indexOf("dark"))
        assertTrue(
            ThemeEngine.checkColourFiles(mapOf("half" to half)).faults.any { it.startsWith("half dark: No dark colour for ") },
        )

        // An accent that reads on a card can still be lost as a focus ring on the page around the card.
        val lostRing = signal
            .replace(Regex("^background #\\w+$", RegexOption.MULTILINE), "background #8a8a8a")
            .replace(Regex("^surface #\\w+$", RegexOption.MULTILINE), "surface #ffffff")
            .replace(Regex("^accent #\\w+$", RegexOption.MULTILINE), "accent #6e6e6e")
        val ringFaults = ThemeEngine.checkColourFiles(mapOf("lostRing" to lostRing)).faults
            .filter { it.startsWith("lostRing light: focus ring") }
        assertTrue(
            ringFaults.joinToString("; "),
            Regex("""^lostRing light: focus ring is 1\.\d\d:1, needs 3:1$""").matches(ringFaults.joinToString("; ")),
        )
    }
}

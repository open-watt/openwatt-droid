package com.openwatt.droid.theme

import kotlin.math.pow

/**
 * Theme engine, the same as the web client's.
 *
 * A theme is two small text files, one `property value` per line. A style file
 * says how widgets are shaped; a colour file says what colours they use, once
 * under `light` and once under `dark`. Any style works with any colour file.
 *
 * Nothing here draws. Reading, the colour sums and the contrast floor are plain
 * functions that give the same answers as the web's, so both apps show a theme
 * the same way. Colours are `#rrggbb` or `#rrggbbaa` text, as in the files.
 */
object ThemeEngine {

    /** Named choices a style file can make. The first value is the default. */
    val CHOICES: Map<String, List<String>> = linkedMapOf(
        "font" to listOf("plain", "condensed", "mono", "humanist", "grotesque"),
        "headings" to listOf("same", "serif"),
        "numbers" to listOf("bold", "light"),
        "label" to listOf("plain", "caps"),
        "buttons" to listOf("plain", "caps"),
        "card" to listOf("box", "rule", "raised", "glass"),
        "shadow" to listOf("none", "soft", "glow"),
        "tabs" to listOf("pill", "underline", "filled"),
        "toggle" to listOf("pill", "square", "outline"),
        "slider" to listOf("line", "fader", "bar", "blocks"),
        "segments" to listOf("inset", "boxed", "filled"),
        "chips" to listOf("pill", "square", "outline"),
        "selected" to listOf("tint", "fill", "edge", "outline", "pressed", "invert", "bright"),
        "fill" to listOf("lights", "by-kind"),
    )

    /** Sizes a style file can set, in dp, with their defaults. */
    val NUMBERS: Map<String, Double> = linkedMapOf(
        "radius" to 12.0, "control-radius" to 8.0, "border" to 1.0, "gap" to 12.0, "margin" to 14.0, "text" to 13.5,
    )

    /** The colours every colour file gives for each mode. */
    val ROLES = listOf(
        "background", "surface", "text", "muted", "line", "accent", "on-accent", "on",
        "warning", "solar", "battery", "grid", "heat",
    )

    /** A page gradient and the far end of a gradient button. */
    private val EXTRAS = listOf("wash", "accent-to")

    /** Text must reach this contrast against whatever it sits on. */
    const val CONTRAST_FLOOR = 4.5

    /** A focus ring is a shape, not text: it must reach this against what is around it. */
    const val RING_FLOOR = 3.0

    private val HEX = Regex("^#([0-9a-f]{6}|[0-9a-f]{8})$", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""^\+?(\d+\.?\d*|\.\d+)(e[+-]?\d+)?$""", RegexOption.IGNORE_CASE)

    /** How widgets are shaped: one value for each of [CHOICES] and [NUMBERS]. */
    data class Style(
        val name: String = "Unnamed",
        val choices: Map<String, String> = emptyMap(),
        val numbers: Map<String, Double> = emptyMap(),
    ) {
        fun choice(key: String): String = choices[key] ?: CHOICES.getValue(key).first()
        fun number(key: String): Double = numbers[key] ?: NUMBERS.getValue(key)
    }

    class StyleFile(val style: Style, val bad: List<String>, val ignored: List<String>)

    class ColourFile(
        val colours: Map<String, String>,
        val name: String,
        val bad: List<String>,
        val ignored: List<String>,
        val missing: List<String>,
    )

    private class Line(val value: String, val number: Int)

    private class Parsed {
        val top = LinkedHashMap<String, Line>()
        val light = LinkedHashMap<String, Line>()
        val dark = LinkedHashMap<String, Line>()
        val bad = mutableListOf<String>()
    }

    /** Split a theme file into its lines. A line with a key and no value is reported. */
    private fun parseFile(text: String): Parsed {
        val parsed = Parsed()
        var section = parsed.top
        text.split('\n').forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("//")) return@forEachIndexed
            val words = line.split(Regex("\\s+"))
            val key = words[0]
            val rest = words.drop(1)
            if ((key == "light" || key == "dark") && rest.isEmpty()) {
                section = if (key == "light") parsed.light else parsed.dark
            } else if (rest.isEmpty()) {
                parsed.bad += "Line ${index + 1}: \"$key\" has no value"
            } else {
                section[key] = Line(rest.joinToString(" "), index + 1)
            }
        }
        return parsed
    }

    /**
     * Read a style file. An unknown property is skipped, a missing one takes its
     * default, and a bad value takes the default and is reported with its line.
     */
    fun readStyle(text: String): StyleFile {
        val parsed = parseFile(text)
        val choices = CHOICES.mapValuesTo(LinkedHashMap()) { it.value.first() }
        val numbers = LinkedHashMap(NUMBERS)
        val ignored = mutableListOf<String>()

        for ((key, line) in parsed.top) {
            if (key == "name") continue
            val allowed = CHOICES[key]
            if (allowed != null) {
                if (line.value in allowed) choices[key] = line.value
                else parsed.bad += "Line ${line.number}: $key can be ${allowed.joinToString(", ")}. Using ${choices[key]}."
            } else if (key in NUMBERS) {
                if (NUMBER.matches(line.value)) numbers[key] = line.value.toDouble()
                else parsed.bad += "Line ${line.number}: $key needs a number. Using ${plain(numbers.getValue(key))}."
            } else {
                ignored += key
            }
        }
        return StyleFile(Style(parsed.top["name"]?.value ?: "Unnamed", choices, numbers), parsed.bad, ignored)
    }

    /** A number as the files write it: 12, not 12.0. */
    private fun plain(number: Double) = if (number % 1.0 == 0.0) number.toLong().toString() else number.toString()

    private fun plainColours(dark: Boolean): Map<String, String> = linkedMapOf(
        "background" to if (dark) "#141414" else "#f2f2f2",
        "surface" to if (dark) "#202020" else "#ffffff",
        "text" to if (dark) "#eeeeee" else "#141414",
        "muted" to if (dark) "#999999" else "#666666",
        "line" to if (dark) "#333333" else "#d0d0d0",
        "accent" to "#3d7be0",
        "on-accent" to "#ffffff",
        "on" to "#f2b527",
        "warning" to if (dark) "#ff9a6e" else "#a8431b",
        "solar" to "#c98a00",
        "battery" to "#12a37a",
        "grid" to "#6a8cf5",
        "heat" to "#e8663f",
    )

    /**
     * Read one mode of a colour file, `light` or `dark`. Both modes are checked,
     * so a fault in the mode not in use is still reported.
     */
    fun readColours(text: String, mode: String): ColourFile {
        val parsed = parseFile(text)
        val colours = LinkedHashMap<String, String>()
        val ignored = mutableListOf<String>()

        for ((section, lines) in listOf("light" to parsed.light, "dark" to parsed.dark)) {
            for ((key, line) in lines) {
                val wanted = section == mode
                if (key in ROLES) {
                    if (!HEX.matches(line.value)) parsed.bad += "Line ${line.number}: $key needs a colour like #1b1b19"
                    else if (wanted) colours[key] = line.value.lowercase()
                } else if (key in EXTRAS) {
                    if (!line.value.split(' ').all { HEX.matches(it) }) parsed.bad += "Line ${line.number}: $key needs colours"
                    else if (wanted) colours[key] = line.value.lowercase()
                } else if (key !in ignored) {
                    ignored += key
                }
            }
        }

        val missing = ROLES.filter { it !in colours }
        if (missing.isNotEmpty()) parsed.bad += "No $mode colour for ${missing.joinToString(", ")}. Using plain defaults."
        return ColourFile(
            colours = LinkedHashMap(plainColours(mode == "dark")).apply { putAll(colours) },
            name = parsed.top["name"]?.value ?: "Unnamed",
            bad = parsed.bad, ignored = ignored, missing = missing,
        )
    }

    // ----- colour sums, the same arithmetic as the web's -----

    /** Red, green, blue and alpha, each 0 to 255. A colour written without alpha is solid. */
    fun channels(hex: String): DoubleArray = DoubleArray(4) { n ->
        val i = 1 + n * 2
        if (hex.length > i + 1) hex.substring(i, i + 2).toInt(16).toDouble() else 255.0
    }

    private fun toHex(r: Double, g: Double, b: Double): String =
        "#" + listOf(r, g, b).joinToString("") { Math.round(it).toString(16).padStart(2, '0') }

    /** A possibly see-through colour laid over a solid one. */
    fun over(colour: String, background: String): String {
        val top = channels(colour)
        val under = channels(background)
        val alpha = top[3] / 255
        return toHex(
            top[0] * alpha + under[0] * (1 - alpha),
            top[1] * alpha + under[1] * (1 - alpha),
            top[2] * alpha + under[2] * (1 - alpha),
        )
    }

    /** [amount] of the first colour mixed into the second. */
    fun mix(a: String, b: String, amount: Double): String {
        val top = channels(a)
        val under = channels(b)
        return toHex(
            top[0] * amount + under[0] * (1 - amount),
            top[1] * amount + under[1] * (1 - amount),
            top[2] * amount + under[2] * (1 - amount),
        )
    }

    private fun luminance(hex: String): Double {
        val c = channels(hex)
        fun linear(v: Double): Double {
            val s = v / 255
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(c[0]) + 0.7152 * linear(c[1]) + 0.0722 * linear(c[2])
    }

    /** WCAG contrast between two solid colours. */
    fun contrast(a: String, b: String): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    class Check(val what: String, val ratio: Double, val floor: Double)

    /**
     * The colours a theme does not write down.
     *
     * [derived] holds them by the web's names: `accentText`, `onAccent`,
     * `warnText`, `onText`, `onDim`, and for a style that fills tiles by kind
     * `heatText`, `heatDim`, `carFill`, `carText`, `carDim`. A `…Dim` value is
     * how much of the text colour small text keeps, as a percentage like `68%`.
     */
    class Resolved(val derived: Map<String, String>, val swaps: List<String>, val checks: List<Check>)

    /**
     * Work out the colours a theme does not write down: text on an accent button,
     * text on a tile that is on, how far small text may be dimmed, and so on. Each
     * is worked out once, here, with the contrast floor.
     *
     * Where the theme's own colour would be hard to read as text, the plain text
     * colour (or black or white) is used instead and the swap is noted. So every
     * pairing a colour file can produce is readable, without checking pairs.
     */
    fun resolve(style: Style, colours: Map<String, String>, mode: String): Resolved {
        fun c(role: String) = colours.getValue(role)
        val pages = colours["wash"]?.split(' ') ?: listOf(c("background"))
        // A raised or ruled card is the page itself; any other card is laid over it.
        val flat = style.choice("card") == "raised" || style.choice("card") == "rule"
        val cards = pages.map { page -> if (flat) page else over(c("surface"), page) }
        val swaps = mutableListOf<String>()
        val checks = mutableListOf<Check>()
        val derived = LinkedHashMap<String, String>()

        // A foreground and its backgrounds are functions of the card and the page
        // under it, because a see-through card differs across a page gradient.
        fun fixed(hex: String): Paint = { _, _ -> hex }
        val onCard: List<Paint> = listOf { card, _ -> card }
        fun worst(fg: Paint, backgrounds: List<Paint>): Double = backgrounds.minOf { bg ->
            cards.indices.minOf { i ->
                val under = bg(cards[i], pages[i])
                contrast(over(fg(cards[i], pages[i]), under), under)
            }
        }
        fun record(what: String, fg: Paint, backgrounds: List<Paint>, floor: Double = CONTRAST_FLOOR) {
            checks += Check(what, worst(fg, backgrounds), floor)
        }
        fun pick(what: String, wanted: String, backgrounds: List<Paint>, fallback: String): String {
            val readable = worst(fixed(wanted), backgrounds) >= CONTRAST_FLOOR
            if (!readable) swaps += what
            record(what, fixed(if (readable) wanted else fallback), backgrounds)
            return if (readable) wanted else fallback
        }
        fun blackOrWhite(backgrounds: List<Paint>): String =
            if (worst(fixed("#ffffff"), backgrounds) > worst(fixed("#000000"), backgrounds)) "#ffffff" else "#000000"
        // Small text is dimmed towards its background, but only as far as it stays readable.
        fun dimmest(what: String, fg: Paint, backgrounds: List<Paint>): String {
            fun dimmed(amount: Double): Paint = { card, page ->
                val under = backgrounds[0](card, page)
                mix(over(fg(card, page), under), under, amount)
            }
            val amount = listOf(0.68, 0.8, 0.9, 1.0).first { it == 1.0 || worst(dimmed(it), backgrounds) >= CONTRAST_FLOOR }
            record(what, fg, backgrounds)
            record("$what small text", dimmed(amount), backgrounds)
            return "${Math.round(amount * 100)}%"
        }

        record("text", fixed(c("text")), onCard)
        record("small text", fixed(c("muted")), onCard)
        record("chosen chip", { card, _ -> card }, listOf { card, _ -> over(c("text"), card) })

        val accentText = pick("accent words", c("accent"), onCard, c("text"))
        derived["accentText"] = accentText
        // The ring round whatever has the focus is drawn in that colour, on a card or on the page.
        record("focus ring", fixed(accentText), listOf({ card, _ -> card }, { _, page -> page }), RING_FLOOR)

        val accentFills = mutableListOf<Paint>({ card, _ -> over(c("accent"), card) })
        colours["accent-to"]?.let { far -> accentFills += { card, _ -> over(far, card) } }
        derived["onAccent"] = pick("primary button", c("on-accent"), accentFills, blackOrWhite(accentFills))

        derived["warnText"] = pick(
            "warning chip", c("warning"),
            listOf { card, _ -> mix(over(c("warning"), card), card, 0.17) }, c("text"),
        )

        val onFill: List<Paint> = listOf { card, _ -> over(c("on"), card) }
        val onText = blackOrWhite(onFill)
        derived["onText"] = onText
        val text = fixed(c("text"))
        val onTile: Pair<Paint, List<Paint>>? = when (style.choice("selected")) {
            "fill" -> fixed(onText) to onFill
            "invert" -> Pair<Paint, List<Paint>>({ _, page -> page }, listOf { card, _ -> over(c("text"), card) })
            "tint" -> text to listOf<Paint> { card, _ -> mix(over(c("on"), card), card, 0.3) }
            "edge" -> text to listOf<Paint> { card, _ -> mix(over(c("on"), card), card, 0.14) }
            "bright" -> text to listOf<Paint> { card, _ -> over(if (mode == "light") "#fffffff0" else "#ffffff3d", card) }
            else -> null
        }
        derived["onDim"] = if (onTile != null) dimmest("on tile", onTile.first, onTile.second) else "68%"

        if (style.choice("fill") == "by-kind") {
            val heatFill: List<Paint> = listOf { card, _ -> over(c("heat"), card) }
            val carFillOf: Paint = { _, page -> over(c("battery"), page) }
            val heatText = blackOrWhite(heatFill)
            derived["heatText"] = heatText
            derived["heatDim"] = dimmest("heating tile", fixed(heatText), heatFill)
            derived["carFill"] = carFillOf(cards[0], pages[0])
            val carText = blackOrWhite(listOf(carFillOf))
            derived["carText"] = carText
            derived["carDim"] = dimmest("car tile", fixed(carText), listOf(carFillOf))
        }
        return Resolved(derived, swaps, checks)
    }

    /** The style choices that decide which colours sit on which. */
    private val MEETINGS: List<Style> = CHOICES.getValue("selected").flatMap { selected ->
        CHOICES.getValue("fill").flatMap { fill ->
            listOf("box", "rule").map { card ->
                Style(choices = mapOf("selected" to selected, "fill" to fill, "card" to card))
            }
        }
    }

    /**
     * [faults] are reasons a colour file must not be offered. [swaps] are places
     * the engine draws a plainer colour than the theme asked for, to stay readable.
     */
    class Checked(val checks: Int, val faults: List<String>, val swaps: Map<String, List<String>>)

    /**
     * The check a colour file must pass before it is offered to anyone.
     *
     * A colour file can be paired with any style, so it is run through every
     * style choice that changes which colours meet. If no text and no focus ring
     * falls short of its contrast floor under any of them, the file is safe with
     * every style. Blur and shadows are not covered.
     *
     * @param colourFiles name to colour file text
     */
    fun checkColourFiles(colourFiles: Map<String, String>): Checked {
        var checks = 0
        val faults = LinkedHashSet<String>()
        val swaps = LinkedHashMap<String, List<String>>()

        for ((name, text) in colourFiles) {
            for (mode in listOf("light", "dark")) {
                val read = readColours(text, mode)
                for (line in read.bad) faults += "$name $mode: $line"
                if (read.missing.isNotEmpty()) continue

                val lowest = LinkedHashMap<String, Check>()
                val swapped = LinkedHashSet<String>()
                for (meeting in MEETINGS) {
                    val resolved = resolve(meeting, read.colours, mode)
                    for (check in resolved.checks) {
                        checks++
                        val seen = lowest[check.what]
                        if (seen == null || check.ratio < seen.ratio) lowest[check.what] = check
                    }
                    swapped += resolved.swaps
                }
                for ((what, check) in lowest) {
                    if (check.ratio < check.floor) {
                        faults += "$name $mode: $what is ${"%.2f".format(java.util.Locale.ROOT, check.ratio)}:1, " +
                            "needs ${plain(check.floor)}:1"
                    }
                }
                if (swapped.isNotEmpty()) swaps["$name $mode"] = swapped.toList()
            }
        }
        return Checked(checks, faults.toList(), swaps)
    }
}

/** A colour that depends on the card it is drawn on and the page under that card. */
private typealias Paint = (card: String, page: String) -> String

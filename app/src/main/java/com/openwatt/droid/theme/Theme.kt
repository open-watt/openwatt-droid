package com.openwatt.droid.theme

/**
 * The colours a widget draws with where it sits.
 *
 * Most widgets use the theme's own [Theme.base]. A tile that is on, or filled
 * by its kind, changes some of them for everything inside it, so a toggle on an
 * orange tile is drawn in that tile's text colour. This is the web stylesheet's
 * cascade, worked out once per tile state. Colours are ARGB ints.
 */
data class Palette(
    /** Text. */
    val ink: Int,
    /** Small and secondary text. */
    val ink2: Int,
    /** Faint lines and outlines. */
    val ink3: Int,
    /** The empty part of a toggle or slider, and the bed of a segmented choice. */
    val track: Int,
    /** The moving part of a toggle or slider. */
    val knob: Int,
    /** The moving part of a round toggle that is on. */
    val knobOn: Int,
    /** The filled part of a slider. */
    val sliderFill: Int,
    /** A control that is on, and a primary button. */
    val accent: Int,
    /** What is drawn on [accent]. */
    val onAccent: Int,
    /** The knob of an outline toggle that is on. */
    val toggleKnobOn: Int,
    /** The box behind an icon. */
    val iconBox: Int,
    /** The icon in that box. */
    val iconInk: Int,
    /** The face all this lies on: the card's surface, or the tile's own fill. */
    val face: Int,
)

/** How a tile is drawn: its face, its rim and the colours of what is on it. */
data class TileLook(
    val fill: Int,
    val border: Int,
    /** A bar along the top edge, or 0 for none. */
    val topBar: Int,
    /** A line just inside the rim, or 0 for none. */
    val innerRing: Int,
    /** Drawn sunk into the page. */
    val pressed: Boolean,
    /** The colour of the state line under the name, when it differs from [Palette.ink2]. */
    val stateInk: Int?,
    val palette: Palette,
)

/**
 * One theme, ready to draw with: a style file and one mode of a colour file,
 * with every colour the web stylesheet works out from them.
 *
 * Sizes are dp. The names follow the web's stylesheet, `css/next.css`.
 */
class Theme(val style: ThemeEngine.Style, val colours: Map<String, String>, val mode: String) {
    val dark: Boolean get() = mode == "dark"
    private val resolved = ThemeEngine.resolve(style, colours, mode)

    /** Places where a plainer colour is drawn than the colour file asked for, to stay readable. */
    val swaps: List<String> get() = resolved.swaps

    fun choice(key: String) = style.choice(key)
    private fun role(name: String) = argb(colours.getValue(name))
    private fun derived(name: String) = resolved.derived[name]?.let { argb(it) }
    private fun percent(name: String) = (resolved.derived[name] ?: "68%").removeSuffix("%").toInt() / 100f

    // ----- sizes -----
    val radius = style.number("radius").toFloat()
    val controlRadius = style.number("control-radius").toFloat()
    val border = style.number("border").toFloat()
    val gap = style.number("gap").toFloat()
    val margin = style.number("margin").toFloat()

    /** Body text. The web draws its `text` size a tenth larger, so this does too. */
    val textSize = style.number("text").toFloat() * 1.1f

    // ----- the page and its cards -----
    private val raised = choice("card") == "raised"
    private val ruled = choice("card") == "rule"
    val background = role("background")

    /** The colours of a page gradient from its top left to its bottom right, or null for a plain page. */
    val wash: List<Int>? = colours["wash"]?.split(' ')?.map { argb(it) }

    /** The far end of a gradient primary button, or null for a plain one. */
    val accentTo: Int? = colours["accent-to"]?.let { argb(it) }

    /** A raised card is the page itself. */
    val surface = if (raised) background else role("surface")
    val line = if (raised) 0 else role("line")
    val text = role("text")
    val muted = role("muted")
    val accent = role("accent")
    val on = role("on")
    val warning = role("warning")
    val solar = role("solar")
    val battery = role("battery")
    val grid = role("grid")
    val heat = role("heat")

    val accentText = derived("accentText")!!
    val onAccent = derived("onAccent")!!
    val warnText = derived("warnText")!!
    val onText = derived("onText")!!

    /** The ring round whatever has the focus. */
    val ring get() = accentText

    /** A chip carrying a warning. */
    val warnFill = alpha(warning, 0.17f)

    /** Reachable or not is green or red in every theme: a colour file may have no green of its own. */
    val reachOn = if (dark) argb("#34c27c") else argb("#12804a")
    val reachOff = if (dark) argb("#f0604d") else argb("#d0392b")

    /** The two shadows of a raised style: the lit side and the shaded side. */
    val raisedHigh = if (!dark) argb("#ffffff") else mix(argb("#ffffff"), background, 0.07f)
    val raisedLow = mix(argb("#000000"), background, if (dark) 0.45f else 0.18f)

    /** The colours of everything not on a tile of its own colour. */
    val base = Palette(
        ink = text,
        ink2 = muted,
        ink3 = alpha(muted, 0.55f),
        track = if (raised) 0 else alpha(text, 0.14f),
        knob = when {
            !raised -> argb("#ffffff")
            dark -> mix(argb("#ffffff"), background, 0.18f)
            else -> mix(argb("#ffffff"), background, 0.70f)
        },
        // The knob of a switch that is on stands on the accent, so it takes the colour made to be read there.
        // A raised style keeps its white knob.
        knobOn = if (raised) argb("#ffffff") else onAccent,
        sliderFill = on,
        accent = accent,
        onAccent = onAccent,
        toggleKnobOn = background,
        iconBox = if (raised || ruled) 0 else alpha(text, 0.09f),
        iconInk = text,
        face = surface,
    )

    /** The fill behind a search box, a chip and an icon: a little of the text colour. */
    val surface2 = if (raised) 0 else alpha(text, 0.09f)

    /** Which tiles take a colour of their own. */
    enum class TileKind { PLAIN, HEAT, CAR }

    /** How a tile is drawn when it is [on] or off, for a device of [kind]. */
    fun tile(on: Boolean, kind: TileKind = TileKind.PLAIN): TileLook {
        val byKind = choice("fill") == "by-kind" && kind != TileKind.PLAIN
        val selected = choice("selected")
        val plain = TileLook(surface, line, 0, 0, false, null, base)
        // The box behind the icon of anything that is on takes the `on` colour.
        fun lit(palette: Palette) = if (on) palette.copy(iconBox = this.on, iconInk = onText) else palette

        if (byKind || (on && selected == "fill")) {
            val fill = when {
                !byKind -> this.on
                kind == TileKind.HEAT -> heat
                else -> derived("carFill")!!
            }
            val ink = when {
                !byKind -> onText
                kind == TileKind.HEAT -> derived("heatText")!!
                else -> derived("carText")!!
            }
            val dim = percent(if (!byKind) "onDim" else if (kind == TileKind.HEAT) "heatDim" else "carDim")
            return plain.copy(
                fill = fill, border = 0,
                palette = Palette(
                    ink = ink, ink2 = alpha(ink, dim), ink3 = alpha(ink, 0.40f),
                    track = alpha(ink, 0.17f), knob = ink, knobOn = fill, sliderFill = ink,
                    accent = ink, onAccent = fill, toggleKnobOn = fill,
                    iconBox = alpha(ink, 0.14f), iconInk = ink, face = fill,
                ),
            )
        }
        if (!on) return plain

        val dimmed = alpha(text, percent("onDim"))
        return when (selected) {
            "tint" -> plain.copy(
                fill = mixOver(this.on, surface, 0.30f), border = mixOver(this.on, surface, 0.55f),
                palette = lit(base.copy(ink2 = dimmed, face = mixOver(this.on, surface, 0.30f))),
            )
            "edge" -> plain.copy(
                fill = mixOver(this.on, surface, 0.14f), topBar = accent,
                palette = lit(base.copy(ink2 = dimmed, face = mixOver(this.on, surface, 0.14f))),
            )
            "outline" -> plain.copy(innerRing = accent, stateInk = accentText, palette = lit(base))
            "pressed" -> plain.copy(pressed = true, palette = lit(base))
            "invert" -> plain.copy(
                fill = text, border = 0,
                palette = base.copy(
                    ink = background, ink2 = alpha(background, percent("onDim")),
                    track = alpha(background, 0.22f), knob = background, knobOn = text,
                    accent = background, toggleKnobOn = text,
                    iconBox = 0, iconInk = background, face = text,
                ),
            )
            "bright" -> plain.copy(
                fill = if (dark) argb("#ffffff3d") else argb("#fffffff0"),
                border = if (dark) argb("#ffffff6b") else argb("#ffffffff"),
                palette = lit(base.copy(ink2 = dimmed, face = if (dark) argb("#ffffff3d") else argb("#fffffff0"))),
            )
            else -> plain.copy(palette = lit(base))
        }
    }

    companion object {
        /** `#rrggbb` or `#rrggbbaa` as an ARGB int. */
        fun argb(hex: String): Int {
            val c = ThemeEngine.channels(hex)
            return (c[3].toInt() shl 24) or (c[0].toInt() shl 16) or (c[1].toInt() shl 8) or c[2].toInt()
        }

        /** [colour] let through by [amount]: the stylesheet's mix with transparent. */
        fun alpha(colour: Int, amount: Float): Int {
            val a = Math.round((colour ushr 24) * amount)
            return (a shl 24) or (colour and 0xffffff)
        }

        /** [amount] of [a] mixed into [b], alpha included, as the stylesheet mixes two colours. */
        fun mix(a: Int, b: Int, amount: Float): Int {
            val alphaA = (a ushr 24) / 255f * amount
            val alphaB = (b ushr 24) / 255f * (1 - amount)
            val alphaOut = alphaA + alphaB
            if (alphaOut <= 0f) return 0
            fun channel(shift: Int): Int {
                val ca = (a ushr shift) and 0xff
                val cb = (b ushr shift) and 0xff
                return Math.round((ca * alphaA + cb * alphaB) / alphaOut).coerceIn(0, 255)
            }
            return (Math.round(alphaOut * 255) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }

        private fun mixOver(a: Int, b: Int, amount: Float) = mix(a, b, amount)

        private fun luminance(colour: Int): Double {
            fun channel(shift: Int): Double {
                val c = ((colour ushr shift) and 0xff) / 255.0
                return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }

        /** [top] laid over the solid [under], as a screen shows it. */
        fun over(top: Int, under: Int): Int {
            val a = (top ushr 24) / 255f
            fun channel(shift: Int) = Math.round(((top ushr shift) and 0xff) * a + ((under ushr shift) and 0xff) * (1 - a))
            return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }

        /** How far apart two solid colours are, 1 to 21, by the same sum the engine's checks use. */
        fun contrast(a: Int, b: Int): Double {
            val la = luminance(a)
            val lb = luminance(b)
            return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
        }
    }
}

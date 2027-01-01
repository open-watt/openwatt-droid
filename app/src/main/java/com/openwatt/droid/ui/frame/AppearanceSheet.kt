package com.openwatt.droid.ui.frame

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.openwatt.droid.theme.FaceDrawable
import com.openwatt.droid.theme.FlowLayout
import com.openwatt.droid.theme.LineIcon
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.Theme
import com.openwatt.droid.theme.ThemeEngine
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.theme.ThemedSegments

/**
 * How the app looks: style, colours and light or dark, each chosen on its own.
 * A change is drawn at once, behind the sheet and on it. The web client's
 * Appearance sheet, as a sheet from the bottom.
 *
 * Drawing it again makes its controls anew. Whichever had the keyboard gives
 * it to the one that stands in its place, so a person choosing with keys
 * stays on the choice they made.
 */
class AppearanceSheet(private val context: Context) {
    private val dialog = BottomSheetDialog(context)
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context).apply { addView(body) }
    private var stop: (() -> Unit)? = null

    /** The views a person can press, by what they choose: for tests. */
    val modes = ThemedSegments(context)
    val styleChips = LinkedHashMap<String, TextView>()
    val colourSwatches = LinkedHashMap<String, View>()
    private var close: View? = null

    /** The last control that had the keyboard. The system may take it away as the activity stops, before it is asked for. */
    private var last: String? = null

    /** Show the sheet, with the keyboard on the control [focus] names, as [focused] gave it. */
    fun show(focus: String? = null) {
        dialog.setContentView(scroll)
        draw()
        stop = ThemeStore.onChange { draw() }
        dialog.setOnDismissListener { stop?.invoke() }
        scroll.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> placeOf(now)?.let { last = it } }
        dialog.show()
        if (focus != null) {
            last = focus
            at(focus)?.requestFocus()
            // Once more when the sheet has been laid out, in case opening it moved the keyboard.
            body.post { if (placeOf(body.findFocus()) != focus) at(focus)?.requestFocus() }
        }
    }

    /**
     * The control that has the keyboard, or had it last, by what it chooses:
     * `style:paper`, `colours:earth`, `mode:2`, `close`. Null when none has had it.
     */
    fun focused(): String? = placeOf(body.findFocus()) ?: last

    private fun placeOf(has: View?): String? {
        if (has == null) return null
        if (has.parent === modes) return "mode:${modes.indexOfChild(has)}"
        styleChips.entries.firstOrNull { it.value === has }?.let { return "style:${it.key}" }
        colourSwatches.entries.firstOrNull { it.value === has }?.let { return "colours:${it.key}" }
        return if (has === close) "close" else null
    }

    /** The control a name from [focused] stands for, as the sheet is drawn now. */
    private fun at(place: String?): View? {
        val name = place ?: return null
        return when {
            name == "close" -> close
            name.startsWith("mode:") -> name.substring(5).toIntOrNull()?.let { modes.getChildAt(it) }
            name.startsWith("style:") -> styleChips[name.substring(6)]
            name.startsWith("colours:") -> colourSwatches[name.substring(8)]
            else -> null
        }
    }

    fun dismiss() = dialog.dismiss()

    /** Everything the sheet shows, on the sheet's own face. */
    val content: View get() = (scroll.parent as? View) ?: scroll
    val isShowing: Boolean get() = dialog.isShowing

    private fun nameOf(text: String) = Regex("^name\\s+(.+)$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.trim() ?: "Unnamed"

    private fun draw() {
        val had = placeOf(body.findFocus())
        val choice = ThemeStore.choice(context)
        val theme = ThemeStore.theme(context, choice)
        val skin = Skin(context, theme)
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        fun spaced(top: Float) = LinearLayout.LayoutParams(match, wrap).apply { topMargin = skin.pxInt(top) }

        // The sheet itself is drawn with the theme: its face, with the top corners rounded.
        skin.sheet(scroll)
        body.removeAllViews()
        body.setPadding(skin.pxInt(16f), skin.pxInt(10f), skin.pxInt(16f), skin.pxInt(18f))

        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply { text = "Appearance"; skin.heading(this, em = 1.2f) }, LinearLayout.LayoutParams(0, wrap, 1f))
        header.addView(
            ImageView(context).apply {
                close = this
                contentDescription = "Close"
                setImageDrawable(LineIcon("close", theme.text))
                val inset = skin.pxInt(9f)
                setPadding(inset, inset, inset, inset)
                isFocusable = true
                skin.focusRing(this, skin.px(theme.controlRadius))
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(skin.pxInt(40f), skin.pxInt(40f)),
        )
        body.addView(header)

        fun label(text: String) = TextView(context).apply { this.text = text; skin.label(this) }

        body.addView(label("Light or dark"), spaced(8f))
        modes.onChoice = { mode -> ThemeStore.set(context, ThemeStore.choice(context).copy(mode = mode)) }
        modes.set(skin, listOf("auto" to "Match device", "light" to "Light", "dark" to "Dark"), choice.mode)
        (modes.parent as? ViewGroup)?.removeView(modes)
        body.addView(modes, spaced(10f))

        body.addView(label("Style"), spaced(18f))
        val chips = FlowLayout(context).apply { gap = skin.pxInt(6f) }
        styleChips.clear()
        for ((key, text) in ThemeStore.styles(context)) {
            val chip = TextView(context).apply {
                this.text = nameOf(text)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                isSelected = key == choice.style
                setOnClickListener { ThemeStore.set(context, ThemeStore.choice(context).copy(style = key)) }
            }
            skin.chip(chip, selected = key == choice.style)
            styleChips[key] = chip
            chips.addView(chip, ViewGroup.LayoutParams(wrap, wrap))
        }
        body.addView(chips, spaced(10f))

        body.addView(label("Colours"), spaced(18f))
        val swatches = FlowLayout(context).apply { gap = skin.pxInt(8f) }
        colourSwatches.clear()
        for ((key, text) in ThemeStore.colours(context)) {
            val colours = ThemeEngine.readColours(text, theme.mode).colours
            val swatch = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                isSelected = key == choice.colours
                contentDescription = nameOf(text)
                val pad = skin.pxInt(5f)
                setPadding(pad, pad, pad, pad)
                background = FaceDrawable(
                    stroke = if (key == choice.colours) theme.text else 0, strokeWidth = skin.px(1.5f),
                    radius = skin.px(theme.controlRadius),
                )
                skin.focusRing(this, skin.px(theme.controlRadius))
                setOnClickListener { ThemeStore.set(context, ThemeStore.choice(context).copy(colours = key)) }
            }
            swatch.addView(
                SwatchFace(
                    context,
                    page = Theme.argb(colours.getValue("background")),
                    bars = listOf("surface", "accent", "on").map { Theme.argb(colours.getValue(it)) },
                    rim = skin.rule, radius = maxOf(skin.px(theme.controlRadius) - skin.px(3f), skin.px(2f)),
                ),
                LinearLayout.LayoutParams(match, skin.pxInt(40f)),
            )
            swatch.addView(
                TextView(context).apply { this.text = nameOf(text); gravity = Gravity.CENTER; skin.state(this, colour = theme.text) },
                LinearLayout.LayoutParams(match, wrap).apply { topMargin = skin.pxInt(4f) },
            )
            colourSwatches[key] = swatch
            swatches.addView(swatch, ViewGroup.LayoutParams(skin.pxInt(84f), wrap))
        }
        body.addView(swatches, spaced(10f))

        body.addView(
            TextView(context).apply {
                text = "Any style works with any colours. The choice is kept on this phone."
                skin.state(this)
            },
            spaced(14f),
        )
        at(had)?.requestFocus()
    }
}

/** A colour file at a glance: its page, with its surface, accent and `on` colours as three bars. */
private class SwatchFace(
    context: Context,
    private val page: Int,
    private val bars: List<Int>,
    private val rim: Int,
    private val radius: Float,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val heights = listOf(1f, 0.7f, 0.45f)

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        paint.style = Paint.Style.FILL
        paint.color = page
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d
        paint.color = rim
        box.inset(d / 2, d / 2)
        canvas.drawRoundRect(box, radius, radius, paint)

        val pad = 6 * d
        val gap = 3 * d
        val barWidth = (width - 2 * pad - gap * (bars.size - 1)) / bars.size
        val room = height - 2 * pad
        paint.style = Paint.Style.FILL
        bars.forEachIndexed { i, colour ->
            val left = pad + i * (barWidth + gap)
            box.set(left, height - pad - room * heights[i], left + barWidth, height - pad)
            paint.color = colour
            canvas.drawRoundRect(box, 2 * d, 2 * d, paint)
        }
    }
}

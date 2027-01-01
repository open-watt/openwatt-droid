package com.openwatt.droid.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Checkable

/**
 * A switch drawn from the theme: a pill, a square or an outline, as the style
 * file chooses.
 *
 * It never moves on its own. A tap calls [onWanted] with the state asked for
 * and the switch shows it is waiting; whoever owns it sets [isChecked] from
 * what the node reports and clears [busy]. So the switch cannot be left showing
 * a state the node does not hold.
 */
class ThemedToggle @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs), Checkable {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var checked = false

    /** How the style draws a switch: `pill`, `square` or `outline`. */
    var shape: String = "pill"
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    /** The colours of where the switch sits. */
    var palette: Palette? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Drawn hollowed into the page, as a raised style draws a switch's track. */
    var sunkTrack: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** Waiting for the node to answer a tap. Further taps are ignored until this is cleared. */
    var busy: Boolean = false
        set(value) {
            field = value
            alpha = shownAlpha()
        }

    /** The colour of the ring drawn round the switch while it has the keyboard. */
    var ring: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    /** The ring's colour while it is drawn, or null when the switch does not have the focus: for tests. */
    fun focusRing(): Int? = ring.takeIf { isFocused && it ushr 24 != 0 }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    /** Called with the state a tap asks for. */
    var onWanted: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
    }

    /** Take the theme's shape and the colours of where the switch sits. */
    fun use(theme: Theme, palette: Palette = theme.base) {
        shape = theme.choice("toggle")
        sunkTrack = theme.choice("card") == "raised"
        this.palette = palette
        // On a tile of its own colour the ring is that tile's text colour, as on the web.
        ring = if (palette.accent == theme.accent) theme.ring else palette.ink
    }

    private fun shownAlpha() = if (!isEnabled) 0.4f else if (busy) 0.55f else 1f

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = shownAlpha()
    }

    override fun isChecked() = checked

    override fun setChecked(checked: Boolean) {
        if (this.checked == checked) return
        this.checked = checked
        invalidate()
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    /** A tap asks for the other state; it does not change this one. */
    override fun toggle() {
        if (busy || !isEnabled) return
        val listener = onWanted ?: return
        busy = true
        listener(!checked)
    }

    override fun performClick(): Boolean {
        super.performClick()
        toggle()
        return true
    }

    private val trackWidth get() = if (shape == "square") 42f else 44f
    private val trackHeight get() = if (shape == "square") 24f else 26f

    /** The track with room round it, so the whole is a finger-sized target. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = Math.round((trackWidth + 2 * TOUCH_MARGIN) * density)
        val height = Math.round((trackHeight + 2 * TOUCH_MARGIN) * density)
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    /** What is drawn, for tests: the track's fill and rim, and the knob's colour and left edge in dp from the track's. */
    data class Drawn(val track: Int, val rim: Int, val knob: Int, val knobLeft: Float, val knobWidth: Float, val knobHeight: Float)

    fun drawn(): Drawn? {
        val p = palette ?: return null
        return when (shape) {
            "square" -> Drawn(
                track = if (checked) p.accent else p.track, rim = 0,
                knob = if (checked) p.onAccent else p.ink,
                knobLeft = if (checked) 22f else 3f, knobWidth = 17f, knobHeight = 18f,
            )
            "outline" -> Drawn(
                track = if (checked) p.ink else 0, rim = p.ink,
                knob = if (checked) p.toggleKnobOn else p.ink,
                knobLeft = if (checked) 21.5f else 3.5f, knobWidth = 19f, knobHeight = 19f,
            )
            else -> Drawn(
                track = if (checked) p.accent else p.track, rim = 0,
                knob = if (checked) p.knobOn else p.knob,
                knobLeft = if (checked) 21f else 3f, knobWidth = 20f, knobHeight = 20f,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val d = drawn() ?: return
        val w = trackWidth * density
        val h = trackHeight * density
        val left = (width - w) / 2
        val top = (height - h) / 2
        val radius = if (shape == "square") 3 * density else h / 2
        box.set(left, top, left + w, top + h)

        paint.style = Paint.Style.FILL
        if (d.track ushr 24 != 0) {
            paint.color = d.track
            canvas.drawRoundRect(box, radius, radius, paint)
        }
        if (d.rim ushr 24 != 0 || (sunkTrack && d.track ushr 24 == 0)) {
            val stroke = 1.5f * density
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            // A hollowed track with no fill of its own is shown by a faint rim.
            paint.color = if (d.rim ushr 24 != 0) d.rim else Theme.alpha(palette!!.ink2, 0.45f)
            box.inset(stroke / 2, stroke / 2)
            canvas.drawRoundRect(box, radius, radius, paint)
            box.inset(-stroke / 2, -stroke / 2)
            paint.style = Paint.Style.FILL
        }

        val knobW = d.knobWidth * density
        val knobH = d.knobHeight * density
        val knobLeft = left + d.knobLeft * density
        val knobTop = top + (h - knobH) / 2
        box.set(knobLeft, knobTop, knobLeft + knobW, knobTop + knobH)
        val knobRadius = if (shape == "square") 2 * density else knobH / 2
        if (shape == "pill") {
            paint.color = 0x40000000
            box.offset(0f, density)
            canvas.drawRoundRect(box, knobRadius, knobRadius, paint)
            box.offset(0f, -density)
        }
        paint.color = d.knob
        canvas.drawRoundRect(box, knobRadius, knobRadius, paint)

        // The ring stands two dp off the track, in the room kept round it for a finger.
        focusRing()?.let { colour ->
            val stroke = 2 * density
            val off = 2 * density + stroke / 2
            box.set(left - off, top - off, left + w + off, top + h + off)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = colour
            canvas.drawRoundRect(box, radius + off, radius + off, paint)
            paint.style = Paint.Style.FILL
        }
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        info.isChecked = checked
    }

    override fun onInitializeAccessibilityEvent(event: AccessibilityEvent) {
        super.onInitializeAccessibilityEvent(event)
        event.isChecked = checked
    }

    companion object {
        /** Room round the track, in dp, that still takes a tap. */
        private const val TOUCH_MARGIN = 9f
    }
}

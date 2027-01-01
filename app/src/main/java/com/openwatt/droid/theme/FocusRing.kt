package com.openwatt.droid.theme

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The ring round whatever has the keyboard: the web's `:focus-visible` outline.
 * It lies over a view as its foreground and draws only while the view has the
 * focus. A touch does not give a view the focus, so a finger never shows it.
 *
 * The web draws its ring just outside the widget. A view cannot draw outside
 * itself, so this one runs along the inside of the edge, over the widget's own
 * face. The ring's colour is chosen to show against what is round the widget,
 * and may be lost on the face: a chosen chip is filled with the very colour of
 * the ring in some themes. So the ring has two bands. The outer one is the
 * ring colour; the [inner] one is a colour that stands out on the face.
 *
 * @param resting a line drawn in the outer band when the view does not have the focus, or 0 for none
 * @param inner the colour of the inner band, or 0 for none
 */
class FocusRing(
    val colour: Int,
    private val width: Float,
    private val radius: Float,
    val resting: Int = 0,
    val inner: Int = 0,
    private val innerWidth: Float = 0f,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val box = RectF()
    private var focused = false

    /** The colour drawn now, or 0 when nothing is: for tests. */
    fun shown(): Int = if (focused) colour else resting

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        val now = android.R.attr.state_focused in state
        if (now == focused) return false
        focused = now
        invalidateSelf()
        return true
    }

    private fun band(canvas: Canvas, colour: Int, inset: Float, width: Float) {
        if (colour ushr 24 == 0 || width <= 0f) return
        paint.color = colour
        paint.strokeWidth = width
        box.set(bounds)
        val middle = inset + width / 2
        box.inset(middle, middle)
        val corner = maxOf(radius - middle, 0f)
        canvas.drawRoundRect(box, corner, corner, paint)
    }

    override fun draw(canvas: Canvas) {
        band(canvas, shown(), 0f, width)
        if (focused) band(canvas, inner, width, innerWidth)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

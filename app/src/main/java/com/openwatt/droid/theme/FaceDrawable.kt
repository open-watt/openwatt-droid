package com.openwatt.droid.theme

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * The face of a themed widget: a rounded box with the few extras a style can
 * ask for. One drawable covers cards, tiles, chips, buttons and boxes, so a
 * style choice changes numbers here, not which class draws.
 *
 * All sizes are pixels.
 */
class FaceDrawable(
    val fill: Int = 0,
    val stroke: Int = 0,
    val strokeWidth: Float = 0f,
    val radius: Float = 0f,
    /** A bar along the top edge, inside the corners. */
    val topBar: Int = 0,
    val topBarHeight: Float = 0f,
    /** A line just inside the rim. */
    val ring: Int = 0,
    val ringWidth: Float = 0f,
    /** Only a line along one edge: the face of a ruled card or search box. */
    val edgeLine: Int = 0,
    val edgeLineWidth: Float = 0f,
    val edgeLineAtBottom: Boolean = false,
    /** A fill that runs from the first colour at the left to the last at the right. */
    val gradient: IntArray? = null,
    /** Two soft shadows, lit from the top left: [raiseHigh] above and left, [raiseLow] below and right. */
    val raiseHigh: Int = 0,
    val raiseLow: Int = 0,
    val raiseOffset: Float = 0f,
    val raiseBlur: Float = 0f,
    /** Drawn sunk: the shadows fall inside the rim instead. */
    val sunk: Boolean = false,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var shader: Shader? = null
    private var alpha = 255

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        shader = gradient?.takeIf { it.size > 1 }?.let {
            LinearGradient(bounds.left.toFloat(), 0f, bounds.right.toFloat(), 0f, it, null, Shader.TileMode.CLAMP)
        }
    }

    private fun paint(colour: Int, style: Paint.Style, width: Float = 0f): Paint = paint.apply {
        reset()
        isAntiAlias = true
        this.style = style
        strokeWidth = width
        color = colour
        this.alpha = Math.round((colour ushr 24) * (this@FaceDrawable.alpha / 255f))
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        box.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val r = minOf(radius, box.height() / 2, box.width() / 2)

        // Shadows outside the box need a canvas that blurs shapes, which Android has from 9.
        val canShadow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        if (!sunk && raiseBlur > 0 && canShadow && (fill ushr 24) == 255) {
            for ((colour, offset) in listOf(raiseLow to raiseOffset, raiseHigh to -raiseOffset)) {
                val p = paint(fill, Paint.Style.FILL)
                p.setShadowLayer(raiseBlur, offset, offset, colour)
                canvas.drawRoundRect(box, r, r, p)
            }
        }

        val faceShader = shader
        if (faceShader != null) {
            val p = paint(-0x1000000, Paint.Style.FILL)
            p.shader = faceShader
            canvas.drawRoundRect(box, r, r, p)
        } else if (fill ushr 24 != 0) {
            canvas.drawRoundRect(box, r, r, paint(fill, Paint.Style.FILL))
        }

        if (sunk) {
            // The shaded side is the top left of a hollow, the lit side its bottom right.
            val w = maxOf(raiseOffset, 1f)
            val save = canvas.save()
            val clip = android.graphics.Path().apply { addRoundRect(box, r, r, android.graphics.Path.Direction.CW) }
            canvas.clipPath(clip)
            box.offset(w / 2, w / 2)
            canvas.drawRoundRect(box, r, r, paint(raiseLow, Paint.Style.STROKE, w * 2))
            box.offset(-w, -w)
            canvas.drawRoundRect(box, r, r, paint(raiseHigh, Paint.Style.STROKE, w))
            box.offset(w / 2, w / 2)
            canvas.restoreToCount(save)
        } else if (raiseBlur > 0 && (!canShadow || (fill ushr 24) != 255)) {
            // Without blurred shadows, a rim keeps the shape visible on a page of the same colour.
            box.inset(0.5f, 0.5f)
            canvas.drawRoundRect(box, r, r, paint(raiseLow, Paint.Style.STROKE, 1f))
            box.inset(-0.5f, -0.5f)
        }

        if (topBarHeight > 0 && topBar ushr 24 != 0) {
            val save = canvas.save()
            canvas.clipRect(box.left, box.top, box.right, box.top + topBarHeight)
            canvas.drawRoundRect(box, r, r, paint(topBar, Paint.Style.FILL))
            canvas.restoreToCount(save)
        }
        if (strokeWidth > 0 && stroke ushr 24 != 0) {
            val half = strokeWidth / 2
            box.inset(half, half)
            canvas.drawRoundRect(box, maxOf(r - half, 0f), maxOf(r - half, 0f), paint(stroke, Paint.Style.STROKE, strokeWidth))
            box.inset(-half, -half)
        }
        if (ringWidth > 0 && ring ushr 24 != 0) {
            val half = ringWidth / 2
            box.inset(half, half)
            canvas.drawRoundRect(box, maxOf(r - half, 0f), maxOf(r - half, 0f), paint(ring, Paint.Style.STROKE, ringWidth))
            box.inset(-half, -half)
        }
        if (edgeLineWidth > 0 && edgeLine ushr 24 != 0) {
            val y = if (edgeLineAtBottom) box.bottom - edgeLineWidth / 2 else box.top + edgeLineWidth / 2
            canvas.drawLine(box.left, y, box.right, y, paint(edgeLine, Paint.Style.STROKE, edgeLineWidth))
        }
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, minOf(radius, bounds.height() / 2f, bounds.width() / 2f))
        outline.alpha = if ((fill ushr 24) == 255 || gradient != null) 1f else 0f
    }

    override fun setAlpha(alpha: Int) {
        this.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

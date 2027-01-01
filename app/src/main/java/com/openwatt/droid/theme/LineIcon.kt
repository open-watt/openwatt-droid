package com.openwatt.droid.theme

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser

/**
 * A line icon, the same drawing as the web client's: strokes on a 24 by 24
 * grid, 1.7 wide with round ends, in one colour.
 *
 * [filled] fills the shape instead, as the web does for its logo.
 */
class LineIcon(name: String, colour: Int, private val filled: Boolean = false) : Drawable() {
    private val source: Path = PathParser.createPathFromPathData(PATHS[name] ?: PATHS.getValue("box"))
    private val scaled = Path()
    private val matrix = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colour
        style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    var colour: Int = colour
        set(value) {
            field = value
            paint.color = value
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val side = minOf(bounds.width(), bounds.height()).toFloat()
        val scale = side / GRID
        matrix.reset()
        matrix.setScale(scale, scale)
        matrix.postTranslate(bounds.left + (bounds.width() - side) / 2, bounds.top + (bounds.height() - side) / 2)
        source.transform(matrix, scaled)
        paint.strokeWidth = STROKE * scale
    }

    override fun draw(canvas: Canvas) = canvas.drawPath(scaled, paint)

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private const val GRID = 24f
        private const val STROKE = 1.7f

        /** Every icon by the web's name for it, as path data. A circle is written as two arcs. */
        val PATHS: Map<String, String> = mapOf(
            // Android only: the button that opens what the web client has no room to need.
            "more" to "M12 5v.01M12 12v.01M12 19v.01",
        "home" to "M4 11l8-7 8 7M6 10v9h12v-9M10 19v-5h4v5",
        "devices" to "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
        "energy" to "M13.5 2.5L5 13.5h6l-1 8 8.5-11h-6z",
        "config" to "M4 7h10M18 7h2M4 12h3M11 12h9M4 17h12M20 17h0M14 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0zM7 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0zM16 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z",
        "bulb" to "M9 18h6M10 21h4M12 3a6 6 0 0 0-3.8 10.6c.5.5.8 1.2.8 2h6c0-.8.3-1.5.8-2A6 6 0 0 0 12 3z",
        "plug" to "M9 3v5M15 3v5M6 8h12v3a6 6 0 0 1-12 0zM12 17v4",
        "power" to "M12 3v8M6.4 6.4a8 8 0 1 0 11.2 0",
        "thermo" to "M10 5a2 2 0 0 1 4 0v8.6a4 4 0 1 1-4 0zM12 9v7",
        "car" to "M4 16v-4l2-5.2A2 2 0 0 1 7.9 5.5h8.2A2 2 0 0 1 18 6.8l2 5.2v4M4 16h16M5 16v2.5M19 16v2.5M4.4 12h15.2",
        "charger" to "M6 21V5a2 2 0 0 1 2-2h5a2 2 0 0 1 2 2v16M4 21h13M15 9h2.5a1.5 1.5 0 0 1 1.5 1.5V16a1.5 1.5 0 0 0 3 0V8l-2.5-2.5M11.5 8l-2.5 4h3l-2.5 4",
        "drop" to "M12 3s6 6.3 6 11a6 6 0 0 1-12 0c0-4.7 6-11 6-11z",
        "battery" to "M3 8h16v8H3zM21.5 10.5v3M6 11v2M9 11v2M12 11v2",
        "sun" to "M8.4 12a3.6 3.6 0 1 0 7.2 0a3.6 3.6 0 1 0 -7.2 0zM12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6L7 7M17 17l1.4 1.4M18.4 5.6L17 7M7 17l-1.4 1.4",
        "door" to "M6 21V4h12v17M3 21h18M14.5 12.5v.01",
        "meter" to "M4 17a8 8 0 1 1 16 0M12 17l4-6M3 20h18",
        "fan" to "M10.4 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0zM12 10.4C12 6 10 3.5 8 4.5s-.5 5 2.6 6.6M13.4 12.8c3.800 2.200 7 1.700 7.100-.5s-3.800-3-7-1.200M10.600 12.800c-3.800 2.200-5 5.200-3.200 6.400s4.400-2 4.600-5.600",
        "flame" to "M12 3c1 4 5 5.500 5 10.500a5 5 0 0 1-10 0c0-2.300 1.200-3.500 2-5 .500 1.800 1.500 2.500 1.500 2.500C11 8.500 11 6 12 3z",
        "box" to "M4 8l8-4 8 4v8l-8 4-8-4zM4 8l8 4 8-4M12 12v8",
        "search" to "M5 11a6 6 0 1 0 12 0a6 6 0 1 0 -12 0zM20 20l-4.500-4.500",
        "chevron" to "M9 6l6 6-6 6",
        "info" to "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 11v6M12 7.500v.01",
        "cog" to "M9.2 12a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0zM10.1 5L10.5 2.5L13.5 2.5L13.9 5A7.2 7.2 0 0 1 15.6 5.8L17.6 4.2L19.8 6.4L18.2 8.4A7.2 7.2 0 0 1 19 10.1L21.5 10.5L21.5 13.5L19 13.9A7.2 7.2 0 0 1 18.2 15.6L19.8 17.6L17.6 19.8L15.6 18.2A7.2 7.2 0 0 1 13.9 19L13.5 21.5L10.5 21.5L10.1 19A7.2 7.2 0 0 1 8.4 18.2L6.4 19.8L4.2 17.6L5.8 15.6A7.2 7.2 0 0 1 5 13.9L2.5 13.5L2.5 10.5L5 10.1A7.2 7.2 0 0 1 5.8 8.4L4.2 6.4L6.4 4.2L8.4 5.8A7.2 7.2 0 0 1 10.1 5z",
        "back" to "M15 6l-6 6 6 6",
        "palette" to "M12 3a9 9 0 1 0 0 18c1.500 0 2-1 1.500-2.200-.600-1.500.300-2.800 2-2.800H17a4 4 0 0 0 4-4c0-5-4-9-9-9zM7.500 12.500v.01M9.500 8v.01M14.500 7.500v.01",
        "close" to "M6 6l12 12M18 6L6 18",
        "link" to "M14 5h5v5M19 5l-8 8M11 6H6v12h12v-5",
        "offline" to "M4 4l16 16M8.500 15.500a5 5 0 0 1 5.500-1M5.500 12.500a9 9 0 0 1 3-2M12 19v.01M12.500 9a9 9 0 0 1 6 3.500M3 9.500a13 13 0 0 1 3-2M10.500 5.100A13 13 0 0 1 21 9.500",
        "alert" to "M12 4l9 16H3zM12 10v5M12 17.500v.01",
        "server" to "M4 5h16v6H4zM4 13h16v6H4zM7.500 8v.01M7.500 16v.01",
        )
    }
}

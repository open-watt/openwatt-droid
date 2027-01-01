package com.openwatt.droid.ui.devices

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/**
 * Equal columns, as many as fit at [minColumn] wide, with every child in a row
 * as tall as the tallest: the web's `grid-template-columns: repeat(auto-fill, minmax(…, 1fr))`.
 */
class TileGrid @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {
    /** The narrowest a column may be, in pixels. */
    var minColumn: Int = 1
        set(value) {
            field = maxOf(value, 1)
            requestLayout()
        }

    /** The space between columns and between rows, in pixels. */
    var gap: Int = 0
        set(value) {
            field = value
            requestLayout()
        }
    var rowGap: Int = -1
        set(value) {
            field = value
            requestLayout()
        }

    /** With fewer children than columns, stretch them to fill the row: the web's `auto-fit`. */
    var fit: Boolean = false

    private var columns = 1
    private var columnWidth = 0
    private val rowHeights = ArrayList<Int>()

    private fun shown(): List<View> = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != View.GONE }

    /** How many columns the last layout used: for tests. */
    fun columnCount(): Int = columns

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val inner = maxOf(width - paddingLeft - paddingRight, 0)
        val children = shown()
        columns = maxOf((inner + gap) / (minColumn + gap), 1)
        if (fit && children.isNotEmpty()) columns = minOf(columns, children.size)
        columnWidth = maxOf((inner - gap * (columns - 1)) / columns, 0)

        val across = MeasureSpec.makeMeasureSpec(columnWidth, MeasureSpec.EXACTLY)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        rowHeights.clear()
        for (row in children.chunked(columns)) {
            var tallest = 0
            for (child in row) {
                child.measure(across, free)
                tallest = maxOf(tallest, child.measuredHeight)
            }
            val exact = MeasureSpec.makeMeasureSpec(tallest, MeasureSpec.EXACTLY)
            for (child in row) if (child.measuredHeight != tallest) child.measure(across, exact)
            rowHeights += tallest
        }
        val between = if (rowGap >= 0) rowGap else gap
        val height = paddingTop + paddingBottom + rowHeights.sum() + between * maxOf(rowHeights.size - 1, 0)
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val between = if (rowGap >= 0) rowGap else gap
        var y = paddingTop
        shown().chunked(columns).forEachIndexed { index, row ->
            var x = paddingLeft
            val height = rowHeights.getOrElse(index) { 0 }
            for (child in row) {
                child.layout(x, y, x + columnWidth, y + height)
                x += columnWidth + gap
            }
            y += height + between
        }
    }
}

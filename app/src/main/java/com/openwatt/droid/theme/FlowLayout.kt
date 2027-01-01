package com.openwatt.droid.theme

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** Lays its children out in a row and starts a new row when one is full, like wrapped text. */
class FlowLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {
    /** The space between children, across and down, in pixels. */
    var gap: Int = 0
        set(value) {
            field = value
            requestLayout()
        }

    private fun place(width: Int, lay: Boolean): Int {
        var x = paddingLeft
        var y = paddingTop
        var rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            if (x > paddingLeft && x + child.measuredWidth > width - paddingRight) {
                x = paddingLeft
                y += rowHeight + gap
                rowHeight = 0
            }
            if (lay) child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        return y + rowHeight + paddingBottom
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val room = MeasureSpec.makeMeasureSpec(maxOf(width - paddingLeft - paddingRight, 0), MeasureSpec.AT_MOST)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) measureChild(getChildAt(i), room, free)
        setMeasuredDimension(width, resolveSize(place(width, lay = false), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        place(r - l, lay = true)
    }
}

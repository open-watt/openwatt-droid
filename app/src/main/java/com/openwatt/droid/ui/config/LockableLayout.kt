package com.openwatt.droid.ui.config

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/** A layout whose contents can't be edited while it is [locked]. */
class LockableLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {

    var locked = false
        set(value) {
            field = value
            // Without focus, nothing inside takes text from the keyboard.
            descendantFocusability = if (value) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
            importantForAccessibility = if (value) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            if (value) findFocus()?.clearFocus()
        }

    override fun onInterceptTouchEvent(ev: MotionEvent) = locked || super.onInterceptTouchEvent(ev)

    override fun onTouchEvent(event: MotionEvent) = locked || super.onTouchEvent(event)
}

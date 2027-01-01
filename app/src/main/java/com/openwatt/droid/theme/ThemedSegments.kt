package com.openwatt.droid.theme

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A choice of one among a few, shown side by side and drawn from the theme.
 *
 * Like the switch, it does not move on its own: a tap calls [onChoice] and the
 * owner draws the new choice with [set].
 */
class ThemedSegments @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    private var options: List<Pair<String, String>> = emptyList()
    private var skin: Skin? = null

    /** The key of the choice drawn as chosen. */
    var value: String? = null
        private set

    /** Called with the key a tap asks for. */
    var onChoice: ((String) -> Unit)? = null

    init {
        orientation = HORIZONTAL
    }

    /** Draw [options], each a key and the words shown for it, with [value] chosen. */
    fun set(skin: Skin, options: List<Pair<String, String>>, value: String?) {
        this.skin = skin
        this.options = options
        this.value = value
        removeAllViews()
        skin.segments(this)
        val gap = if (skin.theme.choice("segments") == "boxed") 0 else skin.pxInt(2f)
        options.forEachIndexed { index, (key, words) ->
            val segment = TextView(context).apply {
                text = words
                gravity = Gravity.CENTER
                maxLines = 1
                isClickable = true
                isFocusable = true
                isSelected = key == value
                setOnClickListener { onChoice?.invoke(key) }
            }
            skin.segment(segment, key == value)
            addView(segment, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { if (index > 0) marginStart = gap })
        }
    }

    /** The words of each choice, in order, and which is chosen: for tests. */
    fun shown(): List<Pair<String, Boolean>> =
        (0 until childCount).map { getChildAt(it) as TextView }.map { it.text.toString() to it.isSelected }
}

package com.openwatt.droid.ui.frame

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentContainerView
import com.openwatt.droid.R
import com.openwatt.droid.theme.FaceDrawable
import com.openwatt.droid.theme.LineIcon
import com.openwatt.droid.theme.Skin

/**
 * The frame: navigation, the bar along the top, and the space a page draws in.
 * It follows the web client's frame.
 *
 * Navigation is one list of destinations. Where it sits is decided by the
 * space available, not by the kind of device: along the bottom when the window
 * is tall and narrow, a strip down the left once there is width for it or when
 * a phone is turned on its side, and a labelled rail when the window is wide.
 */
class AppFrame @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    /** One place the navigation leads to. */
    class Destination(val id: String, val label: String, val icon: String)

    enum class Placement { BOTTOM, STRIP, RAIL }

    private var skin: Skin? = null
    private var destinations: List<Destination> = emptyList()
    private val links = LinkedHashMap<String, TextView>()

    private val nav = LinearLayout(context)
    private val logo = TextView(context)
    private val navLinks = LinearLayout(context)
    private val navContent = LinearLayout(context)
    private val navLine = View(context)
    private val stage = LinearLayout(context).apply { orientation = VERTICAL }
    private val bar = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val back = ImageView(context)
    private val title = TextView(context)
    private val nodeChip = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val nodeDot = View(context)
    private val nodeName = TextView(context)
    private val appearance = ImageView(context)
    private val more = ImageView(context)

    /** Where pages are drawn. Fragments are placed in it by its id, `nav_host_fragment`. */
    val outlet = FragmentContainerView(context).apply { id = R.id.nav_host_fragment }

    /** The destination shown as the place you are in. */
    var current: String? = null
        private set

    /** Where the navigation sits now. */
    var placement: Placement = Placement.BOTTOM
        private set

    private var nodeState = "none"

    var onDestination: ((String) -> Unit)? = null
    var onNode: (() -> Unit)? = null
    var onAppearance: (() -> Unit)? = null
    var onMore: ((View) -> Unit)? = null
    var onBack: (() -> Unit)? = null

    init {
        title.maxLines = 1
        nodeName.maxLines = 1
        nodeName.ellipsize = android.text.TextUtils.TruncateAt.END
        nodeChip.addView(nodeDot)
        nodeChip.addView(nodeName)
        nodeChip.isClickable = true
        nodeChip.isFocusable = true
        nodeChip.setOnClickListener { onNode?.invoke() }

        back.contentDescription = "Back"
        back.visibility = View.GONE
        back.setOnClickListener { onBack?.invoke() }
        appearance.contentDescription = "Appearance"
        appearance.setOnClickListener { onAppearance?.invoke() }
        more.contentDescription = "More"
        more.setOnClickListener { onMore?.invoke(more) }
        for (button in listOf(back, appearance, more)) {
            button.isClickable = true
            button.isFocusable = true
            button.scaleType = ImageView.ScaleType.CENTER
        }

        bar.addView(back)
        bar.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(nodeChip)
        bar.addView(appearance)
        bar.addView(more)
        stage.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        stage.addView(outlet, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        logo.contentDescription = "OpenWatt home"
        logo.setOnClickListener { destinations.firstOrNull()?.let { onDestination?.invoke(it.id) } }
        place(placementFor(resources.configuration.screenWidthDp, resources.configuration.screenHeightDp))
    }

    /** The places the navigation leads to, in order. */
    fun setDestinations(destinations: List<Destination>) {
        this.destinations = destinations
        links.clear()
        for (destination in destinations) {
            links[destination.id] = TextView(context).apply {
                text = destination.label
                maxLines = 1
                isClickable = true
                isFocusable = true
                setOnClickListener { onDestination?.invoke(destination.id) }
            }
        }
        place(placement)
    }

    /** Mark [id] as the place you are in and name it in the bar. */
    fun setCurrent(id: String) {
        current = id
        title.text = destinations.firstOrNull { it.id == id }?.label.orEmpty()
        dressNav()
    }

    /** Show which node this is and whether it is reachable: `online`, `offline` or `none`. */
    fun setNode(name: String?, state: String) {
        nodeName.text = name?.takeIf { it.isNotEmpty() } ?: "No node"
        nodeState = state
        nodeChip.contentDescription = nodeName.text.toString() + when (state) {
            "online" -> ", connected"
            "offline" -> ", not reachable"
            else -> ", choose a node"
        }
        dressBar()
    }

    /** Offer the way back from something a page has opened, before the title. Null takes the offer away. */
    fun setBack(label: String?) {
        back.visibility = if (label == null) View.GONE else View.VISIBLE
        back.contentDescription = label?.let { "Back to $it" } ?: "Back"
    }

    /** The names of the destinations in the order drawn, and the title in the bar: for tests. */
    fun navLabels(): List<String> = (0 until navLinks.childCount).map { (navLinks.getChildAt(it) as TextView).text.toString() }
    fun titleShown(): String = title.text.toString()
    fun nodeShown(): String = nodeName.text.toString()
    fun link(id: String): TextView? = links[id]
    val appearanceButton: View get() = appearance
    val moreButton: View get() = more
    val nodeButton: View get() = nodeChip
    val backButton: View get() = back

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        place(placementFor(newConfig.screenWidthDp, newConfig.screenHeightDp))
    }

    /** Put the navigation where [placement] says and lay its links out to suit. */
    fun place(placement: Placement) {
        this.placement = placement
        val side = placement != Placement.BOTTOM
        val density = resources.displayMetrics.density
        fun px(dp: Float) = Math.round(dp * density)

        removeAllViews()
        nav.removeAllViews()
        navLinks.removeAllViews()
        orientation = if (side) HORIZONTAL else VERTICAL
        nav.orientation = if (side) VERTICAL else HORIZONTAL
        navLinks.orientation = if (side) VERTICAL else HORIZONTAL

        for (link in links.values) {
            link.gravity = if (placement == Placement.RAIL) Gravity.CENTER_VERTICAL else Gravity.CENTER
            val params = when (placement) {
                Placement.BOTTOM -> LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                else -> LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            params.setMargins(px(1f), px(1f), px(1f), px(1f))
            navLinks.addView(link, params)
        }

        val content = navContent
        content.removeAllViews()
        content.orientation = nav.orientation
        if (side) {
            logo.gravity = if (placement == Placement.RAIL) Gravity.CENTER_VERTICAL else Gravity.CENTER
            logo.text = if (placement == Placement.RAIL) "OpenWatt" else ""
            content.addView(logo, LayoutParams(LayoutParams.MATCH_PARENT, px(44f)))
            content.addView(navLinks, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val pad = if (placement == Placement.RAIL) px(8f) else 0
            content.setPadding(pad, px(8f), pad, px(8f))
            nav.orientation = HORIZONTAL
            nav.addView(content, LayoutParams(px(if (placement == Placement.RAIL) 196f else 68f) - px(1f), LayoutParams.MATCH_PARENT))
            nav.addView(navLine, LayoutParams(px(1f), LayoutParams.MATCH_PARENT))
            addView(nav, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            addView(stage, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        } else {
            content.addView(navLinks, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            content.setPadding(px(6f), px(6f), px(6f), px(6f))
            nav.orientation = VERTICAL
            nav.addView(navLine, LayoutParams(LayoutParams.MATCH_PARENT, px(1f)))
            nav.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(stage, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            addView(nav, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        dressNav()
    }

    /** Draw the frame with a theme. */
    fun dress(skin: Skin) {
        this.skin = skin
        skin.page(this)
        dressBar()
        dressNav()
    }

    private fun dressBar() {
        val skin = skin ?: return
        val theme = skin.theme
        bar.minimumHeight = skin.pxInt(52f)
        bar.setPadding(skin.pxInt(theme.margin), skin.pxInt(6f), skin.pxInt(theme.margin) - skin.pxInt(8f), skin.pxInt(6f))
        skin.heading(title)
        skin.body(nodeName)
        nodeName.maxWidth = (resources.displayMetrics.widthPixels * 0.40f).toInt()

        val dot = skin.pxInt(7f)
        nodeDot.layoutParams = LayoutParams(dot, dot).apply { marginEnd = skin.pxInt(6f) }
        nodeDot.background = FaceDrawable(
            fill = when (nodeState) {
                "online" -> theme.reachOn
                "offline" -> theme.reachOff
                else -> theme.base.ink3
            },
            radius = dot.toFloat(),
        )
        nodeChip.setPadding(skin.pxInt(11f), 0, skin.pxInt(11f), 0)
        nodeChip.minimumHeight = skin.pxInt(36f)
        skin.focusRing(nodeChip, skin.px(theme.controlRadius))

        val side = skin.pxInt(40f)
        val inset = skin.pxInt(9f)
        for ((button, icon) in listOf(back to "back", appearance to "palette", more to "more")) {
            button.layoutParams = LayoutParams(side, side)
            button.setPadding(inset, inset, inset, inset)
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            button.setImageDrawable(LineIcon(icon, theme.text))
            skin.focusRing(button, skin.px(theme.controlRadius))
        }
    }

    private fun dressNav() {
        val skin = skin ?: return
        val theme = skin.theme
        val side = placement != Placement.BOTTOM
        skin.navBar(nav)
        navLine.setBackgroundColor(skin.rule)

        val iconSize = skin.pxInt(22f)
        for ((id, link) in links) {
            val isCurrent = id == current
            skin.navItem(link, current = isCurrent, alongLeft = side)
            link.isSelected = isCurrent
            val destination = destinations.first { it.id == id }
            val icon = LineIcon(destination.icon, link.currentTextColor).apply { setBounds(0, 0, iconSize, iconSize) }
            if (placement == Placement.RAIL) {
                link.setCompoundDrawables(icon, null, null, null)
                link.compoundDrawablePadding = skin.pxInt(12f)
                link.setPadding(skin.pxInt(10f), skin.pxInt(9f), skin.pxInt(10f), skin.pxInt(9f))
            } else {
                link.setCompoundDrawables(null, icon, null, null)
                link.compoundDrawablePadding = skin.pxInt(2f)
                link.setPadding(skin.pxInt(4f), skin.pxInt(6f), skin.pxInt(4f), skin.pxInt(6f))
            }
        }

        if (placement == Placement.RAIL) {
            skin.heading(logo, em = 1.15f)
            val mark = LineIcon("energy", theme.accentText, filled = true).apply { setBounds(0, 0, iconSize, iconSize) }
            logo.setCompoundDrawables(mark, null, null, null)
            logo.compoundDrawablePadding = skin.pxInt(8f)
            logo.setPadding(skin.pxInt(10f), 0, skin.pxInt(10f), 0)
        } else {
            val mark = LineIcon("energy", theme.accentText, filled = true).apply { setBounds(0, 0, iconSize, iconSize) }
            logo.setCompoundDrawables(null, mark, null, null)
            logo.setPadding(0, skin.pxInt(11f), 0, 0)
        }
    }

    companion object {
        /**
         * Where the navigation sits in a window of this size, in dp: the web
         * client's rule. A strip from 720 wide, or when the window is wider than
         * tall and no more than 520 tall; a labelled rail from 1100 wide.
         */
        fun placementFor(widthDp: Int, heightDp: Int): Placement = when {
            widthDp >= 1100 -> Placement.RAIL
            widthDp >= 720 || (widthDp > heightDp && heightDp <= 520) -> Placement.STRIP
            else -> Placement.BOTTOM
        }
    }
}

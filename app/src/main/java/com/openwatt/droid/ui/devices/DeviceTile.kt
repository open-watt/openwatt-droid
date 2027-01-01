package com.openwatt.droid.ui.devices

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.openwatt.droid.model.Device
import com.openwatt.droid.theme.LineIcon
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.Theme
import com.openwatt.droid.theme.ThemedToggle

/**
 * A device as a tile: what it is, one line of state, and its switch when it
 * has exactly one. With more than one switch the line counts those that are
 * on, and the switches are on the device's own page.
 */
class DeviceTile(context: Context) : LinearLayout(context) {
    private val icon = ImageView(context)
    val toggle = ThemedToggle(context)
    private val flag = ImageView(context).apply { contentDescription = "Not reachable" }
    private val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.TOP }
    val name = TextView(context).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    val state = TextView(context).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }

    /** Called with the switch's path and the state a tap asks for. */
    var onSwitch: ((String, Boolean) -> Unit)? = null

    private var drawn: String? = null

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        head.addView(icon)
        head.addView(View(context), LayoutParams(0, 0, 1f))
        // The switch keeps room round it for a finger; that room is let into the tile's own edge.
        val room = -Math.round(8 * resources.displayMetrics.density)
        head.addView(
            toggle,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = room; rightMargin = room },
        )
        head.addView(flag)
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(state, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /**
     * Draw or redraw the tile from its device. The views are kept, so a press
     * in progress survives a reading arriving.
     * @param current this device is the one open beside the list
     * @param pending its switch is waiting for the node's answer
     * @param usable the node can be reached and has reported the switch since it was, so a change can be asked of it
     */
    fun fill(skin: Skin, device: Device, current: Boolean, pending: Boolean, usable: Boolean = true) {
        val switches = DeviceFacts.switchesOf(device)
        val single = switches.singleOrNull()
        val offline = device.getOnlineStatus() == "offline"

        // The switch follows what the node reports, whatever else is unchanged.
        toggle.visibility = if (single != null) View.VISIBLE else View.GONE
        if (single != null) {
            toggle.isChecked = single.on
            toggle.isEnabled = usable && !offline
            toggle.busy = pending
            toggle.contentDescription = "${device.name}, ${single.name}"
            toggle.onWanted = { wanted -> onSwitch?.invoke("${single.path}.switch", wanted) }
        }

        val key = "${device.version}|$current|${System.identityHashCode(skin)}"
        if (key == drawn) return
        drawn = key

        val theme = skin.theme
        val kind = when (DeviceFacts.kindOf(device)) {
            "climate" -> Theme.TileKind.HEAT
            "vehicles" -> Theme.TileKind.CAR
            else -> Theme.TileKind.PLAIN
        }
        val look = theme.tile(on = switches.any { it.on }, kind = kind)
        val palette = look.palette
        skin.tile(this, look)
        minimumHeight = skin.pxInt(112f)
        // The device open beside the list keeps a faint ring.
        if (current) skin.focusRing(this, skin.px(theme.radius), palette, resting = palette.ink3)

        val box = skin.pxInt(theme.textSize * 2.3f)
        val inset = skin.pxInt(theme.textSize * 0.55f)
        icon.layoutParams = LayoutParams(box, box)
        icon.setPadding(inset, inset, inset, inset)
        icon.setImageDrawable(LineIcon(DeviceFacts.iconOf(device), palette.iconInk))
        skin.iconBox(icon, palette)

        flag.visibility = if (offline && single == null) View.VISIBLE else View.GONE
        flag.layoutParams = LayoutParams(skin.pxInt(22f), skin.pxInt(22f))
        flag.setImageDrawable(LineIcon("offline", theme.warnText))
        toggle.use(theme, palette)

        (head.layoutParams as LayoutParams).bottomMargin = skin.pxInt(9f)
        name.text = device.name
        skin.name(name, palette)
        state.text = DeviceFacts.stateLine(device)
        skin.state(state, palette, look.stateInk)
        (state.layoutParams as LayoutParams).topMargin = skin.pxInt(2f)
        name.alpha = if (offline) 0.6f else 1f
        state.alpha = if (offline) 0.6f else 1f
    }
}

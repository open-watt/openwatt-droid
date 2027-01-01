package com.openwatt.droid.ui.devices

import android.content.Context
import android.graphics.Paint
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.openwatt.droid.model.ComponentStructure
import com.openwatt.droid.model.Device
import com.openwatt.droid.theme.FaceDrawable
import com.openwatt.droid.theme.LineIcon
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemedToggle

/**
 * Devices: find a device, see its state, use its controls, come back.
 *
 * The list shows each device as a tile. Opening a device shows its controls
 * first, then what it is doing now, then every reading it has. What the device
 * is and how it is doing sit behind an (i) button, and its settings behind a
 * cog. In a wide window the list and the open device sit side by side.
 *
 * A value that can be changed is changed where it stands: a box takes its
 * place, with Save and Cancel. A change the node did not take is said in that
 * box while the box is on show, and otherwise in a notice at the top of what
 * is being looked at. Each such change stays told until it is put away.
 *
 * This follows the web client's `pages/devices.js`. The view only draws: the
 * devices are handed to [show], and what a person asks for goes out through
 * the callbacks.
 */
class DevicesView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    /** Change a value: the device, the element's path within it, and the value wanted. */
    var onWrite: ((Device, String, Any) -> Unit)? = null

    /** True while a write to that element waits for the node's answer. */
    var isPending: (Device, String) -> Boolean = { _, _ -> false }

    /** A write that failed: the device, the element's path within it, and what to say. */
    data class Failure(val deviceId: String, val path: String, val title: String, val text: String)

    /** A failure on show was put away. */
    var onDismissFailure: ((Failure) -> Unit)? = null

    /** Show how an element has changed over time: device, path, label, unit. */
    var onHistory: ((Device, String, String, String?) -> Unit)? = null
    var onRetry: (() -> Unit)? = null

    /** A device was opened, or the open one was left (null). */
    var onOpen: ((String?) -> Unit)? = null

    /** Whether a way back to the list should be offered: only when the device covers the list. */
    var onBackOffer: ((Boolean) -> Unit)? = null

    /**
     * True when the node has reported that element since the connection to it
     * was last made. After a break the page still shows the last state it
     * knew, and a switch asks for the opposite of what it shows, so it is not
     * to be pressed until the node has said what the state is now.
     */
    var isFresh: (Device, String) -> Boolean = { _, _ -> true }

    private val density = resources.displayMetrics.density
    private val later = android.os.Handler(android.os.Looper.getMainLooper())
    private var skin: Skin? = null
    private var devices: List<Device> = emptyList()
    private var loading = false
    private var error: String? = null
    private var reachable = true
    private var failures: List<Failure> = emptyList()

    /** The value being changed: what is typed so far, whether it was sent, and what was wrong with it. */
    private class Editing(val deviceId: String, val path: String, var text: String, val inSheet: Boolean) {
        var sent = false
        var error: String? = null
        var summon = true
    }

    private var editing: Editing? = null

    var openId: String? = null
        private set
    var filter: String = "all"
        private set
    var query: String = ""
        private set

    /** True when the list and the open device are side by side. */
    var wide: Boolean = false
        private set

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }

    private val listBody = column()
    private val listFailure = column()
    private var listFailureDrawn: List<Failure> = emptyList()
    private var detailFailureDrawn: List<Failure> = emptyList()
    private val listScroll = ScrollView(context).apply { addView(listBody, ViewGroup.LayoutParams(match, wrap)) }
    private val detailBody = column()
    private val detailScroll = ScrollView(context).apply { addView(detailBody, ViewGroup.LayoutParams(match, wrap)) }
    private val divider = View(context)

    private val offlineChip = TextView(context).apply { text = "Node not reachable. Showing the last readings." }
    private val searchIcon = ImageView(context)
    private val searchField = EditText(context).apply {
        hint = "Find a device"
        background = null
        maxLines = 1
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setPadding(0, 0, 0, 0)
    }
    private val searchBox = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val chipsRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    private val chipsScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(chipsRow)
    }
    private val groups = column()

    private val tiles = LinkedHashMap<String, DeviceTile>()
    private var listDrawn: String? = null
    private var detailDrawn: String? = null
    private val detailUpdaters = ArrayList<() -> Unit>()
    private val openGroups = HashSet<String>()

    private class Sheet(val kind: String, val dialog: BottomSheetDialog, val body: LinearLayout, val scroll: ScrollView) {
        var drawn: String? = null
        var failed: List<Failure> = emptyList()
        val updaters = ArrayList<() -> Unit>()
    }

    private var sheet: Sheet? = null

    init {
        orientation = HORIZONTAL
        addView(listScroll, LayoutParams(0, match, 2f))
        addView(divider, LayoutParams(Math.max(Math.round(density), 1), match))
        addView(detailScroll, LayoutParams(0, match, 3f))

        searchBox.addView(searchIcon)
        searchBox.addView(searchField, LayoutParams(0, wrap, 1f))
        listBody.addView(listFailure, LayoutParams(match, wrap))
        listBody.addView(offlineChip, LayoutParams(wrap, wrap))
        listBody.addView(searchBox, LayoutParams(match, wrap))
        listBody.addView(chipsScroll, LayoutParams(match, wrap))
        listBody.addView(groups, LayoutParams(match, wrap))

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val typed = s?.toString().orEmpty()
                if (typed == query) return
                query = typed
                drawList()
            }
        })
        arrange()
    }

    // ----- what the page is told -----

    /** Draw with a theme. Everything is drawn again. */
    fun dress(skin: Skin) {
        this.skin = skin
        val theme = skin.theme
        val px = skin.pxInt(theme.margin)
        val gap = skin.pxInt(theme.gap)
        listBody.setPadding(px, skin.pxInt(4f), px, px)
        detailBody.setPadding(px, skin.pxInt(4f), px, px)
        divider.setBackgroundColor(skin.rule)

        skin.chip(offlineChip, warn = true)
        offlineChip.setPadding(skin.pxInt(11f), skin.pxInt(6f), skin.pxInt(11f), skin.pxInt(6f))
        (offlineChip.layoutParams as LayoutParams).bottomMargin = gap

        skin.search(searchBox)
        searchBox.setPadding(skin.pxInt(12f), 0, skin.pxInt(12f), 0)
        (searchBox.layoutParams as LayoutParams).bottomMargin = gap
        val iconSize = skin.pxInt(theme.textSize * 1.25f)
        searchIcon.layoutParams = LayoutParams(iconSize, iconSize).apply { rightMargin = skin.pxInt(8f) }
        searchIcon.setImageDrawable(LineIcon("search", theme.muted))
        skin.body(searchField)
        searchField.setHintTextColor(theme.muted)

        // The row of kinds runs to the edges of the page and scrolls under them.
        chipsScroll.setPadding(px, 0, px, 0)
        (chipsScroll.layoutParams as LayoutParams).apply {
            leftMargin = -px
            rightMargin = -px
            bottomMargin = gap
        }

        listDrawn = null
        detailDrawn = null
        sheet?.drawn = null
        listFailure.removeAllViews()
        listFailureDrawn = emptyList()
        draw()
    }

    /** The devices as they are now, how reading them is going, and the writes that failed and have not been put away. */
    fun show(devices: List<Device>, loading: Boolean, error: String?, reachable: Boolean, failures: List<Failure> = emptyList()) {
        this.devices = devices.sortedBy { it.name.lowercase() }
        this.loading = loading
        this.error = error
        this.reachable = reachable
        this.failures = failures
        draw()
    }

    /** Put back what was open and chosen, after the page was rebuilt. */
    fun restore(openId: String?, filter: String, query: String) {
        this.openId = openId
        this.filter = filter
        this.query = query
        if (searchField.text.toString() != query) searchField.setText(query)
        offerBack()
        draw()
    }

    /** Open a device, or with null go back to the list. */
    fun open(id: String?) {
        if (id == openId) return
        sheet?.dialog?.dismiss()
        openId = id
        editing = null
        openGroups.clear()
        detailScroll.scrollTo(0, 0)
        onOpen?.invoke(id)
        offerBack()
        draw()
    }

    /** Leave the open device if it covers the list. False when there was nothing to leave. */
    fun back(): Boolean {
        if (openId == null || wide) return false
        open(null)
        return true
    }

    /** Draw again from the devices as they are: a write was answered, or failed. */
    fun refresh() = draw()

    private fun offerBack() {
        onBackOffer?.invoke(openId != null && !wide)
    }

    private fun device(id: String?): Device? = id?.let { wanted -> devices.firstOrNull { it.id == wanted } }

    // ----- layout -----

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val nowWide = MeasureSpec.getSize(widthMeasureSpec) >= Math.round(WIDE_DP * density)
        if (nowWide != wide) {
            wide = nowWide
            arrange()
            // Who is told may lay things out again, which cannot start from inside a measure.
            later.post {
                offerBack()
                draw()
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Side by side when wide; otherwise the open device covers the list. */
    private fun arrange() {
        listScroll.visibility = if (wide || openId == null) View.VISIBLE else View.GONE
        detailScroll.visibility = if (wide || openId != null) View.VISIBLE else View.GONE
        divider.visibility = if (wide) View.VISIBLE else View.GONE
    }

    // ----- small pieces -----

    private fun text(value: CharSequence) = TextView(context).apply { text = value }

    private fun label(value: String, skin: Skin) = text(value).also { skin.label(it) }

    private fun em(skin: Skin, amount: Float) = skin.pxInt(skin.theme.textSize * amount)

    private fun iconBox(skin: Skin, name: String, size: Float): ImageView = ImageView(context).apply {
        val box = em(skin, size)
        val inset = em(skin, size * 0.24f)
        layoutParams = LayoutParams(box, box)
        setPadding(inset, inset, inset, inset)
        setImageDrawable(LineIcon(name, skin.theme.base.iconInk))
        skin.iconBox(this)
    }

    private fun button(skin: Skin, value: String, kind: Skin.ButtonKind = Skin.ButtonKind.PLAIN, onClick: () -> Unit) =
        text(value).apply {
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            skin.button(this, kind)
            setOnClickListener { onClick() }
        }

    private fun iconButton(skin: Skin, name: String, says: String, onClick: () -> Unit) = ImageView(context).apply {
        contentDescription = says
        setImageDrawable(LineIcon(name, skin.theme.text))
        val inset = skin.pxInt(9f)
        setPadding(inset, inset, inset, inset)
        isClickable = true
        isFocusable = true
        layoutParams = LayoutParams(skin.pxInt(40f), skin.pxInt(40f))
        skin.focusRing(this, skin.px(skin.theme.controlRadius))
        setOnClickListener { onClick() }
    }

    private fun card(skin: Skin): LinearLayout = column().also {
        skin.card(it)
        it.layoutParams = LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(skin.theme.gap) }
    }

    /** A card of rows: the rows run to its edges, and each keeps the card's inset for itself. Returns the inset. */
    private fun listCard(skin: Skin): Pair<LinearLayout, Int> {
        val made = card(skin)
        val inset = if (skin.theme.choice("card") == "rule") 0 else skin.pxInt(skin.theme.margin)
        // The space the card keeps above its first line is kept in its tag, for the heading to take.
        made.tag = made.paddingTop
        made.setPadding(0, 0, 0, 0)
        return Pair(made, inset)
    }

    private fun rule(skin: Skin) = View(context).apply {
        setBackgroundColor(skin.rule)
        layoutParams = LayoutParams(match, Math.max(Math.round(density), 1))
    }

    /** A message that fills an empty space: nothing found, still loading, something failed. */
    private fun notice(skin: Skin, icon: String, title: String, detail: String?, action: View? = null): LinearLayout =
        column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(skin.pxInt(12f), skin.pxInt(28f), skin.pxInt(12f), skin.pxInt(28f))
            addView(iconBox(skin, icon, 2.3f))
            addView(text(title).also { skin.name(it); it.gravity = Gravity.CENTER }, LayoutParams(wrap, wrap).apply { topMargin = skin.pxInt(12f) })
            if (detail != null) {
                addView(text(detail).also { skin.state(it); it.gravity = Gravity.CENTER }, LayoutParams(wrap, wrap).apply { topMargin = skin.pxInt(6f) })
            }
            if (action != null) addView(action, LayoutParams(wrap, wrap).apply { topMargin = skin.pxInt(16f) })
        }

    private fun noticeCard(skin: Skin, icon: String, title: String, detail: String?, action: View? = null) =
        card(skin).also { it.addView(notice(skin, icon, title, detail, action)) }

    // ----- changing a value, and saying when a change was not taken -----

    private fun failureOf(edit: Editing?): Failure? =
        if (edit == null) null else failures.firstOrNull { it.deviceId == edit.deviceId && it.path == edit.path }

    /** Where the value being changed stands, for deciding whether what is drawn still holds. */
    private fun editKey(): String {
        val edit = editing ?: return ""
        val device = device(edit.deviceId)
        val waiting = device?.let { isPending(it, edit.path) } == true
        return "${edit.deviceId}/${edit.path}/$waiting/${device?.let { usable(it) }}/${edit.error}/${failureOf(edit)}"
    }

    /** Once the node has answered what was sent: a change it took closes the box, one it did not keeps it open. */
    private fun settle() {
        val edit = editing ?: return
        val device = device(edit.deviceId) ?: return
        if (!edit.sent || isPending(device, edit.path)) return
        if (failureOf(edit) != null) {
            edit.sent = false
            edit.summon = true
        } else {
            editing = null
        }
    }

    /** Whether a change can be asked of a device now: not while it is offline, or the node out of reach. */
    private fun usable(device: Device) = reachable && device.getOnlineStatus() != "offline"

    private fun startEdit(device: Device, path: String, inSheet: Boolean) {
        if (!usable(device)) return
        editing = Editing(device.id, path, device.getValue(path)?.toString().orEmpty(), inSheet)
        draw()
    }

    private fun stopEdit() {
        val edit = editing ?: return
        val shown = failureOf(edit)
        editing = null
        if (shown != null) onDismissFailure?.invoke(shown)
        draw()
    }

    private fun failureWords(skin: Skin, failed: Failure, into: LinearLayout) {
        into.addView(text(failed.title).also { skin.name(it); it.setTextColor(skin.theme.warnText); it.tag = "failure-title" })
        into.addView(text(failed.text).also { skin.state(it, colour = skin.theme.warnText); it.tag = "failure-text" })
    }

    /** A notice that a change was not taken, with the way to put it away. */
    private fun failureNotice(skin: Skin, failed: Failure): LinearLayout = LinearLayout(context).apply {
        tag = "failure"
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        skin.warn(this)
        setPadding(skin.pxInt(12f), skin.pxInt(8f), skin.pxInt(2f), skin.pxInt(8f))
        val words = column()
        failureWords(skin, failed, words)
        addView(words, LayoutParams(0, wrap, 1f))
        addView(
            iconButton(skin, "close", "Dismiss") { onDismissFailure?.invoke(failed) }.also {
                it.tag = "failure-dismiss"
                val inset = skin.pxInt(13f)
                it.setPadding(inset, inset, inset, inset)
            },
            LayoutParams(skin.pxInt(48f), skin.pxInt(48f)),
        )
        layoutParams = LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(skin.theme.gap) }
    }

    /**
     * A notice goes where it will be seen: with the open device when that is
     * what shows or what failed, and otherwise above the list. The failure
     * that the box on show already tells is not told twice. The box is gone
     * from [editing] as soon as it is off the page, so its failure is then
     * told here.
     */
    private fun failuresFor(detail: Boolean): List<Failure> {
        val told = failureOf(editing)
        return failures.filter { it != told && (openId != null && (!wide || it.deviceId == openId)) == detail }
    }

    private fun drawListFailure(skin: Skin) {
        val failed = failuresFor(detail = false)
        if (failed == listFailureDrawn) return
        val new = failed.any { it !in listFailureDrawn }
        listFailureDrawn = failed
        listFailure.removeAllViews()
        for (one in failed) listFailure.addView(failureNotice(skin, one))
        if (new) listScroll.scrollTo(0, 0)
    }

    /**
     * The box a value is changed in: what is typed, its unit, Save and Cancel,
     * and under them what was wrong. While the node has not answered, the box
     * cannot be typed in and nothing more is sent.
     */
    private fun editor(skin: Skin, device: Device, path: String, label: String, unit: String?): LinearLayout {
        val edit = editing!!
        val theme = skin.theme
        val waiting = isPending(device, path)
        val numeric = device.getValue(path) is Number
        val made = column().apply { tag = "editor" }

        val box = EditText(context).apply {
            tag = "edit-box"
            contentDescription = label
            maxLines = 1
            inputType = if (numeric) {
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            imeOptions = EditorInfo.IME_ACTION_DONE
            skin.field(this)
            fontFeatureSettings = "tnum"
            minHeight = skin.pxInt(48f)
            gravity = Gravity.CENTER_VERTICAL
            setText(edit.text)
            setSelection(text.length)
            isEnabled = !waiting
            alpha = if (waiting) 0.6f else 1f
        }
        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                edit.text = s?.toString().orEmpty()
            }
        })
        val save = save@{
            if (editing !== edit || isPending(device, path) || !usable(device)) return@save
            val wanted = DeviceFacts.typed(edit.text, device.getValue(path))
            if (wanted == null) {
                edit.error = "Enter a number."
                edit.summon = true
                draw()
                return@save
            }
            edit.error = null
            edit.sent = true
            onWrite?.invoke(device, path, wanted)
            draw()
        }
        box.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) save()
            action == EditorInfo.IME_ACTION_DONE
        }

        val line = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        line.addView(box, LayoutParams(0, wrap, 1f))
        if (!unit.isNullOrEmpty() && unit != "Boolean") {
            line.addView(text(unit).also { skin.state(it) }, LayoutParams(wrap, wrap).apply { leftMargin = skin.pxInt(6f) })
        }
        line.addView(
            button(skin, "Save", Skin.ButtonKind.PRIMARY) { save() }.also {
                it.tag = "edit-save"
                it.minHeight = skin.pxInt(48f)
                // What is typed is kept while the node is out of reach; it can be saved once it is back.
                it.isEnabled = !waiting && usable(device)
                it.alpha = if (it.isEnabled) 1f else 0.6f
            },
            LayoutParams(wrap, wrap).apply { leftMargin = skin.pxInt(6f) },
        )
        line.addView(
            button(skin, "Cancel", Skin.ButtonKind.GHOST) { stopEdit() }.also {
                it.tag = "edit-cancel"
                it.minHeight = skin.pxInt(48f)
            },
            LayoutParams(wrap, wrap).apply { leftMargin = skin.pxInt(6f) },
        )
        made.addView(line, LayoutParams(match, wrap))

        val wrong = column().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
        edit.error?.let { said ->
            wrong.addView(text(said).also { skin.state(it, colour = theme.warnText); it.tag = "edit-error" })
        }
        failureOf(edit)?.let { failureWords(skin, it, wrong) }
        if (wrong.childCount > 0) made.addView(wrong, LayoutParams(match, wrap).apply { topMargin = skin.pxInt(6f) })

        // The box takes the keyboard when it opens and when it has something to say, not each time a reading redraws it.
        if (edit.summon && !waiting) {
            edit.summon = false
            later.post {
                if (editing === edit && box.isAttachedToWindow) {
                    box.requestFocus()
                    context.getSystemService(InputMethodManager::class.java)?.showSoftInput(box, 0)
                }
            }
        }
        return made
    }

    // ----- drawing -----

    private fun draw() {
        val skin = skin ?: return
        arrange()
        settle()
        drawListFailure(skin)
        drawList(skin)
        drawDetail(skin)
        drawSheet(skin)
    }

    private fun drawList() {
        drawList(skin ?: return)
    }

    private fun matches(device: Device, kind: String, words: String): Boolean =
        (filter == "all" || kind == filter) && (
            words.isEmpty() ||
                "${device.name} ${device.id} ${device.subtitle.orEmpty()} ${device.archetype.label}".lowercase().contains(words)
            )

    private fun drawList(skin: Skin) {
        val state = when {
            devices.isNotEmpty() -> "ready"
            error != null -> "error"
            loading -> "loading"
            else -> "empty"
        }
        val kindOf = devices.associate { it.id to DeviceFacts.kindOf(it) }
        val words = query.trim().lowercase()
        val drawnAs = "$state|$error|$filter|$words|" + devices.joinToString(",") { "${it.id}:${kindOf[it.id]}:${it.name}" }

        offlineChip.visibility = if (!reachable && devices.isNotEmpty()) View.VISIBLE else View.GONE
        if (drawnAs == listDrawn) {
            // Nothing moved: only what the tiles show is brought up to date.
            for (device in devices) tiles[device.id]?.let { fillTile(skin, it, device) }
            return
        }
        listDrawn = drawnAs

        val kinds = DeviceFacts.KINDS
            .map { (key, label) -> Triple(key, label, devices.filter { kindOf[it.id] == key }) }
            .filter { it.third.isNotEmpty() }
        // A kind that has gone is not left chosen with nothing to show. Until a list has come
        // there are no kinds to go by, and a choice put back by [restore] is kept for it.
        if (filter != "all" && devices.isNotEmpty() && kinds.none { it.first == filter }) filter = "all"

        searchBox.visibility = if (devices.isNotEmpty()) View.VISIBLE else View.GONE
        chipsScroll.visibility = if (kinds.size > 1) View.VISIBLE else View.GONE
        chipsRow.removeAllViews()
        if (kinds.size > 1) {
            fun chip(key: String, label: String, count: Int) {
                val chip = text("$label  $count").apply {
                    tag = "chip:$key"
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    isSelected = filter == key
                    setOnClickListener {
                        filter = key
                        drawList()
                    }
                }
                skin.chip(chip, selected = filter == key)
                chipsRow.addView(chip, LayoutParams(wrap, wrap).apply { rightMargin = skin.pxInt(6f) })
            }
            chip("all", "All", devices.size)
            for ((key, label, members) in kinds) chip(key, label, members.size)
        }

        tiles.clear()
        groups.removeAllViews()
        when (state) {
            "loading" -> groups.addView(noticeCard(skin, "devices", "Looking for devices…", null))
            "error" -> groups.addView(
                noticeCard(skin, "alert", "Could not read the devices", error, button(skin, "Try again") { onRetry?.invoke() }),
            )
            "empty" -> groups.addView(noticeCard(skin, "devices", "No devices yet", "Devices appear here once the node knows about them."))
            else -> {
                val shown = kinds
                    .map { (key, label, members) -> Triple(key, label, members.filter { matches(it, key, words) }) }
                    .filter { it.third.isNotEmpty() }
                for ((key, title, members) in shown) {
                    val heading = label("$title · ${members.size}", skin).apply { tag = "group:$key" }
                    groups.addView(heading, LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(8f) })
                    val grid = TileGrid(context).apply {
                        minColumn = skin.pxInt(148f)
                        gap = skin.pxInt(skin.theme.gap)
                    }
                    for (device in members) {
                        val tile = DeviceTile(context).apply {
                            tag = "tile:${device.id}"
                            setOnClickListener { open(device.id) }
                            onSwitch = { path, wanted -> onWrite?.invoke(device, path, wanted) }
                        }
                        tiles[device.id] = tile
                        fillTile(skin, tile, device)
                        grid.addView(tile)
                    }
                    groups.addView(grid, LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(skin.theme.gap) })
                }
                if (shown.isEmpty()) {
                    groups.addView(
                        noticeCard(
                            skin, "search", "Nothing matches", "Try another name, or clear the filter.",
                            button(skin, "Show everything") {
                                filter = "all"
                                searchField.setText("")
                                query = ""
                                drawList()
                            },
                        ),
                    )
                }
            }
        }
    }

    private fun fillTile(skin: Skin, tile: DeviceTile, device: Device) {
        val single = device.getSwitchComponents().singleOrNull()
        val pending = single != null && isPending(device, "${single.path}.switch")
        val usable = reachable && (single == null || isFresh(device, "${single.path}.switch"))
        tile.fill(skin, device, current = wide && device.id == openId, pending = pending, usable = usable)
    }

    private fun drawDetail(skin: Skin) {
        val theme = skin.theme
        val device = device(openId)
        val switches = device?.let { DeviceFacts.switchesOf(it) }.orEmpty()
        val readings = device?.getSummaryMetrics().orEmpty()
        val status = device?.getOnlineStatus()
        val parts = device?.let { DeviceFacts.partsOf(it) }
        val drawnAs = listOf(
            openId, device != null, devices.isNotEmpty() || !loading, System.identityHashCode(device?.structure), status, device?.name,
            device?.archetype?.label, switches.joinToString(",") { "${it.path}:${it.type}:${it.name}" },
            readings.joinToString(",") { it.label }, openGroups.sorted().joinToString(","), parts?.get("settings")?.size,
            failuresFor(detail = true), editKey(),
        ).joinToString("|")
        if (drawnAs == detailDrawn) {
            detailUpdaters.forEach { it() }
            return
        }
        detailDrawn = drawnAs
        detailUpdaters.clear()
        detailBody.removeAllViews()
        val failed = failuresFor(detail = true)
        for (one in failed) detailBody.addView(failureNotice(skin, one))
        if (failed.any { it !in detailFailureDrawn }) detailScroll.scrollTo(0, 0)
        detailFailureDrawn = failed

        if (openId == null) {
            detailBody.addView(noticeCard(skin, "devices", "Choose a device", "Its controls and readings show here."))
            return
        }
        if (device == null) {
            val known = devices.isNotEmpty() || !loading
            detailBody.addView(
                if (known) noticeCard(skin, "box", "No such device", "Nothing called \"$openId\" is known to this node.")
                else noticeCard(skin, "box", "Looking for the device…", null),
            )
            return
        }
        val space = skin.pxInt(theme.gap)

        // What it is, with the way to what it is made of and how it is set up.
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(iconBox(skin, DeviceFacts.iconOf(device), 2.2f))
        val titles = column()
        val title = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // A dot says whether the device is reachable; the words are there for a screen reader.
        title.addView(
            View(context).apply {
                tag = "reach"
                contentDescription = when (status) {
                    "online" -> "Online"
                    "offline" -> "Offline"
                    else -> "Not heard from yet"
                }
                background = FaceDrawable(
                    fill = when (status) {
                        "online" -> theme.reachOn
                        "offline" -> theme.reachOff
                        else -> theme.base.ink3
                    },
                    radius = skin.px(4f),
                )
            },
            LayoutParams(skin.pxInt(8f), skin.pxInt(8f)).apply { rightMargin = em(skin, 0.4f) },
        )
        title.addView(text(device.name).also { skin.heading(it); it.tag = "device-name" }, LayoutParams(0, wrap, 1f))
        titles.addView(title)
        titles.addView(text(device.archetype.label).also { skin.state(it); it.maxLines = 1; it.ellipsize = TextUtils.TruncateAt.END })
        head.addView(titles, LayoutParams(0, wrap, 1f).apply { leftMargin = skin.pxInt(8f) })
        head.addView(iconButton(skin, "info", "About ${device.name}") { openSheet("about") })
        if (parts?.get("settings").orEmpty().isNotEmpty()) {
            head.addView(iconButton(skin, "cog", "${device.name} settings") { openSheet("settings") })
        }
        detailBody.addView(head, LayoutParams(match, wrap).apply { bottomMargin = space })

        if (switches.isNotEmpty()) {
            val (controls, inset) = listCard(skin)
            controls.addView(label("Controls", skin).apply { setPadding(inset, maxOf(controls.tag as Int, inset), inset, skin.pxInt(8f)) })
            for (sw in switches) {
                controls.addView(rule(skin))
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = skin.pxInt(48f)
                    setPadding(inset, skin.pxInt(8f), inset, skin.pxInt(8f))
                }
                row.addView(iconBox(skin, DeviceFacts.ICON_OF_SWITCH[sw.type] ?: "power", 2f))
                val words = column()
                words.addView(text(sw.name).also { skin.name(it) })
                val stateText = text(sw.text).also { skin.state(it); it.tag = "switch-state:${sw.path}" }
                words.addView(stateText)
                row.addView(words, LayoutParams(0, wrap, 1f).apply { leftMargin = skin.pxInt(11f) })
                val toggle = ThemedToggle(context).apply {
                    use(theme)
                    contentDescription = sw.name
                    onWanted = { wanted -> onWrite?.invoke(device, "${sw.path}.switch", wanted) }
                }
                row.addView(toggle, LayoutParams(wrap, wrap))
                val bring = {
                    val now = DeviceFacts.switchesOf(device).firstOrNull { it.path == sw.path }
                    if (now != null) {
                        stateText.text = now.text
                        toggle.isChecked = now.on
                    }
                    // Nothing can be asked of a device that is offline, or of any while the node is out of reach.
                    toggle.isEnabled = reachable && device.getOnlineStatus() != "offline" && isFresh(device, "${sw.path}.switch")
                    toggle.busy = isPending(device, "${sw.path}.switch")
                }
                bring()
                detailUpdaters += bring
                controls.addView(row)
            }
            detailBody.addView(controls)
        }

        if (readings.isNotEmpty()) {
            val now = card(skin)
            now.addView(label("Now", skin), LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(10f) })
            val stats = TileGrid(context).apply {
                minColumn = skin.pxInt(96f)
                gap = space
                rowGap = skin.pxInt(12f)
                fit = true
            }
            for (metric in readings) {
                val stat = column()
                stat.addView(label(metric.label, skin))
                val figure = text(metric.formatted).also { skin.number(it, em = 1.65f); it.maxLines = 1; it.tag = "stat:${metric.path}" }
                stat.addView(figure)
                detailUpdaters += {
                    device.getSummaryMetrics().firstOrNull { it.path == metric.path }?.let { figure.text = it.formatted }
                }
                stats.addView(stat)
            }
            now.addView(stats)
            detailBody.addView(now)
        }

        // What it is, how it is doing and its settings are shown behind the buttons in the heading.
        val components = device.structure?.components.orEmpty().filter { (id, component) -> DeviceFacts.partKind(id, component) == null }
        if (components.isNotEmpty()) {
            val (everything, inset) = listCard(skin)
            everything.addView(label("All readings", skin).apply { setPadding(inset, maxOf(everything.tag as Int, inset), inset, skin.pxInt(8f)) })
            for ((id, component) in components) group(skin, device, id, component, id, inset, top = true, into = everything)
            detailBody.addView(everything)
        }
    }

    /**
     * One component of a device: its readings, and the components inside it.
     * What is inside is drawn stepped in under it, beside a line that runs
     * down from it, so a component within a component reads as a tree.
     */
    private fun group(
        skin: Skin, device: Device, id: String, component: ComponentStructure, path: String, inset: Int, top: Boolean, into: LinearLayout,
    ) {
        val theme = skin.theme
        val inner = component.components.filter { (innerId, innerComponent) -> DeviceFacts.partKind(innerId, innerComponent) == null }
        val open = path in openGroups
        val name = component.name ?: DeviceFacts.titleCase(id)

        into.addView(rule(skin))
        val summary = LinearLayout(context).apply {
            tag = "group:$path"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = skin.pxInt(44f)
            setPadding(inset, skin.pxInt(6f), maxOf(inset, skin.pxInt(theme.margin)), skin.pxInt(6f))
            isClickable = true
            isFocusable = true
            contentDescription = "$name, ${if (open) "open" else "closed"}"
            setOnClickListener {
                if (!openGroups.add(path)) {
                    openGroups.remove(path)
                    // A box inside goes with its group. What was sent stays sent, and if it is not taken the page says so.
                    if (editing?.let { !it.inSheet && it.path.startsWith("$path.") } == true) editing = null
                }
                skin.let { drawDetail(it) }
            }
        }
        summary.addView(
            ImageView(context).apply {
                setImageDrawable(LineIcon("chevron", theme.muted))
                rotation = if (open) 90f else 0f
            },
            LayoutParams(em(skin, 1f), em(skin, 1f)).apply { rightMargin = skin.pxInt(8f) },
        )
        summary.addView(
            text(name).also {
                skin.body(it)
                it.typeface = skin.typeface(if (top) 600 else 500)
            },
            LayoutParams(0, wrap, 1f),
        )
        summary.addView(text("${component.elements.size + inner.size}").also { skin.state(it) })
        into.addView(summary)
        if (!open) return

        val kids = LinearLayout(context).apply { orientation = HORIZONTAL }
        kids.addView(
            View(context).apply { setBackgroundColor(theme.base.ink3) },
            LayoutParams(skin.pxInt(2f), match).apply { leftMargin = inset + em(skin, 0.5f) - skin.pxInt(1f) },
        )
        val rows = column()
        kids.addView(rows, LayoutParams(0, wrap, 1f))
        var first = true
        for ((elementId, meta) in component.elements) {
            val elementPath = "$path.$elementId"
            val elementName = meta.name ?: DeviceFacts.titleCase(elementId)
            val canWrite = DeviceFacts.writable(meta)
            if (!first) rows.addView(rule(skin))
            first = false
            val changing = editing?.takeIf { it.deviceId == device.id && it.path == elementPath && !it.inSheet }
            if (canWrite && changing != null) {
                val row = column().apply {
                    tag = "row:$elementPath"
                    setPadding(em(skin, 1.7f) + skin.pxInt(8f), skin.pxInt(8f), maxOf(inset, skin.pxInt(theme.margin)), skin.pxInt(8f))
                }
                row.addView(text(elementName).also { skin.state(it) }, LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(6f) })
                row.addView(editor(skin, device, elementPath, elementName, DeviceFacts.unitOf(device, elementPath, meta)), LayoutParams(match, wrap))
                rows.addView(row)
                continue
            }
            val row = LinearLayout(context).apply {
                tag = "row:$elementPath"
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = skin.pxInt(38f)
                setPadding(em(skin, 1.7f) + skin.pxInt(8f), skin.pxInt(8f), maxOf(inset, skin.pxInt(theme.margin)), skin.pxInt(8f))
                isClickable = true
                isFocusable = true
                // A value that can be changed is changed by a tap; how it has moved over time is a long press away.
                setOnClickListener {
                    if (canWrite) startEdit(device, elementPath, inSheet = false)
                    else onHistory?.invoke(device, elementPath, elementName, DeviceFacts.unitOf(device, elementPath, meta))
                }
                if (canWrite) {
                    setOnLongClickListener {
                        onHistory?.invoke(device, elementPath, elementName, DeviceFacts.unitOf(device, elementPath, meta))
                        true
                    }
                }
            }
            row.addView(text(elementName).also { skin.state(it) }, LayoutParams(0, wrap, 1f))
            val value = text("").also {
                skin.body(it)
                it.fontFeatureSettings = "tnum"
                it.gravity = Gravity.END
                if (canWrite) {
                    it.setTextColor(theme.accentText)
                    it.paintFlags = it.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                }
            }
            row.addView(value, LayoutParams(wrap, wrap).apply { leftMargin = skin.pxInt(11f) })
            val bring = {
                val shown = DeviceFacts.valueText(device, elementPath, meta)
                value.text = shown
                row.contentDescription = if (canWrite) "Change $elementName, now $shown" else "$elementName, $shown"
            }
            bring()
            detailUpdaters += bring
            rows.addView(row)
        }
        for ((innerId, innerComponent) in inner) {
            group(skin, device, innerId, innerComponent, "$path.$innerId", em(skin, 0.7f), top = false, into = rows)
        }
        into.addView(kids)
    }

    // ----- the sheets behind the (i) and the cog -----

    private fun openSheet(kind: String) {
        val skin = skin ?: return
        if (device(openId) == null) return
        sheet?.dialog?.dismiss()
        val body = column()
        val scroll = ScrollView(context).apply { addView(body) }
        val dialog = BottomSheetDialog(context)
        dialog.setContentView(scroll)
        // The sheet makes room for the keyboard, so the box being typed in stays in sight.
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val opened = Sheet(kind, dialog, body, scroll)
        dialog.setOnDismissListener {
            if (sheet === opened) {
                sheet = null
                // What was being typed goes with the sheet; a failure it was telling is then told by the page.
                if (editing?.inSheet == true) {
                    editing = null
                    if (isAttachedToWindow) draw()
                }
            }
        }
        sheet = opened
        drawSheet(skin)
        skin.sheet(scroll)
        dialog.show()
    }

    /** What the open sheet shows, by kind: for tests. */
    fun sheetShown(): Pair<String, View>? = sheet?.let { it.kind to it.body }

    /** Draw the open sheet from the device as it is now. */
    private fun drawSheet(skin: Skin) {
        val open = sheet ?: return
        val device = device(openId)
        if (device == null) {
            open.dialog.dismiss()
            return
        }
        val theme = skin.theme
        val parts = DeviceFacts.partsOf(device)
        // Nothing can be asked of a device that is offline, or of any while the node is out of reach.
        val offline = !reachable || device.getOnlineStatus() == "offline"
        val info = parts.getValue("info").flatMap { DeviceFacts.elementsUnder(it.component, it.path) }
            .filter { device.getValue(it.path) != null }
        val doing = parts.getValue("status").flatMap { DeviceFacts.elementsUnder(it.component, it.path) }
        val settings = parts.getValue("settings").map { it to DeviceFacts.elementsUnder(it.component, it.path) }
        fun isSwitch(entry: DeviceFacts.Entry) =
            device.getValue(entry.path) is Boolean || DeviceFacts.unitOf(device, entry.path, entry.meta) == "Boolean"

        val failed = failuresFor(detail = true).filter { it.deviceId == device.id }
        val drawnAs = "$failed|${editKey()}|" + if (open.kind == "about") {
            "about|${device.id}|${device.name}|" + (info + doing).joinToString(",") { it.path }
        } else {
            "settings|${device.id}|${device.name}|$offline|" +
                settings.joinToString(";") { (part, entries) -> part.path + ":" + entries.joinToString(",") { "${it.path}=${isSwitch(it)}" } }
        }
        if (drawnAs == open.drawn) {
            open.updaters.forEach { it() }
            return
        }
        open.drawn = drawnAs
        open.updaters.clear()
        val body = open.body
        body.removeAllViews()
        body.setPadding(skin.pxInt(16f), skin.pxInt(10f), skin.pxInt(16f), skin.pxInt(18f))

        val header = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = if (open.kind == "about") "About ${device.name}" else "${device.name} settings"
        header.addView(text(title).also { skin.heading(it, em = 1.2f) }, LayoutParams(0, wrap, 1f))
        header.addView(iconButton(skin, "close", "Close") { open.dialog.dismiss() })
        body.addView(header)
        failed.forEachIndexed { index, one ->
            body.addView(failureNotice(skin, one).also { if (index == 0) (it.layoutParams as LayoutParams).topMargin = skin.pxInt(8f) })
        }
        if (failed.any { it !in open.failed }) open.scroll.scrollTo(0, 0)
        open.failed = failed

        fun heading(value: String) =
            body.addView(label(value, skin), LayoutParams(match, wrap).apply { topMargin = skin.pxInt(14f); bottomMargin = skin.pxInt(8f) })

        /** A boxed list of rows, each a label with something at its right. */
        fun list(rows: List<Pair<String, View>>, paths: List<String?>) {
            val box = column().apply {
                background = FaceDrawable(
                    stroke = skin.rule, strokeWidth = skin.px(1f), radius = minOf(skin.px(theme.controlRadius), skin.px(14f)),
                )
            }
            rows.forEachIndexed { index, (name, control) ->
                if (index > 0) box.addView(rule(skin))
                // A box to type in takes the row's whole width, under the name.
                val stacked = control.tag == "editor"
                val row = LinearLayout(context).apply {
                    orientation = if (stacked) VERTICAL else HORIZONTAL
                    if (!stacked) gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = skin.pxInt(48f)
                    setPadding(skin.pxInt(12f), skin.pxInt(8f), skin.pxInt(12f), skin.pxInt(8f))
                    paths[index]?.let { tag = "row:$it" }
                }
                if (stacked) {
                    row.addView(text(name).also { skin.state(it) }, LayoutParams(match, wrap).apply { bottomMargin = skin.pxInt(6f) })
                    row.addView(control, LayoutParams(match, wrap))
                } else {
                    row.addView(text(name).also { skin.state(it) }, LayoutParams(0, wrap, 1f))
                    row.addView(control, LayoutParams(wrap, wrap).apply { leftMargin = skin.pxInt(11f) })
                }
                box.addView(row)
            }
            body.addView(box, LayoutParams(match, wrap))
        }

        fun value(entry: DeviceFacts.Entry): TextView {
            val shown = text("").also {
                skin.body(it)
                it.fontFeatureSettings = "tnum"
                it.gravity = Gravity.END
            }
            val bring = { shown.text = DeviceFacts.valueText(device, entry.path, entry.meta) }
            bring()
            open.updaters += bring
            return shown
        }

        if (open.kind == "about") {
            heading("What it is")
            val id = text(device.id).also { skin.body(it); it.gravity = Gravity.END }
            list(info.map { it.label to value(it) } + ("Known to the node as" to id), info.map { it.path } + null)
            if (doing.isNotEmpty()) {
                heading("How it is doing")
                list(doing.map { it.label to value(it) }, doing.map { it.path })
            }
            return
        }

        for ((part, entries) in settings) {
            heading(part.trail.joinToString(" › "))
            list(
                entries.map { entry ->
                    entry.label to when {
                        !DeviceFacts.writable(entry.meta) -> value(entry)
                        isSwitch(entry) -> ThemedToggle(context).apply {
                            use(theme)
                            contentDescription = entry.label
                            isEnabled = !offline
                            onWanted = { wanted -> onWrite?.invoke(device, entry.path, wanted) }
                            val bring = {
                                isEnabled = !offline && isFresh(device, entry.path)
                                isChecked = DeviceFacts.isOn(device.getValue(entry.path))
                                busy = isPending(device, entry.path)
                            }
                            bring()
                            open.updaters += bring
                        }
                        editing?.let { it.deviceId == device.id && it.path == entry.path && it.inSheet } == true ->
                            editor(skin, device, entry.path, entry.label, DeviceFacts.unitOf(device, entry.path, entry.meta))
                        else -> text("").also { shown ->
                            shown.gravity = Gravity.CENTER
                            shown.isClickable = true
                            shown.isFocusable = true
                            shown.isEnabled = !offline
                            skin.button(shown, Skin.ButtonKind.GHOST)
                            // It is a value, not a command: it keeps its own letters where a style sets buttons in capitals.
                            shown.isAllCaps = false
                            shown.letterSpacing = 0f
                            shown.typeface = skin.typeface(400)
                            shown.fontFeatureSettings = "tnum"
                            shown.paintFlags = shown.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                            shown.alpha = if (offline) 0.5f else 1f
                            shown.setOnClickListener { startEdit(device, entry.path, inSheet = true) }
                            val bring = {
                                val now = DeviceFacts.valueText(device, entry.path, entry.meta)
                                shown.text = now
                                shown.contentDescription = "Change ${entry.label}, now $now"
                            }
                            bring()
                            open.updaters += bring
                        }
                    }
                },
                entries.map { it.path },
            )
        }
    }

    override fun onDetachedFromWindow() {
        later.removeCallbacksAndMessages(null)
        sheet?.dialog?.dismiss()
        super.onDetachedFromWindow()
    }

    companion object {
        /** From this width the list and the open device sit side by side, as on the web. */
        const val WIDE_DP = 860
    }
}

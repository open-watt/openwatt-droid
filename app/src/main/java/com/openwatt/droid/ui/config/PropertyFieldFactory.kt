package com.openwatt.droid.ui.config

import android.content.Context
import android.content.res.ColorStateList
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.openwatt.droid.R
import com.openwatt.droid.model.OBJECT_FLAGS
import com.openwatt.droid.model.PropertySchema

/**
 * Factory that generates Android form fields from backend property schemas.
 * Each field tracks its original value for dirty comparison.
 */
object PropertyFieldFactory {

    /**
     * Create a form field View for a given property.
     * Returns a wrapper View containing a label and input(s).
     * The wrapper's tag is set to a [FieldState] for dirty tracking and value extraction.
     */
    fun createField(
        context: Context,
        key: String,
        prop: PropertySchema,
        value: Any?,
        enumLoader: ((String) -> Unit)? = null,
        refLoader: ((String) -> Unit)? = null,
    ): View {
        val type = prop.primaryType
        val isReadOnly = prop.isReadOnly

        return when {
            type == "bool" -> createBoolField(context, key, value, isReadOnly)
            type == "enum_ObjectFlags" -> createBitfieldField(context, key, value, isReadOnly)
            type.startsWith("enum_") -> createEnumField(context, key, type, value, isReadOnly, enumLoader)
            type.startsWith("q_") -> createQuantityField(context, key, type, value, isReadOnly)
            type.endsWith("[]") -> createArrayField(context, key, type, value, isReadOnly, refLoader)
            type.startsWith("#") -> createReferenceField(context, key, type, value, isReadOnly, refLoader)
            else -> createBasicField(context, key, type, value, isReadOnly)
        }
    }

    /**
     * Extract the current value from a field's View, properly typed.
     */
    fun extractValue(fieldView: View): Any? {
        val state = fieldView.tag as? FieldState ?: return null
        return state.getValue()
    }

    /**
     * Check if a field has been modified from its original value.
     */
    fun isDirty(fieldView: View): Boolean {
        val state = fieldView.tag as? FieldState ?: return false
        return state.isDirty()
    }

    /**
     * Update a field's displayed value (for live backend updates on non-dirty fields).
     */
    fun updateValue(fieldView: View, newValue: Any?) {
        (fieldView.tag as? FieldState)?.refresh(newValue)
    }

    /**
     * Update the dirty visual indicator on a field.
     */
    fun updateDirtyIndicator(fieldView: View) {
        val state = fieldView.tag as? FieldState ?: return
        val label = fieldView.findViewWithTag<TextView>("field_label")
        if (label != null) {
            if (state.isDirty()) {
                label.setTextColor(ContextCompat.getColor(fieldView.context, R.color.purple_500))
            } else {
                (label.getTag(R.id.tag_label_colors) as? ColorStateList)?.let { label.setTextColor(it) }
            }
        }
    }

    // ─── Field Creators ──────────────────────────────────────────────

    private fun createBasicField(
        context: Context,
        key: String,
        type: String,
        value: Any?,
        isReadOnly: Boolean,
    ): View {
        val wrapper = createFieldWrapper(context, key)

        val inputLayout = TextInputLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }

        val editText = TextInputEditText(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            isEnabled = !isReadOnly

            when (type) {
                "int" -> {
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                }
                "uint" -> {
                    inputType = InputType.TYPE_CLASS_NUMBER
                }
                "num" -> {
                    inputType = InputType.TYPE_CLASS_NUMBER or
                        InputType.TYPE_NUMBER_FLAG_DECIMAL or
                        InputType.TYPE_NUMBER_FLAG_SIGNED
                }
                "byte" -> {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    hint = "0-255"
                }
                "ipv4" -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    hint = "192.168.1.1"
                }
                "eui" -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    hint = "00:11:22:33:44:55:66:77"
                }
                "Duration" -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    hint = "1h30min, 5s, 300ms"
                }
                "dt" -> {
                    inputType = InputType.TYPE_CLASS_DATETIME
                }
                "com" -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    hint = "@device.component"
                }
                "elem" -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                    hint = "@device.component.element"
                }
                "byte[]" -> {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    minLines = 2
                    maxLines = 5
                    hint = "Base64 encoded data"
                }
                else -> {
                    inputType = InputType.TYPE_CLASS_TEXT
                }
            }
        }

        inputLayout.addView(editText)
        wrapper.addView(inputLayout)

        val state = object : FieldState(key) {
            override fun getValue(): Any? {
                val text = editText.text?.toString() ?: ""
                if (text.isEmpty()) return ""
                return when (type) {
                    "int", "uint", "byte" -> text.toLongOrNull() ?: text
                    "num" -> text.toDoubleOrNull() ?: text
                    else -> text
                }
            }

            override fun show(v: Any?) {
                editText.setText(v?.toString() ?: "")
            }

            override fun fromServer(v: Any?): Any? = if (type == "Duration") durationText(v) else super.fromServer(v)
        }
        state.load(value)
        wrapper.tag = state

        // Track changes for dirty indicator
        editText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updateDirtyIndicator(wrapper)
            }
        })

        return wrapper
    }

    private fun createBoolField(
        context: Context,
        key: String,
        value: Any?,
        isReadOnly: Boolean,
    ): View {
        val wrapper = createFieldWrapper(context, key, includeLabel = false)

        val switch = SwitchMaterial(context).apply {
            text = formatLabel(key)
            isEnabled = !isReadOnly
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        wrapper.addView(switch)

        val state = object : FieldState(key) {
            override fun getValue(): Any = switch.isChecked
            override fun show(v: Any?) {
                switch.isChecked = v == true || v?.toString() == "true"
            }
        }
        state.load(value)
        wrapper.tag = state

        switch.setOnCheckedChangeListener { _, _ -> updateDirtyIndicator(wrapper) }

        return wrapper
    }

    private fun createEnumField(
        context: Context,
        key: String,
        type: String,
        value: Any?,
        isReadOnly: Boolean,
        enumLoader: ((String) -> Unit)?,
    ): View {
        val wrapper = createFieldWrapper(context, key)
        val enumName = type.removePrefix("enum_")

        // Material "exposed dropdown menu" idiom: a non-editable text field
        // with a chevron that opens a selection list. inputType=none + the
        // endIconMode tell TextInputLayout to render this as a dropdown.
        val inputLayout = TextInputLayout(
            context,
            null,
            com.google.android.material.R.attr.textInputStyle,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        }

        val autoComplete = MaterialAutoCompleteTextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            isEnabled = !isReadOnly
            inputType = InputType.TYPE_NULL // non-editable; pick from list only
            keyListener = null              // disables software keyboard entirely
            tag = "enum_input" // marker for population
        }

        inputLayout.addView(autoComplete)
        wrapper.addView(inputLayout)

        // Store enum mapping for value extraction
        val enumMap = mutableMapOf<String, Any>() // member name -> value
        wrapper.setTag(R.id.tag_enum_map, enumMap)
        wrapper.setTag(R.id.tag_enum_name, enumName)

        val state = EnumFieldState(key, enumMap) { text ->
            // Rewriting the same text would close an open list.
            if (autoComplete.text?.toString() != text) autoComplete.setText(text, false)
        }
        state.load(value)
        wrapper.tag = state
        autoComplete.setOnItemClickListener { parent, _, position, _ ->
            state.pick(parent.getItemAtPosition(position).toString())
        }

        // Request async enum loading
        enumLoader?.invoke(enumName)

        return wrapper
    }

    private fun createReferenceField(
        context: Context,
        key: String,
        type: String,
        value: Any?,
        isReadOnly: Boolean,
        refLoader: ((String) -> Unit)?,
    ): View {
        val wrapper = createFieldWrapper(context, key)
        val refType = type.removePrefix("#")

        // Combobox idiom: editable text field (free-text ref name allowed)
        // plus a chevron that opens the list of known items. Uses the same
        // TextInputLayout + MaterialAutoCompleteTextView pairing as enum, but
        // keeps inputType editable so typing still works.
        val inputLayout = TextInputLayout(
            context,
            null,
            com.google.android.material.R.attr.textInputStyle,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        }

        val autoComplete = MaterialAutoCompleteTextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            isEnabled = !isReadOnly
            threshold = 1
            tag = "ref_input"
        }

        inputLayout.addView(autoComplete)
        wrapper.addView(inputLayout)

        wrapper.setTag(R.id.tag_ref_type, refType)

        val state = object : FieldState(key) {
            override fun getValue(): Any? = autoComplete.text?.toString() ?: ""
            override fun show(v: Any?) {
                autoComplete.setText(v?.toString() ?: "", false)
            }
        }
        state.load(value)
        wrapper.tag = state

        autoComplete.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updateDirtyIndicator(wrapper)
            }
        })

        refLoader?.invoke(refType)

        return wrapper
    }

    private fun createQuantityField(
        context: Context,
        key: String,
        type: String,
        value: Any?,
        isReadOnly: Boolean,
    ): View {
        val unit = type.removePrefix("q_")
        val wrapper = createFieldWrapper(context, key)

        val inputLayout = TextInputLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            suffixText = unit
        }

        val editText = TextInputEditText(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            isEnabled = !isReadOnly
        }

        inputLayout.addView(editText)
        wrapper.addView(inputLayout)

        val state = object : FieldState(key) {
            override fun getValue(): Any? {
                val text = editText.text?.toString() ?: ""
                return if (text.isEmpty()) "" else text.toDoubleOrNull() ?: text
            }

            override fun show(v: Any?) {
                editText.setText(v?.toString() ?: "")
            }
        }
        state.load(value)
        wrapper.tag = state

        editText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updateDirtyIndicator(wrapper)
            }
        })

        return wrapper
    }

    private fun createBitfieldField(
        context: Context,
        key: String,
        value: Any?,
        isReadOnly: Boolean,
    ): View {
        val wrapper = createFieldWrapper(context, key)

        val buttonsLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val buttons = mutableListOf<MaterialButton>()

        for (flag in OBJECT_FLAGS) {
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = flag.letter.toString()
                isCheckable = true
                isEnabled = !isReadOnly
                minWidth = 0
                minimumWidth = 0
                insetTop = 0
                insetBottom = 0
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(2, 0, 2, 0)
                }
                contentDescription = flag.name
            }
            buttons.add(btn)
            buttonsLayout.addView(btn)
        }

        wrapper.addView(buttonsLayout)

        val state = object : FieldState(key) {
            override fun getValue(): Any {
                var result = 0
                for ((i, btn) in buttons.withIndex()) {
                    if (btn.isChecked) {
                        result = result or (1 shl OBJECT_FLAGS[i].bit)
                    }
                }
                return result
            }

            override fun show(v: Any?) {
                val num = (v as? Number)?.toInt() ?: 0
                for ((i, btn) in buttons.withIndex()) {
                    btn.isChecked = num and (1 shl OBJECT_FLAGS[i].bit) != 0
                }
            }
        }
        state.load(value)
        wrapper.tag = state

        for (btn in buttons) {
            btn.addOnCheckedChangeListener { _, _ -> updateDirtyIndicator(wrapper) }
        }

        return wrapper
    }

    private fun createArrayField(
        context: Context,
        key: String,
        type: String,
        value: Any?,
        isReadOnly: Boolean,
        refLoader: ((String) -> Unit)?,
    ): View {
        val baseType = type.removeSuffix("[]")
        val isReference = baseType.startsWith("#")
        val wrapper = createFieldWrapper(context, key)

        val itemsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            tag = "array_container"
        }

        // Track text fields for value extraction
        val itemFields = mutableListOf<EditText>()

        fun addArrayItem(v: Any?) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = 4 }
            }

            // A reference row is the same combobox as a single reference.
            val inputLayout = if (isReference) {
                TextInputLayout(context, null, com.google.android.material.R.attr.textInputStyle).apply {
                    endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
                }
            } else {
                TextInputLayout(context)
            }
            inputLayout.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            inputLayout.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE

            val editText: EditText = if (isReference) {
                MaterialAutoCompleteTextView(context).apply {
                    threshold = 1
                    tag = "ref_input"
                    setText(v?.toString() ?: "", false)
                    setAdapter(choicesAdapter(context, wrapper.getTag(R.id.tag_ref_choices) as? List<*>))
                }
            } else {
                TextInputEditText(context).apply {
                    inputType = when (baseType) {
                        "int", "uint", "byte" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                        "num" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                        else -> InputType.TYPE_CLASS_TEXT
                    }
                    setText(v?.toString() ?: "")
                }
            }
            editText.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            editText.isEnabled = !isReadOnly
            itemFields.add(editText)
            // The text is set above, so only the user's changes reach this.
            editText.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    updateDirtyIndicator(wrapper)
                }
            })

            inputLayout.addView(editText)
            row.addView(inputLayout)

            if (!isReadOnly) {
                val removeBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "×"
                    minWidth = 0
                    minimumWidth = 0
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = 4 }
                }
                removeBtn.setOnClickListener {
                    itemFields.remove(editText)
                    itemsContainer.removeView(row)
                    updateDirtyIndicator(wrapper)
                }
                row.addView(removeBtn)
            }

            itemsContainer.addView(row)
        }

        wrapper.addView(itemsContainer)

        if (!isReadOnly) {
            val addBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "+ Add"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            addBtn.setOnClickListener {
                addArrayItem("")
                updateDirtyIndicator(wrapper)
            }
            wrapper.addView(addBtn)
        }

        val state = object : FieldState(key) {
            override fun getValue(): Any {
                return itemFields.mapNotNull { field ->
                    val text = field.text?.toString() ?: ""
                    if (text.isEmpty()) null
                    else when (baseType) {
                        "int", "uint", "byte" -> text.toLongOrNull() ?: text
                        "num" -> text.toDoubleOrNull() ?: text
                        else -> text
                    }
                }
            }

            override fun show(v: Any?) {
                itemFields.clear()
                itemsContainer.removeAllViews()
                (v as? List<*>)?.forEach { addArrayItem(it) }
            }
        }
        state.load(value)
        wrapper.tag = state

        if (isReference) {
            val refType = type.removePrefix("#")
            wrapper.setTag(R.id.tag_ref_type, refType)
            refLoader?.invoke(refType)
        }

        return wrapper
    }

    // ─── Helpers ─────────────────────────────────────────────────────

    private fun createFieldWrapper(
        context: Context,
        key: String,
        includeLabel: Boolean = true,
    ): LinearLayout {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (12 * context.resources.displayMetrics.density).toInt()
            }
        }

        if (includeLabel) {
            val label = TextView(context).apply {
                text = formatLabel(key)
                textSize = 12f
                tag = "field_label"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = (4 * context.resources.displayMetrics.density).toInt()
                }
            }
            // The colours to return to when an edit is undone.
            label.setTag(R.id.tag_label_colors, label.textColors)
            wrapper.addView(label)
        }

        return wrapper
    }

    fun formatLabel(key: String): String {
        return key
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .split(" ")
            .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    fun unwrapQuantity(value: Any?): Any? {
        if (value is Map<*, *> && value.containsKey("q")) {
            return value["q"]
        }
        return value
    }

    /**
     * Populate an enum dropdown after async loading.
     */
    fun populateEnumField(fieldView: View, options: Map<String, Any>) {
        val autoComplete = fieldView.findViewWithTag<AutoCompleteTextView>("enum_input") ?: return
        val enumMap = fieldView.getTag(R.id.tag_enum_map) as? MutableMap<String, Any> ?: return
        val state = fieldView.tag as? FieldState ?: return
        // The members can arrive again after the user has picked one.
        val picked = state.isDirty()

        enumMap.clear()
        enumMap.putAll(options)

        val displayNames = options.keys.toList()
        val adapter = ArrayAdapter(fieldView.context, android.R.layout.simple_dropdown_item_1line, displayNames)
        autoComplete.setAdapter(adapter)

        if (!picked) state.load(state.originalValue)
    }

    /**
     * Populate a reference field's suggestions after async loading.
     */
    fun populateReferenceField(fieldView: View, suggestions: List<String>) {
        val sorted = suggestions.sortedWith(String.CASE_INSENSITIVE_ORDER)
        // A list of references keeps the choices for rows added later.
        fieldView.setTag(R.id.tag_ref_choices, sorted)
        referenceInputs(fieldView).forEach { it.setAdapter(choicesAdapter(fieldView.context, sorted)) }
    }

    private fun referenceInputs(view: View): List<AutoCompleteTextView> = when {
        view is AutoCompleteTextView -> if (view.tag == "ref_input") listOf(view) else emptyList()
        view is ViewGroup -> (0 until view.childCount).flatMap { referenceInputs(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun choicesAdapter(context: Context, choices: List<*>?) =
        ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, choices.orEmpty().map { it.toString() })
}

/**
 * Tracks a form field's current value against the one the server last gave, or its default.
 */
abstract class FieldState(val key: String) {
    var originalValue: Any? = null
        private set

    /** What [getValue] returned for [originalValue]. The form may write a value
     *  differently from the server, and that alone is not an edit. */
    private var unedited: Any? = null
    private var loading = false

    abstract fun getValue(): Any?
    protected abstract fun show(v: Any?)

    /** A value from the server, as [show] takes it. */
    protected open fun fromServer(v: Any?): Any? = PropertyFieldFactory.unwrapQuantity(v)

    /** Show a value from the server, dropping any edit. */
    fun load(v: Any?) {
        val value = fromServer(v)
        originalValue = value
        loading = true
        show(value)
        loading = false
        unedited = getValue()
    }

    /** Follow a live update, unless the user has edited the field. */
    fun refresh(v: Any?) {
        // Showing a value that has not changed would still move the cursor.
        if (!isDirty() && fromServer(v) != originalValue) load(v)
    }

    /** Whether the user has changed the field. */
    fun isDirty(): Boolean = !loading && getValue() != unedited
}

/** The values the user has changed, by property. */
fun changedValues(states: Iterable<FieldState>): Map<String, Any?> =
    states.filter { it.isDirty() }.associate { it.key to it.getValue() }

/**
 * An enum field. The server reports a value as a number but accepts only the
 * member's name. [members] is empty until the enum has loaded. Until then, or
 * if no member has the value, the number is only shown: it may look like the
 * name of another member.
 */
class EnumFieldState(
    key: String,
    private val members: Map<String, Any>,
    private val showText: (String) -> Unit,
) : FieldState(key) {
    /** The chosen member, empty if there is no value, or null if it has no name. */
    private var name: String? = null

    fun pick(member: String) {
        name = member
    }

    override fun getValue(): Any? = name

    override fun show(v: Any?) {
        val text = v?.toString().orEmpty()
        name = if (text.isEmpty()) "" else members.entries.find { it.value.toString() == text }?.key
        showText(name ?: text)
    }
}

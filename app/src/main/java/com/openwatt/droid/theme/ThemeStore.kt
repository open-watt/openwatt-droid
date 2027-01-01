package com.openwatt.droid.theme

import android.content.Context
import android.content.res.Configuration

/**
 * Which theme this phone shows: a style, a colour file, and light, dark or
 * whatever the phone is set to. The choice is kept on this phone only.
 *
 * The built-in styles and colour files are the web client's, as text files
 * under `assets/themes`. They are read when first asked for.
 */
object ThemeStore {
    /** A style's name, a colour file's name, and `auto`, `light` or `dark`. */
    data class Choice(val style: String, val colours: String, val mode: String)

    val DEFAULT = Choice(style = "signal", colours = "signal", mode = "auto")
    val MODES = listOf("auto", "light", "dark")

    private const val PREFS = "openwatt.theme"
    private var styles: Map<String, String>? = null
    private var colours: Map<String, String>? = null
    private val listeners = LinkedHashSet<() -> Unit>()

    private fun read(context: Context, kind: String): Map<String, String> {
        val assets = context.applicationContext.assets
        return assets.list("themes/$kind").orEmpty().sorted().associate { file ->
            file.removeSuffix(".txt") to assets.open("themes/$kind/$file").bufferedReader().use { it.readText() }
        }
    }

    /** The built-in style files, by name. */
    fun styles(context: Context): Map<String, String> = styles ?: read(context, "style").also { styles = it }

    /** The built-in colour files, by name. */
    fun colours(context: Context): Map<String, String> = colours ?: read(context, "colours").also { colours = it }

    /** The choice kept on this phone. Anything it does not recognise falls back to the default. */
    fun choice(context: Context): Choice {
        val saved = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val style = saved.getString("style", null)
        val colourFile = saved.getString("colours", null)
        val mode = saved.getString("mode", null)
        return Choice(
            style = style?.takeIf { it in styles(context) } ?: DEFAULT.style,
            colours = colourFile?.takeIf { it in colours(context) } ?: DEFAULT.colours,
            mode = mode?.takeIf { it in MODES } ?: DEFAULT.mode,
        )
    }

    /** Keep a new choice and tell everything drawn from the theme. A choice with an unknown name is ignored. */
    fun set(context: Context, choice: Choice) {
        if (choice.style !in styles(context) || choice.colours !in colours(context) || choice.mode !in MODES) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("style", choice.style).putString("colours", choice.colours).putString("mode", choice.mode)
            .apply()
        listeners.toList().forEach { it() }
    }

    /** The mode actually drawn: `auto` follows the phone. */
    fun mode(context: Context, choice: Choice = choice(context)): String {
        if (choice.mode != "auto") return choice.mode
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return if (night == Configuration.UI_MODE_NIGHT_YES) "dark" else "light"
    }

    /** The theme to draw with now. */
    fun theme(context: Context, choice: Choice = choice(context)): Theme {
        val mode = mode(context, choice)
        val style = ThemeEngine.readStyle(styles(context).getValue(choice.style)).style
        val read = ThemeEngine.readColours(colours(context).getValue(choice.colours), mode)
        return Theme(style, read.colours, mode)
    }

    /** Call [listener] whenever the choice changes. Returns a function that stops it. */
    fun onChange(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }
}

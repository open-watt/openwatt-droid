package com.openwatt.droid.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws Android views from a [Theme], as the web stylesheet draws its widgets.
 *
 * Each function here stands for one class of `css/next.css`: `card` for
 * `.card`, `chip` for `.chip`, and so on. A style choice changes what the
 * function sets, so a page never asks which style is in use.
 */
class Skin(private val context: Context, val theme: Theme) {
    private val density = context.resources.displayMetrics.density

    /** dp to pixels. */
    fun px(dp: Float): Float = dp * density
    fun pxInt(dp: Float): Int = Math.round(dp * density)

    private val raised = theme.choice("card") == "raised"
    private val ruled = theme.choice("card") == "rule"
    private val shadowed = theme.choice("shadow") != "none"

    // ----- text -----

    /** The font family for a kind of font. No font is shipped: these are the phone's own. */
    private fun family(kind: String) = when (kind) {
        "condensed" -> "sans-serif-condensed"
        "mono" -> "monospace"
        "serif" -> "serif"
        // Android has no humanist or grotesque family of its own; its normal font stands in.
        else -> "sans-serif"
    }

    private val bodyFamily = family(theme.choice("font"))
    private val headFamily = if (theme.choice("headings") == "serif") "serif" else bodyFamily

    /** A typeface of [weight], 100 to 900. A grotesque style draws everything at normal weight. */
    fun typeface(weight: Int, heading: Boolean = false): Typeface {
        val wanted = if (theme.choice("font") == "grotesque") 400 else weight
        val base = Typeface.create(if (heading) headFamily else bodyFamily, Typeface.NORMAL)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, wanted, false)
        } else {
            Typeface.create(base, if (wanted >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    /** Text of [em] times the body size. Sizes are sp, so the phone's own text size setting still applies. */
    private fun size(view: TextView, em: Float) = view.setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.textSize * em)

    /** Ordinary text. */
    fun body(view: TextView, palette: Palette = theme.base) {
        size(view, 1f)
        view.typeface = typeface(400)
        view.setTextColor(palette.ink)
        view.isAllCaps = false
        view.letterSpacing = 0f
    }

    /** A thing's name: `.nm`. */
    fun name(view: TextView, palette: Palette = theme.base) {
        body(view, palette)
        view.typeface = typeface(600)
    }

    /** The line of state under a name: `.st`. */
    fun state(view: TextView, palette: Palette = theme.base, colour: Int? = null) {
        body(view, palette)
        size(view, 0.93f)
        view.setTextColor(colour ?: palette.ink2)
    }

    /** A small heading over a group: `.label`. */
    fun label(view: TextView, palette: Palette = theme.base) {
        body(view, palette)
        view.setTextColor(palette.ink2)
        if (theme.choice("label") == "caps") {
            size(view, 0.76f)
            view.typeface = typeface(600)
            view.isAllCaps = true
            view.letterSpacing = 0.08f
        } else {
            size(view, 0.9f)
        }
    }

    /** The weight figures are drawn at. */
    val numberWeight: Int
        get() = when {
            theme.choice("numbers") == "light" -> 300
            theme.choice("font") == "condensed" || theme.choice("font") == "humanist" -> 700
            else -> 600
        }

    /** A figure: `.num`, [em] times the body size. */
    fun number(view: TextView, em: Float = 1f, palette: Palette = theme.base) {
        size(view, em)
        view.typeface = typeface(numberWeight, heading = true)
        view.setTextColor(palette.ink)
        view.fontFeatureSettings = "tnum, lnum"
    }

    /** A page or section title. */
    fun heading(view: TextView, em: Float = 1.35f, palette: Palette = theme.base) {
        size(view, em)
        view.typeface = typeface(700, heading = true)
        view.setTextColor(palette.ink)
    }

    /** The text of a button, a navigation item or a segment, which a style may set in capitals. */
    private fun buttonText(view: TextView, em: Float, weight: Int) {
        if (theme.choice("buttons") == "caps") {
            size(view, 0.82f)
            view.typeface = typeface(600)
            view.isAllCaps = true
            view.letterSpacing = 0.07f
        } else {
            size(view, em)
            view.typeface = typeface(weight)
            view.isAllCaps = false
            view.letterSpacing = 0f
        }
    }

    // ----- faces -----

    /** The text colour that reads best on a solid [fill]: the theme's text or its background. */
    fun legibleOn(fill: Int): Int =
        if (Theme.contrast(theme.text, fill) >= Theme.contrast(theme.background, fill)) theme.text else theme.background

    /**
     * The colour of the focus ring where [palette] applies. On a tile with a
     * colour of its own the ring is that tile's text colour, which is readable
     * on it; anywhere else it is the theme's ring.
     */
    fun ringColour(palette: Palette = theme.base): Int = if (palette.accent == theme.accent) theme.ring else palette.ink

    /** Of the theme's text, its page, black and white, the colour furthest from every one of the solid [fills]. */
    fun standsOutOn(fills: List<Int>): Int =
        listOf(theme.text, theme.background, -0x1000000, -0x1).maxByOrNull { colour -> fills.minOf { Theme.contrast(colour, it) } }!!

    /** The solid colours of the face [view] was given, as they show where [palette] applies. */
    fun faceOf(view: View, palette: Palette = theme.base): List<Int> {
        val under = Theme.over(palette.face, theme.background)
        val face = view.background as? FaceDrawable
        val fills = face?.gradient?.toList() ?: listOf(face?.fill ?: 0)
        return fills.map { Theme.over(it, under) }
    }

    /**
     * Ring [view] while it has the keyboard. Call it once the view has its
     * face: the ring's inner band is picked to stand out on that face, since
     * the ring's own colour may be the colour the widget is filled with.
     * [resting] is a line kept in the ring's place when the view has not the focus.
     */
    fun focusRing(view: View, radius: Float, palette: Palette = theme.base, resting: Int = 0) {
        view.foreground = FocusRing(
            ringColour(palette), px(2f), radius, resting,
            inner = standsOutOn(faceOf(view, palette)), innerWidth = px(1.5f),
        )
    }

    /** The page behind everything: a plain colour, or the colour file's gradient. */
    fun page(view: View) {
        val wash = theme.wash
        view.background = if (wash != null && wash.size > 1) WashDrawable(wash) else FaceDrawable(fill = theme.background)
    }

    private fun raise(large: Boolean) = if (large) px(5f) to px(12f) else px(2f) to px(5f)

    /** A card: `.card`. Sets the padding a card keeps round what is in it. */
    fun card(view: View) {
        val pad = pxInt(theme.margin)
        when {
            ruled -> {
                view.background = FaceDrawable(edgeLine = theme.text, edgeLineWidth = px(1f))
                view.setPadding(0, pad, 0, pad)
            }
            raised -> {
                val (offset, blur) = raise(large = true)
                view.background = FaceDrawable(
                    fill = theme.surface, radius = px(theme.radius),
                    raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset, raiseBlur = blur,
                )
                view.setPadding(pad, pad, pad, pad)
            }
            else -> {
                view.background = FaceDrawable(
                    fill = theme.surface, stroke = theme.line, strokeWidth = px(theme.border), radius = px(theme.radius),
                )
                view.setPadding(pad, pad, pad, pad)
                shadow(view, large = true)
            }
        }
    }

    /** The soft shadow a style can give cards. Android draws it grey; only Android 9 on can colour it. */
    private fun shadow(view: View, large: Boolean, colour: Int? = null) {
        if (!shadowed) {
            view.elevation = 0f
            return
        }
        view.elevation = px(if (large) 6f else 3f)
        if (colour != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.outlineSpotShadowColor = colour
            view.outlineAmbientShadowColor = colour
        }
    }

    /** A device's tile: a card whose face follows [look]. */
    fun tile(view: View, look: TileLook) {
        val radius = px(theme.radius)
        view.background = when {
            look.pressed -> {
                val (offset, _) = raise(large = false)
                FaceDrawable(
                    fill = look.fill, radius = radius, sunk = true, raiseOffset = offset,
                    raiseHigh = if (raised) theme.raisedHigh else 0,
                    raiseLow = if (raised) theme.raisedLow else Theme.argb("#00000040"),
                    stroke = look.border, strokeWidth = px(theme.border),
                )
            }
            raised -> {
                val (offset, blur) = raise(large = true)
                FaceDrawable(
                    fill = look.fill, radius = radius,
                    raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset, raiseBlur = blur,
                    topBar = look.topBar, topBarHeight = px(4f), ring = look.innerRing, ringWidth = px(1.5f),
                )
            }
            else -> FaceDrawable(
                // A ruled style draws its cards as lines, but a tile keeps a thin box.
                fill = if (ruled && look.fill == theme.surface) 0 else look.fill,
                stroke = look.border, strokeWidth = if (ruled) px(1f) else px(theme.border),
                radius = if (ruled) 0f else radius,
                topBar = look.topBar, topBarHeight = px(4f), ring = look.innerRing, ringWidth = px(1.5f),
            )
        }
        val pad = pxInt(if (ruled) 12f else theme.margin)
        view.setPadding(pad, pad, pad, pad)
        if (!raised && !look.pressed) shadow(view, large = true)
        focusRing(view, if (ruled) 0f else radius, look.palette)
    }

    /** The box behind an icon: `.ic`. */
    fun iconBox(view: View, palette: Palette = theme.base) {
        val radius = px(theme.controlRadius)
        view.background = when {
            raised && palette.iconBox == 0 -> {
                val (offset, blur) = raise(large = false)
                FaceDrawable(
                    fill = theme.surface, radius = radius,
                    raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset, raiseBlur = blur,
                )
            }
            ruled && palette.iconBox == 0 -> FaceDrawable(stroke = palette.iconInk, strokeWidth = px(1f), radius = radius)
            else -> FaceDrawable(fill = palette.iconBox, radius = radius)
        }
    }

    /** A small pill: a filter that can be [selected], or a status that may [warn]. `.chip`. */
    fun chip(view: TextView, selected: Boolean = false, warn: Boolean = false, palette: Palette = theme.base) {
        body(view, palette)
        size(view, 0.9f)
        val shape = theme.choice("chips")
        val radius = when (shape) {
            "square" -> px(3f)
            "outline" -> px(theme.controlRadius)
            else -> px(999f)
        }
        val outline = shape == "outline"
        val (offset, blur) = raise(large = false)
        when {
            warn -> {
                view.background = FaceDrawable(
                    fill = if (outline) 0 else theme.warnFill, radius = radius,
                    stroke = if (outline) theme.warning else 0, strokeWidth = px(1f),
                )
                view.setTextColor(theme.warnText)
            }
            selected && raised -> {
                view.background = FaceDrawable(
                    fill = theme.surface, radius = radius,
                    raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset, raiseBlur = blur,
                )
                view.setTextColor(theme.accentText)
                view.typeface = typeface(600)
            }
            selected -> {
                // On a tile of its own colour the text colour may be the page's, so the label is picked to suit the fill.
                view.background = FaceDrawable(fill = palette.ink, radius = radius)
                view.setTextColor(legibleOn(palette.ink))
            }
            raised -> view.background = FaceDrawable(
                fill = theme.surface, radius = radius, sunk = true,
                raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset,
            )
            outline -> view.background = FaceDrawable(stroke = palette.ink3, strokeWidth = px(1f), radius = radius)
            else -> view.background = FaceDrawable(fill = theme.surface2, radius = radius)
        }
        view.minHeight = pxInt(28f)
        view.setPadding(pxInt(11f), 0, pxInt(11f), 0)
        focusRing(view, radius, palette)
    }

    enum class ButtonKind { PLAIN, PRIMARY, GHOST }

    /** A button: `.btn`. */
    fun button(view: TextView, kind: ButtonKind = ButtonKind.PLAIN, palette: Palette = theme.base) {
        buttonText(view, 0.96f, 600)
        val radius = px(theme.controlRadius)
        val (offset, blur) = raise(large = false)
        view.elevation = 0f
        when (kind) {
            ButtonKind.GHOST -> {
                view.background = FaceDrawable(radius = radius)
                view.setTextColor(palette.ink)
            }
            ButtonKind.PRIMARY -> {
                if (ruled) {
                    view.background = FaceDrawable(fill = palette.ink, radius = radius)
                    view.setTextColor(legibleOn(palette.ink))
                } else {
                    val far = theme.accentTo
                    view.background = FaceDrawable(
                        fill = palette.accent, radius = radius,
                        gradient = far?.let { intArrayOf(palette.accent, it) },
                    )
                    view.setTextColor(palette.onAccent)
                    if (theme.choice("shadow") == "glow") shadow(view, large = false, colour = palette.accent)
                }
            }
            ButtonKind.PLAIN -> {
                view.background = when {
                    ruled -> FaceDrawable(stroke = palette.ink, strokeWidth = px(1f), radius = radius)
                    raised -> FaceDrawable(
                        fill = theme.surface, radius = radius,
                        raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset, raiseBlur = blur,
                    )
                    else -> FaceDrawable(
                        fill = theme.surface, stroke = palette.ink3, strokeWidth = px(maxOf(theme.border, 1f)), radius = radius,
                    )
                }
                view.setTextColor(palette.ink)
            }
        }
        view.minHeight = pxInt(36f)
        val side = pxInt(if (kind == ButtonKind.GHOST) 8f else 15f)
        view.setPadding(side, 0, side, 0)
        focusRing(view, radius, palette)
    }

    /** The box a value is typed in: `form.edit input`. */
    fun field(view: TextView) {
        body(view)
        val radius = px(theme.controlRadius)
        view.background = FaceDrawable(stroke = theme.base.ink3, strokeWidth = px(1f), radius = radius)
        view.setHintTextColor(theme.muted)
        view.setPadding(pxInt(10f), 0, pxInt(10f), 0)
        focusRing(view, radius)
    }

    /** The face of a message that something went wrong: a warning chip's wash, with a control's corners. */
    fun warn(view: View) {
        val outline = theme.choice("chips") == "outline"
        view.background = FaceDrawable(
            fill = if (outline) 0 else theme.warnFill, radius = px(theme.controlRadius),
            stroke = if (outline) theme.warning else 0, strokeWidth = px(1f),
        )
    }

    /** The box round a search field: `.search`. */
    fun search(view: View) {
        val (offset, _) = raise(large = false)
        view.background = when {
            ruled -> FaceDrawable(edgeLine = theme.text, edgeLineWidth = px(1f), edgeLineAtBottom = true)
            raised -> FaceDrawable(
                fill = theme.surface, radius = px(theme.controlRadius), sunk = true,
                raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset,
            )
            else -> FaceDrawable(fill = theme.surface2, radius = px(theme.controlRadius))
        }
        view.minimumHeight = pxInt(38f)
    }

    /**
     * One destination in the navigation, [current] when it is the place you are in.
     * [alongLeft] is true when the navigation runs down the left, not along the bottom.
     */
    fun navItem(view: TextView, current: Boolean, alongLeft: Boolean) {
        buttonText(view, 0.82f, 500)
        val tabs = theme.choice("tabs")
        val radius = if (tabs == "underline") 0f else px(theme.controlRadius)
        view.setTextColor(if (current) theme.text else theme.muted)
        view.background = when {
            !current -> null
            tabs == "underline" -> {
                view.typeface = typeface(600)
                if (alongLeft) SideBarDrawable(theme.accent, px(3f)) else FaceDrawable(topBar = theme.accent, topBarHeight = px(3f))
            }
            tabs == "filled" -> {
                view.setTextColor(theme.onAccent)
                FaceDrawable(fill = theme.accent, radius = radius)
            }
            raised -> {
                view.setTextColor(theme.accentText)
                val (offset, _) = raise(large = false)
                FaceDrawable(
                    fill = theme.surface, radius = radius, sunk = true,
                    raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset,
                )
            }
            else -> FaceDrawable(fill = theme.surface2, radius = radius)
        }
        focusRing(view, radius)
    }

    /** The bed a segmented choice lies in: `.seg`. */
    fun segments(view: View) {
        val radius = px(theme.controlRadius)
        val (offset, _) = raise(large = false)
        when {
            theme.choice("segments") == "boxed" -> {
                view.background = FaceDrawable(stroke = theme.base.ink3, strokeWidth = px(1f))
                view.setPadding(0, 0, 0, 0)
            }
            raised -> {
                view.background = FaceDrawable(
                    fill = theme.surface, radius = radius, sunk = true,
                    raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset,
                )
                view.setPadding(pxInt(3f), pxInt(3f), pxInt(3f), pxInt(3f))
            }
            else -> {
                view.background = FaceDrawable(fill = theme.base.track, radius = radius)
                view.setPadding(pxInt(3f), pxInt(3f), pxInt(3f), pxInt(3f))
            }
        }
    }

    /** One choice of a segmented choice, [chosen] or not. */
    fun segment(view: TextView, chosen: Boolean) {
        buttonText(view, 0.93f, 500)
        val shape = theme.choice("segments")
        val radius = if (shape == "boxed") 0f else maxOf(px(theme.controlRadius) - px(2f), 0f)
        val (offset, blur) = raise(large = false)
        view.elevation = 0f
        view.setTextColor(if (chosen) theme.text else theme.muted)
        view.background = when {
            !chosen -> null
            shape == "boxed" -> {
                view.setTextColor(theme.background)
                FaceDrawable(fill = theme.text)
            }
            shape == "filled" -> {
                view.setTextColor(theme.onAccent)
                FaceDrawable(fill = theme.accent, radius = radius)
            }
            raised -> FaceDrawable(
                fill = theme.surface, radius = radius,
                raiseHigh = theme.raisedHigh, raiseLow = theme.raisedLow, raiseOffset = offset, raiseBlur = blur,
            )
            else -> {
                view.elevation = px(1f)
                FaceDrawable(fill = theme.surface, radius = radius)
            }
        }
        view.setPadding(pxInt(8f), pxInt(6f), pxInt(8f), pxInt(6f))
        focusRing(view, radius)
    }

    /** A see-through colour laid on the page, as a solid colour. */
    fun solid(colour: Int): Int {
        val a = (colour ushr 24) / 255f
        fun channel(shift: Int) =
            Math.round(((colour ushr shift) and 0xff) * a + ((theme.background ushr shift) and 0xff) * (1 - a))
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /**
     * The face of a sheet that slides up from the bottom, drawn on its [content]:
     * the surface made solid, so what is under the sheet does not show through,
     * with the top corners rounded. The library draws a face of its own behind
     * the content, which is let through.
     */
    fun sheet(content: View) {
        content.background = SheetFace(solid(theme.surface), px(theme.radius))
        (content.parent as? View)?.backgroundTintList = android.content.res.ColorStateList.valueOf(0)
    }

    /** The bar or strip the navigation sits on: a little see-through over the page, with a line on its inner edge. */
    fun navBar(view: View) {
        view.setBackgroundColor(if (ruled || raised) 0 else Theme.alpha(theme.surface, 0.92f))
    }

    /** The colour of a thin rule between rows. */
    val rule: Int get() = if (raised) theme.raisedLow else theme.line
}

/** The colour file's page gradient: from the top left to the bottom right, a little steeper than the diagonal. */
/** A box with only its top corners rounded. */
private class SheetFace(private val fill: Int, private val radius: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = android.graphics.RectF()

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipRect(bounds)
        // The bottom corners are drawn below the edge, where they are cut off.
        box.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom + radius)
        paint.color = fill
        canvas.drawRoundRect(box, radius, radius, paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private class WashDrawable(private val colours: List<Int>) : Drawable() {
    private val paint = Paint()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        // The web draws it at 155 degrees: the line runs down and a little to the right.
        val angle = Math.toRadians(155.0)
        val dx = sin(angle).toFloat()
        val dy = -cos(angle).toFloat()
        val half = (kotlin.math.abs(bounds.width() * dx) + kotlin.math.abs(bounds.height() * dy)) / 2
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val stops = if (colours.size == 3) floatArrayOf(0f, 0.48f, 1f) else null
        paint.shader = LinearGradient(
            cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
            colours.toIntArray(), stops, Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) = canvas.drawRect(bounds, paint)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** A bar down the left edge: the mark of the current place when the navigation runs down the side. */
private class SideBarDrawable(private val colour: Int, private val width: Float) : Drawable() {
    private val paint = Paint().apply { color = colour }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.left + width, bounds.bottom.toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

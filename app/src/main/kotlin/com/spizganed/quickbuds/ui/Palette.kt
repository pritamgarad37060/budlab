package com.spizganed.quickbuds.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.util.TypedValue
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The six colour tokens of one preset.
 *
 * Built-in presets are NOT stored as literals here: their values live once, in
 * values/themes.xml, and are read back from the compiled style (see [PaletteStore.builtIn]).
 * Custom presets exist only at runtime and are stored as JSON.
 */
data class Palette(
    val id: String,
    val name: String,
    val builtIn: Boolean,
    val background: Int,
    val card: Int,
    val accent: Int,
    val text: Int,
    val textSecondary: Int,
    val outline: Int,
    /** Glass style: the surfaces are translucent whites over the gradient window ([ThemeRes.glassify]). */
    val glass: Boolean = false,
    /** Glass in light mode: dark text over a light gradient ([ThemeRes.glassify]). */
    val glassLight: Boolean = false
) {
    val isLight get() = if (glass) glassLight else luminance(background) > 0.5

    /** Glass: the ink the surfaces, tracks and rims are drawn in: white on dark, deep blue-black on light. */
    val ink: Int get() = if (glassLight) 0xFF17171A.toInt() else Color.WHITE

    /** The six tokens in display order, for swatches and the colour editor. */
    val tokens get() = intArrayOf(background, card, accent, text, textSecondary, outline)

    fun withToken(index: Int, color: Int): Palette = when (index) {
        0 -> copy(background = color)
        1 -> copy(card = color)
        2 -> copy(accent = color)
        3 -> copy(text = color)
        4 -> copy(textSecondary = color)
        else -> copy(outline = color)
    }

    // ---- Derived colours: computed, never user-editable ----

    /**
     * Label on an accent fill: the lighter of text / background when it reaches 3:1 (WCAG for
     * large text and icons), else whichever reads better. A plain "better" rule put black labels
     * on pure red (#FF0000: black 5.3, white 4.0), which reads as a mistake.
     */
    val onAccent: Int get() {
        if (glass) return glassOnAccent(accent)   // the background is transparent there
        val (light, dark) = if (luminance(text) > luminance(background)) text to background else background to text
        return if (contrast(light, accent) >= 3.0 || contrast(light, accent) >= contrast(dark, accent)) light else dark
    }

    /**
     * Toggle track: outline, lightened a little on dark themes (mockup #2E2E30 -> #3A3A3C). On a
     * light theme the outline is too faint to hold a white thumb, so it is darkened toward text.
     */
    /** Glass: the label on an accent fill: white when it reads (3:1), else the deep ink. */
    private fun glassOnAccent(a: Int) = if (contrast(Color.WHITE, a) >= 3.0) Color.WHITE else 0xFF17171A.toInt()

    val track get() = if (isLight) blend(outline, text, 0.14f) else blend(outline, text, 0.06f)

    /** Toggle thumb when off: text on dark themes; the card colour on light ones (a near-black
     *  thumb looked like a hole in the row). */
    val thumbOff get() = if (isLight) card else withAlpha(text, 0.9f)

    /** Disabled / empty elements: empty ring, placeholder glyphs. */
    val disabled get() = withAlpha(textSecondary, 0.5f)

    /** Background of an expanded row. */
    val expanded get() = blend(card, text, 0.05f)

    /**
     * Material style: a card's tonal surface (M3 surface container), the card tinted by the accent.
     * A black card (OLED Black) is also lifted toward the text, or the cards vanish into the page.
     */
    val container get() = if (glass) (if (glassLight) 0xE6FFFFFF.toInt() else 0x26FFFFFF) else blend(blend(card, text, if (!isLight && luminance(card) < 0.005) 0.09f else 0f), accent, if (isLight) 0.05f else 0.08f)

    /** Material style: a selected element's fill (M3 secondary container); its label is [text]. */
    val tonal get() = if (glass) withAlpha(accent, 0.4f) else blend(container, accent, if (isLight) 0.18f else 0.28f)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name)
        .put("background", background).put("card", card).put("accent", accent)
        .put("text", text).put("textSecondary", textSecondary).put("outline", outline)

    companion object {
        /** Glass: a surface (white at 10%) and a selected surface (white at 22%). */
        const val GLASS_FILL = 0x1AFFFFFF
        const val GLASS_SELECTED = 0x38FFFFFF
        fun fromJson(o: JSONObject) = Palette(
            o.getString("id"), o.getString("name"), false,
            o.getInt("background"), o.getInt("card"), o.getInt("accent"),
            o.getInt("text"), o.getInt("textSecondary"), o.getInt("outline")
        )

        /** WCAG 2 relative luminance. */
        fun luminance(c: Int): Double {
            fun ch(v: Int): Double {
                val s = v / 255.0
                return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
        }

        /** WCAG 2 contrast ratio, 1..21. */
        fun contrast(a: Int, b: Int): Double {
            val la = luminance(a); val lb = luminance(b)
            return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
        }

        /** Alpha included, so a translucent glass surface keeps its alpha when it is blended. */
        fun blend(from: Int, to: Int, t: Float): Int = Color.argb(
            (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t).toInt(),
            (Color.red(from) + (Color.red(to) - Color.red(from)) * t).toInt(),
            (Color.green(from) + (Color.green(to) - Color.green(from)) * t).toInt(),
            (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).toInt()
        )

        fun withAlpha(c: Int, a: Float): Int = (c and 0x00FFFFFF) or ((a * 255).toInt() shl 24)
    }
}

/** Compatibility for widget/configuration code; appearance is owned by ThemeRes. */
object PaletteStore {
    const val OLED = "oled"
    const val DARK = "dark"
    const val WHITE = "white"
    fun auto(c: Context) = ThemeRes.appearance(c) == "System"
    fun wallpaper(c: Context) = false
}

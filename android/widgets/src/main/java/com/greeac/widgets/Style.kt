package com.greeac.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/** Colors run from [ramp] first (top of the digits) to last (bottom). */
class Palette(val key: String, val label: String, val ramp: IntArray) {
    val accent get() = ramp.last()
    val glow get() = ramp[2]

    /** The colored part of the ramp, for thin lines. */
    val vivid get() = intArrayOf(at(0.3f), at(0.55f), at(0.8f), at(1f))

    fun at(t: Float): Int {
        val i = STOPS.indexOfLast { it <= t }.coerceIn(0, STOPS.size - 2)
        return ColorUtils.blendARGB(ramp[i], ramp[i + 1], ((t - STOPS[i]) / (STOPS[i + 1] - STOPS[i])).coerceIn(0f, 1f))
    }

    companion object {
        val STOPS = floatArrayOf(0f, 0.35f, 0.7f, 1f)

        private fun of(key: String, label: String, vararg c: Long) =
            Palette(key, label, IntArray(c.size) { c[it].toInt() })

        fun all(context: Context) = listOf(
            of("vice", "Vice", 0xFFFFFFFF, 0xFFECDEFF, 0xFFD68CFF, 0xFFFF60B0),
            of("ocean", "Oceano", 0xFFFFFFFF, 0xFFD6F5FF, 0xFF78D6FF, 0xFF6A97FF),
            of("sunset", "Pôr do sol", 0xFFFFF8E6, 0xFFFFDDA6, 0xFFFFA070, 0xFFFF6390),
            of("white", "Branco", 0xFFFFFFFF, 0xFFFFFFFF, 0xFFF4F4F8, 0xFFE4E5EE),
            Palette(
                "phone", "Do wallpaper",
                intArrayOf(
                    Color.WHITE,
                    context.getColor(android.R.color.system_accent1_100),
                    context.getColor(android.R.color.system_accent1_300),
                    context.getColor(android.R.color.system_accent3_300),
                ),
            ),
        )

        fun find(context: Context, key: String?) = all(context).let { l -> l.find { it.key == key } ?: l[0] }
    }
}

/** Stroke weights the designs ask for. [dot] scales the colon to the weight. */
enum class Face(val weight: Int, val dot: Float) {
    Thin(200, 0.9f),
    Light(300, 1.15f),
    Text(400, 1.3f),
    Strong(500, 1.5f),
    Poster(700, 1f),
}

/** Fonts the person can pick. Bundled ones are under the SIL Open Font License; null is the phone's own. */
enum class Family(val label: String, private val file: String?) {
    Outfit("Moderna", "outfit.ttf"),
    Phone("Do celular", null),
    Shoulders("Cartaz", "bigshoulders.ttf"),
    Orbitron("Futurista", "orbitron.ttf"),
    Neon("Neon", "tiltneon.ttf"),
    Righteous("Retrô", "righteous.ttf"),
    Bodoni("Elegante", "bodoni.ttf"),
    Fredoka("Divertida", "fredoka.ttf"),
    Mono("Código", "mono.ttf"),
    Pixel("Pixel", "pixel.ttf"),
    Hand("À mão", "hand.ttf");

    private val cache = ConcurrentHashMap<Int, Typeface>()

    /** A font with fewer weights gives the nearest one it has. */
    fun typeface(context: Context, weight: Int): Typeface = cache.getOrPut(weight) {
        // "sec" is One UI Sans; a phone without it falls back to its default font.
        if (file == null) Typeface.create(Typeface.create("sec", Typeface.NORMAL), weight, false)
        else Typeface.Builder(context.assets, file).setFontVariationSettings("'wght' $weight").build()!!
    }

    companion object {
        fun find(key: String?) = entries.find { it.name == key }
    }
}

/**
 * The family of one widget. The designs are measured with Outfit: other families are scaled so their
 * digits are as tall as Outfit's, or smaller when they are wide, and every layout still fits.
 */
class Type(private val context: Context, private val family: Family) {
    private val scale: Float by lazy {
        val own = measure(family)
        val base = measure(Family.Outfit)
        min(base.first / own.first, 1.04f * base.second / own.second)
    }

    /** Height and mean width of the digits. */
    private fun measure(f: Family): Pair<Float, Float> {
        val p = Paint().apply { typeface = f.typeface(context, Face.Text.weight); textSize = 200f }
        val box = Rect().also { p.getTextBounds("0", 0, 1, it) }
        return box.height().toFloat() to p.measureText("0123456789")
    }

    fun paint(face: Face, size: Float) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        // Linear metrics: sizes are in dp on a scaled canvas, rounded advances would break the spacing.
        hinting = Paint.HINTING_OFF
        typeface = family.typeface(context, face.weight)
        fontFeatureSettings = "'lnum'"
        textSize = size * scale
    }
}

val SoftWhite = 0xE6FFFFFF.toInt()
val QuietWhite = 0xB3FFFFFF.toInt()
val FaintWhite = 0x4DFFFFFF

/** Text at [x],[baseline] in dp. [align] 0 left, 0.5 center, 1 right. Shrinks to [max] width. */
fun Canvas.label(
    type: Type, text: String, x: Float, baseline: Float, size: Float,
    face: Face = Face.Text, color: Int = SoftWhite, align: Float = 0f, max: Float = 1000f,
    spacing: Float = 0f, shader: ((Float, Float) -> Shader)? = null, plain: Boolean = false,
): Float {
    val p = type.paint(face, size)
    p.letterSpacing = spacing
    p.color = color
    val natural = p.measureText(text)
    if (natural > max) p.textSize *= max / natural
    val width = p.measureText(text)
    val left = x - width * align
    if (shader != null) p.shader = shader(left, width)
    if (!plain) p.setShadowLayer(Doc.SHADOW * 0.8f, 0f, 0.5f, 0x73000814)
    drawText(text, left, baseline, p)
    return width
}

fun Palette.vertical(top: Float, bottom: Float): Shader =
    LinearGradient(0f, top, 0f, bottom, ramp, Palette.STOPS, Shader.TileMode.CLAMP)

fun Palette.across(left: Float, right: Float): Shader =
    LinearGradient(left, 0f, right, 0f, vivid, null, Shader.TileMode.CLAMP)

fun stroke(width: Float, color: Int = Color.WHITE) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
    this.color = color
}

fun Int.alpha(a: Float) = ColorUtils.setAlphaComponent(this, (a * 255).toInt())

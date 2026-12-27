package com.greeac.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import androidx.compose.remote.core.RemoteContext
import androidx.compose.remote.core.operations.BitmapFontData
import androidx.compose.remote.core.operations.ConditionalOperations
import androidx.compose.remote.core.operations.RootContentBehavior
import androidx.compose.remote.core.operations.TextFromFloat
import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression as Op
import androidx.compose.remote.creation.CreationDisplayInfo
import androidx.compose.remote.creation.RemoteComposeWriterAndroid
import androidx.compose.remote.creation.profile.RcPlatformProfiles
import java.io.ByteArrayOutputStream
import kotlin.math.ceil

/**
 * One widget picture. Still parts are drawn once with a normal [Canvas] and stored as images; the
 * launcher evaluates the clock variables itself, so time moves without this app running.
 *
 * Coordinates are in dp. A [Float] returned by [calc] or taken from [HOUR], [MINUTE]... is a live
 * variable (a NaN-boxed id) and may only be passed on to writer calls, never used in arithmetic.
 */
class Doc(val context: Context, val w: Float, val h: Float, val palette: Palette, family: Family) {
    val type = Type(context, family)
    val density = context.resources.displayMetrics.density
    private val pw = (w * density).toInt()
    private val ph = (h * density).toInt()
    val rc = RcPlatformProfiles.WIDGETS_V6
        .create(CreationDisplayInfo(pw, ph, (density * 160).toInt()), null) as RemoteComposeWriterAndroid
    private val scratch = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
    private val images = HashMap<Any, Sprite?>()

    private class Sprite(val id: Int, val l: Float, val t: Float, val r: Float, val b: Float)

    init {
        rc.setRootContentBehavior(
            RootContentBehavior.NONE, RootContentBehavior.ALIGNMENT_CENTER,
            RootContentBehavior.SIZING_SCALE, RootContentBehavior.SCALE_FIT,
        )
    }

    fun px(dp: Float) = dp * density

    fun calc(vararg rpn: Float): Float = rc.floatExpression(*rpn)

    /** Ends a gradient stroke: back to flat fills. */
    fun plainPaint() {
        rc.painter.setShader(0).setStyle(Paint.Style.FILL).commit()
    }

    /** Draws a still layer. */
    fun still(draw: Canvas.() -> Unit) = put(render(draw))

    /** Draws the picture whose key equals the live [selector]; equal [content] is stored once. */
    fun <T : Any> pick(tag: String, selector: Float, options: Map<Int, T>, draw: Canvas.(T) -> Unit) {
        val sprites = options.mapValues { (_, v) -> images.getOrPut(tag to v) { render { draw(v) } } }
        for ((key, sprite) in sprites) whenLive(ConditionalOperations.TYPE_EQ, selector, key.toFloat()) { put(sprite) }
    }

    fun whenLive(type: Byte, a: Float, b: Float, content: () -> Unit) {
        rc.conditionalOperations(type, a, b)
        content()
        rc.endConditionalOperations()
    }

    private fun put(s: Sprite?) {
        if (s != null) rc.drawBitmap(s.id, s.l, s.t, s.r, s.b, null)
    }

    private fun render(draw: Canvas.() -> Unit): Sprite? {
        scratch.eraseColor(0)
        val canvas = Canvas(scratch)
        canvas.scale(this.density, this.density)
        canvas.draw()
        val px = IntArray(pw * ph)
        scratch.getPixels(px, 0, pw, 0, 0, pw, ph)
        var l = pw; var t = ph; var r = -1; var b = -1
        for (y in 0 until ph) for (x in 0 until pw) if (px[y * pw + x] ushr 24 > 1) {
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            b = y
        }
        if (r < 0) return null
        val cut = Bitmap.createBitmap(scratch, l, t, r - l + 1, b - t + 1)
        return Sprite(store(cut), l.toFloat(), t.toFloat(), r + 1f, b + 1f)
    }

    /** WebP keeps the document a fraction of its PNG size; it travels to the launcher on every update. */
    private fun store(image: Bitmap): Int {
        val out = ByteArrayOutputStream()
        image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, out)
        return rc.addBitmap(image.width, image.height, out.toByteArray())
    }

    /**
     * A set of digits 0-9 as pictures. [capHeight] and [pad] are in dp, [advance] in pixels.
     * [draw] paints one digit in pixels with its top left corner at the origin.
     */
    inner class Glyphs(val capHeight: Float, private val advance: FloatArray, pad: Float, draw: Canvas.(Int) -> Unit) {
        private val widths: Float
        private val font: Int

        init {
            val edge = ceil(px(pad)).toInt()
            font = rc.addBitmapFont(Array(10) { d ->
                val bw = ceil(advance[d]).toInt() + 2 * edge
                val bh = ceil(px(capHeight)).toInt() + 2 * edge
                val image = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.translate(edge.toFloat(), edge.toFloat())
                canvas.draw(d)
                val out = (-edge).toShort()
                BitmapFontData.Glyph("$d", store(image), out, out, out, out, bw.toShort(), bh.toShort())
            })
            widths = rc.addFloatArray(advance)
        }

        /** The two digits of the live number [value]. */
        fun pair(value: Float) = Number(value)

        inner class Number(value: Float) {
            private val tens = calc(value, 10f, Op.DIV, Op.FLOOR)
            private val ones = calc(value, 10f, Op.MOD)
            private val tensWidth = calc(widths, tens, Op.A_DEREF)
            val width = calc(tensWidth, widths, ones, Op.A_DEREF, Op.ADD)
            private val tensText = rc.createTextFromFloat(tens, 1, 0, TextFromFloat.PAD_PRE_ZERO)
            private val onesText = rc.createTextFromFloat(ones, 1, 0, TextFromFloat.PAD_PRE_ZERO)

            /** [x] in pixels, live or fixed; [top] of the digits in dp. */
            fun draw(x: Float, top: Float) {
                val second = calc(x, tensWidth, Op.ADD)
                rc.drawBitmapFontTextRun(tensText, font, 0, -1, x, px(top), 0f)
                rc.drawBitmapFontTextRun(onesText, font, 0, -1, second, px(top), 0f)
            }
        }
    }

    /**
     * Writes the one of [options] that the live [selector] points at, [x] and [baseline] in dp.
     * Only the letters in use are stored, each shaded by [shader] at its place on the page.
     */
    fun written(options: List<String>, selector: Float, face: Face, size: Float, x: Float, baseline: Float, shader: Shader) {
        val paint = type.paint(face, size)
        val shade = Paint(paint).apply {
            color = SHADOW_COLOR
            setShadowLayer(SHADOW, 0f, 0.5f, SHADOW_COLOR)
        }
        paint.shader = shader
        val edge = ceil(px(SHADOW * 1.6f)).toInt()
        val rise = size * 1.05f
        val bh = ceil(px(size * 1.35f)).toInt() + 2 * edge
        val out = (-edge).toShort()
        val font = rc.addBitmapFont(options.flatMap { it.toList() }.distinct().map { c ->
            val bw = ceil(px(paint.measureText("$c"))).toInt()
            if (c == ' ') return@map BitmapFontData.Glyph(" ", -1, 0, 0, bw.toShort(), 0, 0, 0)
            val image = Bitmap.createBitmap(bw + 2 * edge, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.translate(edge.toFloat(), edge.toFloat())
            canvas.scale(density, density)
            canvas.translate(0f, rise - baseline)
            canvas.drawText("$c", 0f, baseline, shade)
            canvas.drawText("$c", 0f, baseline, paint)
            BitmapFontData.Glyph("$c", store(image), out, out, out, out, image.width.toShort(), bh.toShort())
        }.toTypedArray())
        val text = rc.textLookup(rc.addStringList(*options.toTypedArray()), selector)
        rc.drawBitmapFontTextRun(text, font, 0, -1, px(x), px(baseline - rise), 0f)
    }

    /** Digits of a typeface with a gradient baked in, or in one flat [ink]. [size] is in dp. */
    fun digits(face: Face, size: Float, colors: IntArray, stops: FloatArray?, ink: Int? = null): Glyphs {
        val paint = type.paint(face, px(size))
        val box = Rect().also { paint.getTextBounds("0", 0, 1, it) }
        val baseline = -box.top.toFloat()
        val advance = FloatArray(10) { paint.measureText("$it") }
        if (ink != null) {
            paint.color = ink
            return Glyphs(box.height() / density, advance, 2f) { drawText("$it", 0f, baseline, paint) }
        }
        paint.shader = LinearGradient(0f, 0f, 0f, box.height().toFloat(), colors, stops, Shader.TileMode.CLAMP)
        // With a shader the shadow layer glows in the text's own colors; the dark one is separate.
        paint.setShadowLayer(px(SHADOW), 0f, 0f, SHADOW_COLOR)
        val shade = Paint(paint).apply {
            shader = null
            color = SHADOW_COLOR
            setShadowLayer(px(SHADOW), 0f, px(0.5f), SHADOW_COLOR)
        }
        return Glyphs(box.height() / density, advance, SHADOW * 1.6f) {
            drawText("$it", 0f, baseline, shade)
            drawText("$it", 0f, baseline, paint)
        }
    }

    /**
     * Places HH:MM on one line, measured with [shape]: [anchor] is 0 for left, 0.5 for centered,
     * 1 for right, at [x] dp. The width changes with the digits. [colon] is the live middle of the [gap].
     */
    inner class Row(shape: Glyphs, gap: Float, x: Float, anchor: Float) {
        private val hours = hour()
        private val hh = shape.pair(hours).width
        private val mm = shape.pair(MINUTE).width
        private val left = calc(px(x), calc(hh, mm, Op.ADD, px(gap), Op.ADD), anchor, Op.MUL, Op.SUB)
        private val right = calc(left, hh, Op.ADD, px(gap), Op.ADD)
        val colon = calc(left, hh, Op.ADD, px(gap) / 2, Op.ADD)

        fun draw(glyphs: Glyphs, top: Float) {
            glyphs.pair(hours).draw(left, top)
            glyphs.pair(MINUTE).draw(right, top)
        }
    }

    fun clock(face: Face, size: Float, x: Float, top: Float, anchor: Float, ink: Int? = null) {
        val digits = digits(face, size, palette.ramp, Palette.STOPS, ink)
        val row = Row(digits, size * 0.30f, x, anchor)
        // Digits that came out shorter keep the middle of the line.
        val lift = top + (size * 0.70f - digits.capHeight) / 2
        row.draw(digits, lift)
        val r = size * 0.035f * face.dot
        for (part in listOf(0.30f, 0.78f)) {
            rc.painter.setStyle(Paint.Style.FILL).setAntiAlias(true).setColor(ink ?: palette.at(part)).commit()
            rc.drawCircle(row.colon, px(lift + digits.capHeight * part), px(r))
        }
    }

    /** Hour as the phone shows it (24 h, or 12 h when the person set that). */
    fun hour(): Float =
        if (android.text.format.DateFormat.is24HourFormat(context)) HOUR
        else calc(HOUR, 11f, Op.ADD, 12f, Op.MOD, 1f, Op.ADD)

    val MINUTE: Float by lazy { calc(DAY_MINUTE, 60f, Op.MOD) }

    fun tap(id: Int, label: String, l: Float, t: Float, r: Float, b: Float) =
        rc.addClickArea(id, label, px(l), px(t), px(r), px(b), null)

    fun bytes(): ByteArray = rc.encodeToByteArray()

    companion object {
        // Variables only so the development gallery can show another time of day.
        var HOUR = RemoteContext.FLOAT_TIME_IN_HR
        var DAY_MINUTE = RemoteContext.FLOAT_TIME_IN_MIN
        val SECOND = RemoteContext.FLOAT_TIME_IN_SEC
        val DAY = RemoteContext.FLOAT_DAY_OF_MONTH
        const val SHADOW = 6f
        val SHADOW_COLOR = 0x80000814.toInt()
    }
}

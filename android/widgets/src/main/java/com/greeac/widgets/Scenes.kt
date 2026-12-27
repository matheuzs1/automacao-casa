package com.greeac.widgets

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.remote.core.operations.ConditionalOperations
import androidx.core.graphics.ColorUtils
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression as Op

// Designs where something from outside the phone carries the data. Nothing here reads the seconds:
// each one is redrawn once a minute, and only while it is on screen.

private val Ink = 0xFF0C0820.toInt()

private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

private fun blur(p: Paint, r: Float) = p.apply { maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL) }

/** Dark halo under thin light lines, for bright wallpapers. */
private fun under(width: Float) = blur(stroke(width + 2.5f, Doc.SHADOW_COLOR), 3f)

/** Closed or open smooth curve through [p] (x, y pairs). */
private fun smooth(p: List<Pair<Float, Float>>, closed: Boolean): Path {
    val n = p.size
    fun at(i: Int) = if (closed) p[(i + n) % n] else p[i.coerceIn(0, n - 1)]
    return Path().apply {
        moveTo(p[0].first, p[0].second)
        for (i in 0 until if (closed) n else n - 1) {
            val (a, b, c, d) = listOf(at(i - 1), at(i), at(i + 1), at(i + 2))
            cubicTo(
                b.first + (c.first - a.first) / 6, b.second + (c.second - a.second) / 6,
                c.first - (d.first - b.first) / 6, c.second - (d.second - b.second) / 6, c.first, c.second,
            )
        }
        if (closed) close()
    }
}

/** A point that moves through [points] (dp) as the live [index] goes from 0 to their last index. */
private fun Doc.follow(points: List<Pair<Float, Float>>, index: Float): Pair<Float, Float> {
    val i = calc(index, Op.FLOOR)
    val next = calc(i, 1f, Op.ADD, (points.size - 1).toFloat(), Op.MIN)
    fun axis(values: FloatArray): Float {
        val list = rc.addFloatArray(values)
        val a = calc(list, i, Op.A_DEREF)
        val b = calc(list, next, Op.A_DEREF)
        return calc(a, b, a, Op.SUB, index, i, Op.SUB, Op.MUL, Op.ADD)
    }
    return axis(FloatArray(points.size) { px(points[it].first) }) to axis(FloatArray(points.size) { px(points[it].second) })
}

private fun Doc.pathId(path: Path): Int =
    rc.addPathData(Path(path).apply { transform(Matrix().apply { setScale(density, density) }) })

/** Paints the part of [path] from its start to the live fraction [until]. */
private fun Doc.trail(path: Path, width: Float, until: Float, from: Float, to: Float) {
    val id = pathId(path)
    rc.painter.setAntiAlias(true).setStyle(Paint.Style.STROKE).setStrokeCap(Paint.Cap.ROUND).setStrokeJoin(Paint.Join.ROUND)
        .setStrokeWidth(px(width)).setLinearGradient(px(from), 0f, px(to), 0f, palette.vivid, null, Shader.TileMode.CLAMP).commit()
    rc.drawTweenPath(id, id, 0f, 0f, until)
    plainPaint()
}

private fun Doc.footer(f: Forecast?, y: Float, size: Float = 13.5f) {
    date("foot") { label(type, it.text("EEEE, d 'de' MMMM"), 14f, y, size, max = w * 0.62f) }
    weather("foot", f) { reading(this@footer, it, w - 14f, y, size * 1.15f, 1f, Face.Text) }
}

/** The day is one lap. The lit asphalt is behind you, the dot is now. */
internal fun Doc.circuit(f: Forecast?) {
    val shape = listOf(
        .30f to .93f, .55f to .94f, .80f to .91f, .94f to .82f, .955f to .64f, .87f to .52f, .89f to .37f, .965f to .22f,
        .90f to .08f, .75f to .07f, .66f to .18f, .56f to .20f, .46f to .10f, .30f to .06f, .14f to .10f, .045f to .24f,
        .055f to .42f, .135f to .54f, .075f to .68f, .06f to .84f, .15f to .93f,
    ).map { (x, y) -> x * w to y * h }
    val track = smooth(shape, closed = true)
    val measure = PathMeasure(track, false)
    val length = measure.length
    val p = FloatArray(2)
    val tan = FloatArray(2)
    fun spot(t: Float): Pair<Float, Float> {
        measure.getPosTan((length * t).coerceAtMost(length), p, tan)
        return p[0] to p[1]
    }
    still {
        drawPath(track, blur(stroke(13f, 0x66000814), 3f))
        drawPath(track, stroke(10f, 0x8A0C0820.toInt()))
        // Edge lines: a light band with the asphalt painted back over its middle.
        val edge = Path()
        stroke(9.6f).getFillPath(track, edge)
        drawPath(edge, stroke(0.9f, 0x59FFFFFF))
        // Four quarters of the day, with the start line as a checkered flag.
        for (q in 0..3) {
            val (x, y) = spot(q / 4f)
            val nx = -tan[1]
            val ny = tan[0]
            if (q == 0) for (row in 0..1) for (i in 0..4) {
                val off = -4.8f + i * 1.92f + 0.96f
                drawRect(
                    RectF(-1f, -1f, 1f, 1f).apply { offset(x + nx * off + tan[0] * row * 2f, y + ny * off + tan[1] * row * 2f) },
                    fill(if ((i + row) % 2 == 0) Color.WHITE else Ink),
                )
            } else drawLine(x - nx * 5, y - ny * 5, x + nx * 5, y + ny * 5, stroke(1.6f, QuietWhite))
        }
    }
    val lap = calc(Doc.DAY_MINUTE, 1440f, Op.DIV)
    trail(track, 3.2f, lap, 0f, w)
    val (x, y) = follow((0..288).map { spot(it / 288f) }, calc(Doc.DAY_MINUTE, 5f, Op.DIV))
    at(x, y, 18f) { still { translate(18f, 18f); glowDot(4.4f, palette.accent) } }

    val size = min(h * 0.32f, w * 0.165f)
    val low = h < 140f // no room for both lines: the weather takes the place of the lap count
    val top = h * if (low) 0.32f else 0.36f
    clock(Face.Light, size, w * 0.47f, top, 0.5f)
    if (!low) date("lap") {
        label(type, "volta ${it.dayOfYear} de ${it.lengthOfYear()}", w * 0.47f, top + size * 0.7f + 18f, 13f, align = 0.5f)
    }
    weather("now", f) { reading(this@circuit, it, w * 0.47f, if (low) top + size * 0.7f + 22f else top - 11f, 15f, 0.5f, Face.Text) }
    tap(R.id.tap_weather, "Clima", 0f, 0f, w, top - 5f)
    tap(R.id.tap_clock, "Relógio", 0f, top - 5f, w, top + size * 0.7f + 4f)
    tap(R.id.tap_date, "Calendário", 0f, top + size * 0.7f + 4f, w, h)
}

/** A skyline of 24 towers as tall as each hour is warm. Windows light up as the day goes by. */
internal fun Doc.city(f: Forecast?) {
    val sky = header(f, 0.8f)
    val temps = f?.hoursOf(LocalDate.now())?.map { it.temp }.orEmpty()
    if (temps.size != 24) return
    val ground = h - 17f
    val left = 10f
    val step = (w - 20f) / 24
    val lo = temps.min()
    val span = (temps.max() - lo).coerceAtLeast(4f)
    val room = ground - sky - 8f
    val random = Random(7)
    val extra = FloatArray(24) { random.nextFloat() }
    val tops = FloatArray(24) { ground - room * (0.26f + 0.60f * (temps[it] - lo) / span + 0.14f * extra[it]) }
    fun tower(i: Int) = RectF(left + i * step + 0.5f, tops[i], left + (i + 1) * step - 0.5f, ground)
    fun outline(i: Int): Path {
        val b = tower(i)
        return Path().apply {
            moveTo(b.left, ground)
            when (i % 5) {
                1 -> { lineTo(b.left, b.top + 4f); lineTo(b.right, b.top) } // slanted roof
                3 -> { lineTo(b.left, b.top + 5f); lineTo(b.left + 3f, b.top + 5f); lineTo(b.left + 3f, b.top); lineTo(b.right - 3f, b.top); lineTo(b.right - 3f, b.top + 5f); lineTo(b.right, b.top + 5f) }
                else -> { lineTo(b.left, b.top); lineTo(b.right, b.top) }
            }
            lineTo(b.right, ground)
            close()
        }
    }
    fun Canvas.windows(lit: Boolean) {
        val pattern = Random(21)
        for (i in 0..23) {
            val b = tower(i)
            val cols = 3
            val cell = b.width() / cols
            var y = b.top + 4f
            while (y < ground - 3f) {
                for (c in 0 until cols) {
                    val on = pattern.nextFloat() < 0.66f
                    if (on || !lit) {
                        val t = ((y - sky) / (ground - sky)).coerceIn(0f, 1f)
                        val color = if (lit) palette.at(0.15f + 0.85f * t) else 0x21FFFFFF
                        drawRect(b.left + c * cell + cell * 0.22f, y, b.left + (c + 1) * cell - cell * 0.22f, y + 2.5f, fill(color))
                    }
                }
                y += 5f
            }
        }
    }
    still {
        for (i in 0..23) {
            val b = tower(i)
            val body = outline(i)
            drawPath(body, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, b.top, 0f, ground, 0xA6100A2C.toInt(), 0x59100A2C, Shader.TileMode.CLAMP)
            })
            drawPath(body, stroke(0.8f, 0x4DFFFFFF))
            if (i % 5 == 2) drawLine(b.centerX(), b.top, b.centerX(), b.top - 8f, stroke(0.9f, 0x80FFFFFF.toInt()))
        }
        windows(lit = false)
        drawLine(left, ground, w - left, ground, stroke(1f, 0x80FFFFFF.toInt()))
        for (hour in 0..24 step 6) label(type, "${hour}h", left + (w - 20f) * hour / 24, h - 3f, 11f, color = QuietWhite, align = hour / 24f)
    }
    rc.save()
    rc.clipRect(0f, 0f, calc(Doc.DAY_MINUTE, px(step) / 60, Op.MUL, px(left), Op.ADD), px(h))
    still {
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, sky, 0f, ground, palette.glow.alpha(0f), palette.accent.alpha(0.42f), Shader.TileMode.CLAMP)
        }
        for (i in 0..23) drawPath(outline(i), halo)
        windows(lit = true)
    }
    rc.restore()
    // A beacon on the roof of this hour.
    val roofs = (0..23).map { tower(it).centerX() to tops[it] - 5f }
    val (x, y) = follow(roofs, Doc.HOUR)
    at(x, y, 12f) { still { translate(12f, 12f); glowDot(2.8f, palette.accent) } }
}

/** Digits drawn as constellations. */
internal fun Doc.stars(f: Forecast?) {
    // Star positions on a 4 x 6 grid, joined in order; a break starts a new line.
    val figures = listOf(
        listOf(listOf(1.2f to 0f, 3.1f to .3f, 3.9f to 2.6f, 3.3f to 5.2f, 1.7f to 6f, .2f to 4.4f, .1f to 1.7f, 1.2f to 0f)),
        listOf(listOf(.8f to 1.3f, 2.2f to 0f, 2.3f to 2.9f, 2.1f to 6f), listOf(.9f to 5.9f, 2.1f to 6f, 3.4f to 5.8f)),
        listOf(listOf(.2f to 1.4f, 1.6f to 0f, 3.5f to .8f, 3.4f to 2.4f, 1.6f to 4.2f, .1f to 5.9f, 2.1f to 5.7f, 3.9f to 6f)),
        listOf(listOf(.3f to .5f, 2.1f to 0f, 3.6f to 1.2f, 1.8f to 2.8f, 3.9f to 4.3f, 2.3f to 6f, .1f to 5.2f)),
        listOf(listOf(2.9f to 6f, 2.8f to 3.9f, 2.7f to 0f, .1f to 3.9f, 2.8f to 3.9f, 4f to 4f)),
        listOf(listOf(3.7f to .1f, .7f to 0f, .4f to 2.5f, 2.4f to 2.2f, 3.9f to 3.9f, 2.6f to 5.9f, .2f to 5.4f)),
        listOf(listOf(3.2f to .1f, 1.1f to 1.6f, .1f to 4.1f, 1.6f to 6f, 3.6f to 5.2f, 3.5f to 3.3f, 1.9f to 2.7f, .1f to 4.1f)),
        listOf(listOf(.1f to .3f, 2.2f to 0f, 3.9f to .2f, 2.7f to 2.6f, 1.5f to 6f)),
        listOf(listOf(2f to 2.7f, .5f to 1.3f, 2.1f to 0f, 3.5f to 1.2f, 2f to 2.7f, .1f to 4.4f, 2f to 6f, 3.9f to 4.5f, 2f to 2.7f)),
        listOf(listOf(3.8f to 1.9f, 2.3f to 3.3f, .5f to 2.5f, .4f to .8f, 2.3f to 0f, 3.8f to 1.9f, 3.1f to 4.2f, 1.1f to 6f)),
    )
    val cap = min(h * 0.56f, w * 0.24f)
    val unit = cap / 6
    val digits = Glyphs(cap, FloatArray(10) { px(unit * 5.5f) }, 9f) { d ->
        scale(this@stars.density, this@stars.density)
        translate(unit * 0.75f, 0f)
        val shade = palette.vertical(0f, cap)
        val lines = Path()
        for (part in figures[d]) part.forEachIndexed { i, (x, y) -> if (i == 0) lines.moveTo(x * unit, y * unit) else lines.lineTo(x * unit, y * unit) }
        drawPath(lines, under(1f))
        drawPath(lines, stroke(1.5f).apply { shader = shade })
        val seen = HashSet<Pair<Float, Float>>()
        figures[d].flatten().forEachIndexed { i, star ->
            if (seen.add(star)) {
                save()
                translate(star.first * unit, star.second * unit)
                glowDot(floatArrayOf(3.1f, 2.1f, 2.6f)[(i + d) % 3], palette.at(0.35f + 0.65f * star.second / 6))
                restore()
            }
        }
    }
    still {
        val random = Random(11)
        repeat((w * h / 900).toInt()) {
            val r = 0.4f + random.nextFloat() * 0.8f
            drawCircle(random.nextFloat() * w, random.nextFloat() * h, r, fill(Color.WHITE.alpha(0.18f + random.nextFloat() * 0.5f)))
        }
    }
    val top = (h - cap - 26f) / 2
    val row = Row(digits, unit * 2.6f, w / 2, 0.5f)
    row.draw(digits, top)
    for (part in listOf(0.32f, 0.72f)) at(row.colon, px(top + cap * part), 9f) {
        still { translate(9f, 9f); glowDot(1.9f, palette.at(part)) }
    }
    val y = top + cap + 27f
    date("date") { label(type, it.text("EEEE, d 'de' MMMM"), w / 2 - 6f, y, 13.5f, align = 0.62f) }
    weather("now", f) { reading(this@stars, it, w * 0.74f, y, 15f, 0f, Face.Text) }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, y - 15f)
    tap(R.id.tap_date, "Calendário", 0f, y - 15f, w * 0.7f, h)
    tap(R.id.tap_weather, "Clima", w * 0.7f, y - 15f, w, h)
}

/** Hollow digits that fill with water as the hour passes. */
internal fun Doc.tide(@Suppress("UNUSED_PARAMETER") f: Forecast?) {
    val probe = type.paint(Face.Strong, 100f)
    val tall = android.graphics.Rect().also { probe.getTextBounds("0", 0, 1, it) }.height() / 100f
    val size = min((h - 22f) / tall, (w - 20f) / ((0..9).maxOf { probe.measureText("$it") } * 4 / 100 + 0.30f))
    val paint = type.paint(Face.Strong, px(size))
    val box = android.graphics.Rect().also { paint.getTextBounds("0", 0, 1, it) }
    val cap = box.height() / density
    val advance = FloatArray(10) { paint.measureText("$it") }
    // The digits of a variable font are built from overlapping parts; merge them into one outline.
    fun outline(d: Int) = Path().also {
        paint.getTextPath("$d", 0, 1, 0f, -box.top.toFloat(), it)
        it.op(it, Path.Op.UNION)
    }
    val empty = Glyphs(cap, advance, 8f) { d ->
        val shape = outline(d)
        val p = Paint(paint).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        p.strokeWidth = px(3.5f)
        p.color = Doc.SHADOW_COLOR
        p.maskFilter = BlurMaskFilter(px(3f), BlurMaskFilter.Blur.NORMAL)
        drawPath(shape, p)
        p.maskFilter = null
        p.strokeWidth = px(1.5f)
        p.color = 0xD9FFFFFF.toInt()
        drawPath(shape, p)
    }
    val water = Glyphs(cap, advance, 8f) { d ->
        val p = Paint(paint)
        p.shader = LinearGradient(0f, 0f, 0f, px(cap), palette.vivid, null, Shader.TileMode.CLAMP)
        drawText("$d", 0f, -box.top.toFloat(), p)
    }
    val top = (h - cap) / 2
    val row = Row(empty, size * 0.30f, w / 2, 0.5f)
    val level = calc(px(top + cap), MINUTE, px(cap) / 60, Op.MUL, Op.SUB)
    // The swell shifts a little every minute.
    val drift = calc(Doc.DAY_MINUTE, 7f, Op.MUL, 60f, Op.MOD, -density, Op.MUL)
    fun swell(height: Float, phase: Float) = pathId(Path().apply {
        moveTo(-10f, h * 2)
        var x = -10f
        while (x <= w + 70f) {
            lineTo(x, height * sin((x + phase) * 2 * PI.toFloat() / 60f))
            x += 3f
        }
        lineTo(x, h * 2)
        close()
    })
    fun pour(path: Int, lift: Float) {
        val y = calc(level, px(lift), Op.SUB)
        rc.save()
        rc.translate(drift, y)
        rc.addClipPath(path)
        rc.translate(calc(drift, -1f, Op.MUL), calc(y, -1f, Op.MUL))
        row.draw(water, top)
        rc.restore()
    }
    pour(swell(2.6f, 0f), 0f)
    row.draw(empty, top)
    rc.painter.setAntiAlias(true).setColor(Color.WHITE).commit()
    for (part in listOf(0.30f, 0.76f)) rc.drawCircle(row.colon, px(top + cap * part), px(size * 0.05f))
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, h)
}

/** 24 petals around the clock, each as long as its hour is warm. Midnight is at the bottom. */
internal fun Doc.flower(f: Forecast?) {
    val cx = w / 2
    val cy = h / 2
    val r = min(w, h) / 2 - 4f
    val inner = r * 0.56f
    val hours = f?.hoursOf(LocalDate.now()).orEmpty()
    val lo = hours.minOfOrNull { it.temp } ?: 0f
    val span = ((hours.maxOfOrNull { it.temp } ?: 1f) - lo).coerceAtLeast(4f)
    fun warmth(i: Int) = if (hours.size == 24) (hours[i].temp - lo) / span else 0.5f
    fun Canvas.petal(i: Int, p: Paint) {
        save()
        rotate(i * 15f + 180f + 7.5f, cx, cy)
        val tip = inner + (r - inner) * (0.30f + 0.70f * warmth(i))
        val half = inner * 0.115f
        drawPath(Path().apply {
            moveTo(cx, cy - inner)
            cubicTo(cx - half * 1.2f, cy - inner - (tip - inner) * 0.35f, cx - half * 1.5f, cy - tip, cx, cy - tip)
            cubicTo(cx + half * 1.5f, cy - tip, cx + half * 1.2f, cy - inner - (tip - inner) * 0.35f, cx, cy - inner)
            close()
        }, p)
        restore()
    }
    still {
        for (i in 0..23) {
            petal(i, blur(fill(0x4D000814), 3f))
            petal(i, fill(0x38FFFFFF))
        }
    }
    for (i in 0..23) whenLive(ConditionalOperations.TYPE_GTE, Doc.HOUR, i.toFloat()) {
        still {
            val color = palette.at(0.15f + 0.85f * warmth(i))
            petal(i, blur(fill(color.alpha(0.40f)), 4f))
            petal(i, fill(color))
        }
    }
    val angle = calc(Doc.DAY_MINUTE, PI.toFloat() / 720, Op.MUL)
    val orbit = px(inner - 5f)
    at(calc(px(cx), angle, Op.SIN, orbit, Op.MUL, Op.SUB), calc(px(cy), angle, Op.COS, orbit, Op.MUL, Op.ADD), 10f) {
        still { translate(10f, 10f); glowDot(2.2f, palette.accent) }
    }
    val size = r * 0.36f
    clock(Face.Text, size, cx, cy - size * 0.35f, 0.5f)
    date("date") { label(type, "${it.weekdayName().take(3)} ${it.dayOfMonth}", cx, cy - size * 0.35f - r * 0.10f, r * 0.125f, align = 0.5f) }
    weather("now", f) { reading(this@flower, it, cx, cy + size * 0.35f + r * 0.20f, r * 0.155f, 0.5f, Face.Text) }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, cy + size * 0.4f)
    tap(R.id.tap_weather, "Clima", 0f, cy + size * 0.4f, w, h)
}

/** The week's highs and lows as one ribbon of light. */
internal fun Doc.aurora(f: Forecast?) {
    val today = LocalDate.now()
    val days = f?.daysFrom(today)?.take(7).orEmpty()
    if (days.size < 3) return
    val step = (w - 16f) / days.size
    fun x(i: Int) = 8f + step * (i + 0.5f)
    val hottest = days.maxOf { it.max }
    val coldest = days.minOf { it.min }
    val low = h < 140f // no room for the chance of rain
    val top = if (low) 48f else 60f
    val bottom = h - if (low) 36f else 44f
    fun y(t: Int) = bottom - (bottom - top) * (t - coldest) / (hottest - coldest).coerceAtLeast(4)
    fun curve(at: Float, of: (DayInfo) -> Int): Float {
        val p = ((at - x(0)) / step).coerceIn(0f, days.size - 1f)
        val i = p.toInt().coerceAtMost(days.size - 2)
        val t = (1 - cos((p - i) * PI.toFloat())) / 2
        return y(of(days[i])) * (1 - t) + y(of(days[i + 1])) * t
    }
    still {
        // One ray per dp, from the day's high down past its low, stronger and weaker in slow waves.
        val sheet = saveLayer(0f, 0f, w, h, null)
        val ray = Paint()
        val crest = Path()
        var at = 0f
        while (at < w) {
            val a = curve(at) { it.max }
            val b = curve(at) { it.min }
            val wave = 0.5f + 0.22f * sin(at * 0.31f) + 0.17f * sin(at * 0.83f + 1f) + 0.11f * sin(at * 1.9f + 2f)
            ray.shader = LinearGradient(
                0f, a, 0f, b, intArrayOf(palette.accent.alpha(0.35f + 0.5f * wave), palette.glow.alpha(0.18f + 0.45f * wave), palette.at(0.4f).alpha(0.03f)),
                null, Shader.TileMode.CLAMP,
            )
            drawRect(at, a, at + 1f, b, ray)
            if (at == 0f) crest.moveTo(at, a) else crest.lineTo(at, a)
            at += 1f
        }
        drawPath(crest, blur(stroke(5f, palette.accent.alpha(0.6f)), 5f))
        drawPath(crest, stroke(2f).apply { shader = palette.across(0f, w) })
        drawRect(0f, 0f, w, h, Paint().apply {
            shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0, Ink, Ink, 0), floatArrayOf(0f, 0.09f, 0.91f, 1f), Shader.TileMode.CLAMP)
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        })
        restoreToCount(sheet)
        days.forEachIndexed { i, d ->
            val now = i == 0
            skyIcon(d.sky, true, x(i), 14f, 21f, palette)
            if (d.rain >= 30 && !low) label(type, "${d.rain}%", x(i), 36f, 10.5f, color = palette.at(0.4f), align = 0.5f)
            label(type, "${d.max}°", x(i), y(d.max) - 7f, 14f, Face.Strong, Color.WHITE, 0.5f)
            label(type, "${d.min}°", x(i), y(d.min) + 15f, 12f, color = QuietWhite, align = 0.5f)
            label(
                type, if (now) "hoje" else d.date.weekdayName().take(3), x(i), h - 5f, 12.5f,
                if (now) Face.Strong else Face.Text, if (now) Color.WHITE else QuietWhite, 0.5f,
            )
        }
    }
    tap(R.id.tap_weather, "Clima", 0f, 0f, w, h)
}

/** Side A plays from midnight to noon, side B from noon on. The needle is now. */
internal fun Doc.vinyl(@Suppress("UNUSED_PARAMETER") f: Forecast?) {
    val s = min(w, h)
    val r = s * 0.45f
    val cx = w / 2 - s * 0.03f
    val cy = h / 2 + s * 0.02f
    val hub = r * 0.50f
    val outer = r * 0.94f
    still {
        drawCircle(cx, cy, r, blur(fill(0x66000814), 5f))
        drawCircle(cx, cy, r, fill(0xB80B0816.toInt()))
        val groove = stroke(0.6f)
        var g = hub + 3f
        var i = 0
        while (g < outer) {
            groove.color = Color.WHITE.alpha(if (i % 7 == 6) 0.02f else 0.10f + 0.05f * (i % 3))
            drawCircle(cx, cy, g, groove)
            g += 1.9f
            i++
        }
        // Two soft reflections across the grooves.
        for (a in listOf(-62f, 118f)) drawArc(
            RectF(cx - r, cy - r, cx + r, cy + r), a, 34f, true,
            blur(Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE.alpha(0.13f) }, 7f),
        )
        drawCircle(cx, cy, r, stroke(1f, 0x66FFFFFF))
        drawCircle(cx, cy, hub, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, cy - hub, 0f, cy + hub, intArrayOf(palette.at(0.25f), palette.at(0.65f), palette.at(1f)), null, Shader.TileMode.CLAMP)
        })
        drawCircle(cx, cy, hub - 2.5f, stroke(0.7f, Ink.alpha(0.35f)))
    }
    val size = hub * 0.66f
    clock(Face.Strong, size, cx, cy - size * 0.35f, 0.5f, ink = Ink)
    val side = calc(Doc.DAY_MINUTE, 720f, Op.DIV, Op.FLOOR)
    pick("side", side, mapOf(0 to "LADO A", 1 to "LADO B")) {
        label(type, it, cx, cy - size * 0.35f - hub * 0.17f, hub * 0.17f, Face.Strong, Ink, 0.5f, spacing = 0.12f, plain = true)
    }
    date("date") {
        label(type, "${it.weekdayName().take(3)} ${it.dayOfMonth}", cx, cy + size * 0.35f + hub * 0.34f, hub * 0.20f, Face.Strong, Ink, 0.5f, plain = true)
    }
    // Tonearm: the angle at the pivot that puts the needle at a distance d from the center.
    val px0 = cx + r * 1.06f
    val py0 = cy - r * 0.88f
    val reach = r * 1.24f
    val away = sqrt((px0 - cx) * (px0 - cx) + (py0 - cy) * (py0 - cy))
    val toCenter = Math.toDegrees(kotlin.math.atan2(cy - py0, cx - px0).toDouble()).toFloat()
    fun angle(d: Float) = toCenter - Math.toDegrees(
        kotlin.math.acos((away * away + reach * reach - d * d) / (2 * away * reach)).toDouble(),
    ).toFloat()
    val start = angle(outer)
    val end = angle(hub + 5f)
    val turn = calc(Doc.DAY_MINUTE, 720f, Op.MOD, (end - start) / 720f, Op.MUL)
    rc.save()
    rc.rotate(turn, px(px0), px(py0))
    still {
        // Drawn at the first groove; the live rotation carries it inwards.
        rotate(start, px0, py0)
        val arm = Path().apply { moveTo(px0, py0); lineTo(px0 + reach * 0.84f, py0); lineTo(px0 + reach, py0) }
        drawPath(arm, under(2.4f))
        drawPath(arm, stroke(2.2f, 0xFFE9E6F2.toInt()))
        drawLine(px0 + reach * 0.88f, py0, px0 + reach, py0, stroke(5f).apply { shader = LinearGradient(px0 + reach * 0.86f, 0f, px0 + reach, 0f, palette.glow, palette.accent, Shader.TileMode.CLAMP) })
        drawCircle(px0, py0, 6f, fill(0xFFE9E6F2.toInt()))
        drawCircle(px0, py0, 2.6f, fill(Ink))
    }
    rc.restore()
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, h)
}

/** Tonight's real moon. */
internal fun Doc.moon(f: Forecast?) {
    // Days since a known new moon (6 January 2000, 18:14 UTC), in cycles.
    val phases = nextDays().mapValues { (_, d) ->
        val days = (d.atTime(21, 0).toEpochSecond(ZoneOffset.UTC) + 3 * 3600 - 947182440L) / 86400.0
        (days / 29.530588853).let { it - floor(it) }.toFloat()
    }
    val south = Weather.city(context).lat < 0
    val cx = w / 2
    val size = min(h * 0.20f, w * 0.22f)
    val r = min(w * 0.40f, (h - size * 0.7f - 43f) / 2)
    val cy = r + 5f
    pick("moon", Doc.DAY, phases) { phase ->
        val disc = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        drawCircle(cx, cy, r, blur(fill(palette.glow.alpha(0.35f)), 8f))
        drawPath(disc, fill(0x8C0E0A24.toInt()))
        drawPath(disc, stroke(0.8f, 0x59FFFFFF))
        // Bright half plus or minus the ellipse of the terminator.
        val waxing = phase < 0.5f
        val k = cos(2 * PI * phase).toFloat()
        val lit = Path().apply {
            arcTo(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 180f)
            val half = abs(k) * r
            arcTo(RectF(cx - half, cy - r, cx + half, cy + r), 90f, if (k > 0) -180f else 180f)
            close()
        }
        save()
        // Waxing moons are lit on the right in the north and on the left in the south.
        if (waxing == south) scale(-1f, 1f, cx, cy)
        clipPath(lit)
        drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, cy - r, 0f, cy + r, intArrayOf(Color.WHITE, palette.at(0.2f), palette.at(0.65f)), null, Shader.TileMode.CLAMP)
        })
        val random = Random(3)
        for ((x, y, size1) in listOf(Triple(-.35f, -.38f, .30f), Triple(.12f, -.30f, .22f), Triple(.42f, -.05f, .20f), Triple(-.50f, .05f, .24f), Triple(-.12f, .12f, .17f), Triple(.20f, .45f, .16f))) {
            drawCircle(cx + x * r, cy + y * r, size1 * r, blur(fill(palette.at(0.6f).alpha(0.34f)), r * 0.05f))
        }
        repeat(9) {
            val a = random.nextFloat() * 6.283f
            val d = sqrt(random.nextFloat()) * r * 0.88f
            val c = r * (0.025f + random.nextFloat() * 0.045f)
            val x = cx + cos(a) * d
            val y = cy + sin(a) * d
            drawCircle(x, y, c, fill(palette.at(0.9f).alpha(0.16f)))
            drawCircle(x - c * 0.2f, y - c * 0.2f, c, stroke(0.5f, Color.WHITE.alpha(0.35f)))
        }
        restore()
        val percent = ((1 - k) / 2 * 100).roundToInt()
        val name = when {
            percent <= 2 -> "nova"
            percent >= 98 -> "cheia"
            waxing -> "crescente"
            else -> "minguante"
        }
        label(type, "$name · $percent%", cx, cy + r + size * 0.7f + 30f, 12.5f, align = 0.5f, max = w - 12f)
    }
    clock(Face.Light, size, cx, cy + r + 11f, 0.5f)
    tap(R.id.tap_weather, "Clima", 0f, 0f, w, cy + r)
    tap(R.id.tap_clock, "Relógio", 0f, cy + r, w, h)
}

private val Units = listOf(
    "", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze", "treze", "quatorze",
    "quinze", "dezesseis", "dezessete", "dezoito", "dezenove",
)
private val Tens = listOf("", "", "vinte", "trinta", "quarenta", "cinquenta")

private fun hourInWords(h: Int) = when (h) {
    0 -> "meia-noite"
    12 -> "meio-dia"
    1 -> "uma"
    2 -> "duas"
    21 -> "vinte e uma"
    22 -> "vinte e duas"
    in 3..19 -> Units[h]
    20 -> "vinte"
    else -> "vinte e ${Units[h - 20]}"
}

/** The time as you would say it. */
internal fun Doc.words(f: Forecast?) {
    val probe = type.paint(Face.Strong, 100f)
    val size = min((h - 30f) / 2.95f, (w - 24f) / probe.measureText("vinte e duas") * 100)
    val leading = size * 0.95f
    val first = size * 0.86f
    val clock12 = !android.text.format.DateFormat.is24HourFormat(context)
    // One gradient runs through the three lines. Letters are stored, not words: far less memory.
    fun line(n: Int, face: Face, selector: Float, options: List<String>) {
        val baseline = first + leading * n
        written(options, selector, face, size, 12f, baseline, palette.vertical(first - size * 0.7f, first + leading * 2.2f))
    }
    line(0, Face.Strong, Doc.HOUR, (0..23).map { hourInWords(if (clock12 && it > 12) it - 12 else it) })
    line(1, Face.Thin, MINUTE, (0..59).map {
        when {
            it == 0 -> "em ponto"
            it == 30 -> "e meia"
            it < 20 -> "e ${Units[it]}"
            else -> "e ${Tens[it / 10]}"
        }
    })
    line(2, Face.Thin, MINUTE, (0..59).map { if (it > 20 && it % 10 != 0) "e ${Units[it % 10]}" else " " })
    footer(f, h - 6f)
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, h - 24f)
    tap(R.id.tap_date, "Calendário", 0f, h - 24f, w * 0.7f, h)
    tap(R.id.tap_weather, "Clima", w * 0.7f, h - 24f, w, h)
}

/** An old radio dial: the hours slide under a fixed needle. */
internal fun Doc.tuner(f: Forecast?) {
    val cx = w / 2
    val hour = w / 3.6f
    val base = min(h * 0.56f, 48f)
    val per = px(hour) / 60 // pixels a minute
    val half = floor(w / 2 / hour * 6) * 10 // minutes on each side, whole ticks
    val first = calc(Doc.DAY_MINUTE, half, Op.SUB, 10f, Op.DIV, Op.CEIL, 10f, Op.MUL)
    val last = calc(Doc.DAY_MINUTE, half, Op.ADD, 1f, Op.ADD)
    still { drawLine(6f, base, w - 6f, base, under(1f)); for (i in 0..1) drawLine(6f, base, w - 6f, base, stroke(1f).apply { shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0x00FFFFFF, 0x99FFFFFF.toInt(), 0x00FFFFFF), null, Shader.TileMode.CLAMP) }) }
    fun ticks(from: Float, every: Float, tall: Float, thick: Float) {
        rc.painter.setAntiAlias(true).setStyle(Paint.Style.STROKE).setStrokeCap(Paint.Cap.ROUND).setStrokeWidth(px(thick)).setLinearGradient(
            0f, 0f, px(w), 0f, intArrayOf(palette.at(0.2f).alpha(0.05f), palette.at(0.35f), Color.WHITE, palette.at(0.8f), palette.at(1f).alpha(0.05f)),
            null, Shader.TileMode.CLAMP,
        ).commit()
        val m = rc.startLoopVar(from, every, last)
        val x = calc(m, Doc.DAY_MINUTE, Op.SUB, per, Op.MUL, px(cx), Op.ADD)
        rc.drawLine(x, px(base), x, px(base - tall))
        rc.endLoop()
    }
    ticks(first, 10f, 9f, 1.2f)
    ticks(calc(first, 60f, Op.DIV, Op.CEIL, 60f, Op.MUL), 60f, 18f, 2f)
    plainPaint()
    // Hour names travel with the scale and leave before the edge.
    for (n in -3..27) {
        val dx = calc(n * 60f, Doc.DAY_MINUTE, Op.SUB)
        whenLive(ConditionalOperations.TYPE_LT, calc(dx, Op.ABS), (w / 2 - 14f) / hour * 60) {
            at(calc(dx, per, Op.MUL, px(cx), Op.ADD), px(14f), 14f) {
                still { label(type, "${(n + 24) % 24}", 14f, 20f, 17f, Face.Strong, Color.WHITE, 0.5f) }
            }
        }
    }
    still {
        drawLine(cx, base - 27f, cx, base + 6f, blur(stroke(5f, palette.accent.alpha(0.6f)), 4f))
        drawLine(cx, base - 27f, cx, base + 6f, stroke(2.4f, palette.accent))
        drawCircle(cx, base + 6f, 3.2f, fill(Color.WHITE))
    }
    val y = base + 29f
    clock(Face.Strong, 22f, cx, y - 15.4f, 0.5f)
    if (w >= 240f) date("date") { label(type, it.text("EEE, d MMM").replace(".", ""), 12f, y, 13.5f) }
    weather("now", f) { reading(this@tuner, it, w - 12f, y, 16f, 1f, Face.Text) }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, base + 4f)
    tap(R.id.tap_date, "Calendário", 0f, base + 4f, w * 0.5f, h)
    tap(R.id.tap_weather, "Clima", w * 0.5f, base + 4f, w, h)
}

/** Every day of the year is a light; the ones gone by are on. */
internal fun Doc.year(@Suppress("UNUSED_PARAMETER") f: Forecast?) {
    val size = min(h * 0.24f, w * 0.13f)
    clock(Face.Light, size, 13f, 8f, 0f)
    val top = 8f + size * 0.7f + 14f
    val area = RectF(12f, top, w - 12f, h - 8f)
    date("year") { today ->
        val n = today.lengthOfYear()
        val left = n - today.dayOfYear
        label(type, if (left == 0) "último dia de ${today.year}" else if (left == 1) "falta 1 dia" else "faltam $left dias", w - 13f, 8f + size * 0.7f, 14f, align = 1f)
        // The most square grid that holds the year.
        var cols = ceil(sqrt(n * area.width() / area.height())).toInt()
        while (ceil(n / cols.toFloat()) * area.width() / cols > area.height()) cols++
        val cell = area.width() / cols
        val r = cell * 0.31f
        for (i in 0 until n) {
            val x = area.left + (i % cols + 0.5f) * cell
            val y = area.top + (i / cols + 0.5f) * cell
            when {
                i + 1 < today.dayOfYear -> drawCircle(x, y, r, fill(palette.at(0.1f + 0.9f * i / n)))
                i + 1 == today.dayOfYear -> { save(); translate(x, y); glowDot(r * 1.25f, palette.accent); restore() }
                else -> drawCircle(x, y, r, fill(0x40FFFFFF))
            }
        }
    }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w / 2, top)
    tap(R.id.tap_date, "Calendário", 0f, top, w, h)
}

/** The sun really sets into this sea, at today's sunset. */
internal fun Doc.beach(f: Forecast?) {
    val sea = h * 0.74f
    val cx = w * 0.70f
    val r = min(h * 0.27f, w * 0.15f)
    val today = f?.day(LocalDate.now())
    val rise = (today?.rise ?: LocalTime.of(5, 45)).minutes()
    val set = (today?.set ?: LocalTime.of(18, 40)).minutes()
    val (up, part) = daylight(rise, set)
    // Highest at the middle of its path, half sunk at both ends.
    val climb = sea - r - 8f
    val y = calc(px(sea + r * 0.35f), part, PI.toFloat(), Op.MUL, Op.SIN, px(climb - 4f), Op.MUL, Op.SUB)
    val spot = r + 14f
    rc.save()
    rc.clipRect(0f, 0f, px(w), px(sea))
    at(px(cx), y, spot) {
        pick("orb", up, mapOf(1 to true, 0 to false)) { sun ->
            translate(spot, spot)
            drawCircle(0f, 0f, r, blur(fill((if (sun) palette.accent else palette.glow).alpha(0.45f)), 10f))
            val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, -r, 0f, r, if (sun) palette.vivid else intArrayOf(Color.WHITE, palette.at(0.3f)), null, Shader.TileMode.CLAMP)
            }
            if (sun) {
                // Cut by bands that widen towards the bottom.
                val bands = Path().apply { addCircle(0f, 0f, r, Path.Direction.CW) }
                for (i in 0..4) {
                    val top = r * (0.10f + i * 0.18f)
                    bands.op(Path().apply { addRect(-r, top, r, top + r * (0.025f + i * 0.017f), Path.Direction.CW) }, Path.Op.DIFFERENCE)
                }
                drawPath(bands, body)
            } else {
                drawCircle(0f, 0f, r * 0.72f, body)
                for ((x, yy, c) in listOf(Triple(-.25f, -.2f, .16f), Triple(.2f, .1f, .12f), Triple(-.1f, .32f, .09f))) drawCircle(x * r, yy * r, c * r, fill(palette.glow.alpha(0.35f)))
            }
        }
    }
    rc.restore()
    still {
        drawLine(6f, sea, w - 6f, sea, stroke(1.2f).apply {
            shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0x00FFFFFF, 0x80FFFFFF.toInt(), Color.WHITE, 0x00FFFFFF), floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)
        })
        // Glitter on the water under the sun.
        val random = Random(9)
        var y1 = sea + 5f
        var i = 0
        while (y1 < h - 3f) {
            val spread = r * (1.05f - i * 0.07f)
            repeat(3) {
                val long = spread * (0.25f + random.nextFloat() * 0.5f)
                val x = cx + (random.nextFloat() - 0.5f) * 2 * (spread - long / 2)
                drawLine(x - long / 2, y1, x + long / 2, y1, stroke(1.7f, palette.at(0.45f + 0.5f * i / 7).alpha(0.9f - i * 0.08f)))
            }
            y1 += 5.2f
            i++
        }
        palm(w - 34f, h - 2f, h * 0.80f, -0.16f)
        palm(w - 15f, h, h * 0.52f, -0.06f)
    }
    val size = min(h * 0.33f, w * 0.17f)
    clock(Face.Light, size, 14f, 14f, 0f)
    date("date") {
        label(type, it.weekdayName(), 15f, 14f + size * 0.7f + 21f, 15f, Face.Strong, Color.WHITE)
        if (h >= 140f) label(type, it.text("d 'de' MMMM"), 15f, 14f + size * 0.7f + 39f, 13f)
    }
    weather("now", f) { reading(this@beach, it, 15f, h - 10f, 19f, 0f, Face.Text) }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w * 0.5f, 14f + size * 0.7f + 5f)
    tap(R.id.tap_date, "Calendário", 0f, 14f + size * 0.7f + 5f, w * 0.5f, sea)
    tap(R.id.tap_weather, "Clima", 0f, sea, w, h)
}

/** A dark palm with a thin rim of light, rooted at ([x],[ground]). */
private fun Canvas.palm(x: Float, ground: Float, height: Float, lean: Float) {
    val topX = x + lean * height
    val topY = ground - height
    val dark = 0xE60B0718.toInt()
    val rim = stroke(0.7f, 0x80FFFFFF.toInt())
    val trunk = Path().apply {
        moveTo(x - height * 0.030f, ground)
        quadTo(x - height * 0.02f, ground - height * 0.5f, topX - height * 0.010f, topY)
        lineTo(topX + height * 0.012f, topY)
        quadTo(x + height * 0.03f, ground - height * 0.5f, x + height * 0.035f, ground)
        close()
    }
    drawPath(trunk, fill(dark))
    drawPath(trunk, rim)
    val long = height * 0.36f
    for ((a, k) in listOf(-168f to 1f, -140f to 0.95f, -108f to 0.80f, -72f to 0.80f, -40f to 0.95f, -12f to 1f, 18f to 0.75f, 162f to 0.75f)) {
        val rad = Math.toRadians(a.toDouble())
        val ex = topX + cos(rad).toFloat() * long * k
        val ey = topY + sin(rad).toFloat() * long * k * 0.75f + long * 0.30f
        val mx = topX + cos(rad).toFloat() * long * k * 0.55f
        val my = topY + sin(rad).toFloat() * long * k * 0.80f - long * 0.08f
        // Upper edge is a clean arch, lower edge is cut into leaflets.
        val frond = Path().apply {
            moveTo(topX, topY)
            quadTo(mx, my, ex, ey)
            val n = 7
            for (i in n - 1 downTo 0) {
                val t = i / n.toFloat()
                fun q(a0: Float, b0: Float, c0: Float, s: Float) = (1 - s) * (1 - s) * a0 + 2 * (1 - s) * s * b0 + s * s * c0
                val tip = t + 0.10f
                lineTo(q(topX, mx, ex, tip), q(topY, my, ey, tip) + long * 0.20f * (1 - abs(2 * t - 0.9f) * 0.5f))
                lineTo(q(topX, mx, ex, t), q(topY, my, ey, t) + long * 0.035f)
            }
            close()
        }
        drawPath(frond, fill(dark))
        drawPath(Path().apply { moveTo(topX, topY); quadTo(mx, my, ex, ey) }, rim)
    }
}

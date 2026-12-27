package com.greeac.widgets

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression as Op

/** The widgets. [w] and [h] are the size used before the launcher reports the real one. */
/** [family] is the font a design comes with; the person can pick another one. */
enum class Design(val w: Float, val h: Float, val paint: Doc.(Forecast?) -> Unit, val family: Family = Family.Outfit) {
    Twilight(317f, 169f, Doc::twilight),
    Gauge(169f, 169f, Doc::gauge, Family.Orbitron),
    Poster(150f, 169f, Doc::poster, Family.Shoulders),
    Line(317f, 78f, Doc::line),
    Ridge(317f, 169f, Doc::ridge),
    Weekday(317f, 169f, Doc::weekday),
    Hour(317f, 100f, Doc::hourOnly),
    Circuit(317f, 169f, Doc::circuit, Family.Orbitron),
    City(317f, 169f, Doc::city, Family.Pixel),
    Stars(317f, 130f, Doc::stars),
    Tide(317f, 120f, Doc::tide, Family.Fredoka),
    Flower(190f, 190f, Doc::flower),
    Aurora(317f, 169f, Doc::aurora),
    Vinyl(190f, 190f, Doc::vinyl, Family.Righteous),
    Moon(150f, 169f, Doc::moon, Family.Bodoni),
    Words(317f, 169f, Doc::words, Family.Bodoni),
    Tuner(317f, 84f, Doc::tuner, Family.Mono),
    Year(317f, 169f, Doc::year, Family.Mono),
    Beach(317f, 169f, Doc::beach, Family.Neon);

    fun render(context: Context, w: Float, h: Float, palette: Palette, family: Family, forecast: Forecast?) =
        Doc(context, w, h, palette, family).apply { paint(forecast) }.bytes()
}

private val PT = Locale.forLanguageTag("pt-BR")
private val HourMinute = DateTimeFormatter.ofPattern("H:mm")

internal fun LocalDate.text(pattern: String) = format(DateTimeFormatter.ofPattern(pattern, PT))

/** "sábado", "quarta": the "-feira" is dropped. */
internal fun LocalDate.weekdayName() = text("EEEE").substringBefore('-')

/** Today and tomorrow by day of month, so the date turns at midnight by itself. */
internal fun nextDays(): Map<Int, LocalDate> =
    LocalDate.now().let { d -> (0L..1L).map(d::plusDays) }.associateBy { it.dayOfMonth }

internal fun LocalTime.minutes() = hour * 60f + minute

internal fun Doc.date(tag: String, draw: Canvas.(LocalDate) -> Unit) = pick(tag, Doc.DAY, nextDays(), draw)

internal fun Doc.weather(tag: String, f: Forecast?, draw: Canvas.(Reading) -> Unit) {
    if (f != null) pick(tag, Doc.HOUR, f.next24(LocalDateTime.now()), draw)
}

/** Icon and temperature as one group, placed by [align] at [x]. */
internal fun Canvas.reading(
    doc: Doc, r: Reading, x: Float, baseline: Float, size: Float, align: Float, face: Face = Face.Light,
) {
    val icon = size * 1.2f
    val gap = size * 0.30f
    val p = doc.type.paint(face, size)
    val left = x - (icon + gap + p.measureText("${r.temp}°")) * align
    skyIcon(r.sky, r.day, left + icon / 2, baseline - size * 0.35f, icon, doc.palette)
    label(doc.type, "${r.temp}°", left + icon + gap, baseline, size, face, Color.WHITE)
}

internal fun Canvas.glowDot(r: Float, color: Int) {
    val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    halo.shader = RadialGradient(
        0f, 0f, r * 3.6f,
        intArrayOf(color.alpha(0.75f), color.alpha(0.22f), color.alpha(0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
    )
    drawCircle(0f, 0f, r * 3.6f, halo)
    drawCircle(0f, 0f, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE })
}

/** Draws still content whose center ([spot],[spot]) sits at the live point ([x],[y]) in pixels. */
internal fun Doc.at(x: Float, y: Float, spot: Float, content: () -> Unit) {
    val left = calc(x, px(spot), Op.SUB)
    val top = calc(y, px(spot), Op.SUB)
    rc.save()
    rc.translate(left, top)
    content()
    rc.restore()
}

/** Live: 1 while the sun is up (else 0), and the share of the day, or of the night, that has passed. */
internal fun Doc.daylight(rise: Float, set: Float): Pair<Float, Float> {
    val light = set - rise
    val dayPart = calc(Doc.DAY_MINUTE, rise, Op.SUB, light, Op.DIV)
    val up = calc(0f, 1f, dayPart, 1f, dayPart, Op.SUB, Op.MIN, Op.IFELSE)
    val nightPart = calc(Doc.DAY_MINUTE, 1440f - set, Op.ADD, 1440f, Op.MOD, 1440f - light, Op.DIV)
    return up to calc(nightPart, dayPart, up, Op.IFELSE)
}

/** Sun (or moon) travelling from rise to set over the clock. */
private fun Doc.twilight(f: Forecast?) {
    val today = f?.day(LocalDate.now())
    val rise = today?.rise ?: LocalTime.of(5, 45)
    val set = today?.set ?: LocalTime.of(18, 40)
    val cx = w / 2
    val base = h - 32f
    val ry = base - 14f
    val rx = w / 2 - 20f
    val oval = RectF(cx - rx, base - ry, cx + rx, base + ry)

    still {
        drawArc(oval, 180f, 180f, false, stroke(1.4f, FaintWhite))
        drawLine(6f, base, w - 6f, base, stroke(1f).apply {
            shader = LinearGradient(
                6f, 0f, w - 6f, 0f, intArrayOf(0x00FFFFFF, 0x66FFFFFF, 0x66FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.2f, 0.8f, 1f), Shader.TileMode.CLAMP,
            )
        })
    }

    val (up, part) = daylight(rise.minutes(), set.minutes())

    rc.painter.setAntiAlias(true).setStyle(Paint.Style.STROKE).setStrokeCap(Paint.Cap.ROUND).setStrokeWidth(px(2.4f))
        .setLinearGradient(px(oval.left), 0f, px(oval.right), 0f, palette.vivid, null, Shader.TileMode.CLAMP).commit()
    rc.drawArc(px(oval.left), px(oval.top), px(oval.right), px(oval.bottom), 180f, calc(part, 180f, Op.MUL))
    plainPaint()

    val angle = calc(part, PI.toFloat(), Op.MUL)
    val x = calc(px(cx), angle, Op.COS, px(rx), Op.MUL, Op.SUB)
    val y = calc(px(base), angle, Op.SIN, px(ry), Op.MUL, Op.SUB)
    at(x, y, 18f) {
        pick("orb", up, mapOf(1 to true, 0 to false)) { sun ->
            translate(18f, 18f)
            glowDot(if (sun) 4.6f else 3.8f, if (sun) palette.accent else palette.glow)
        }
    }

    val size = min(h * 0.37f, w * 0.2f)
    val top = base - 13f - size * 0.70f
    clock(Face.Light, size, cx, top, 0.5f)
    weather("now", f) { reading(this@twilight, it, cx, top - 15f, 17f, 0.5f, Face.Text) }
    date("date") { label(type, it.text("EEEE, d 'de' MMMM"), cx, base + 20f, 13.5f, align = 0.5f, max = w - 110f) }
    pick("ends", up, mapOf(1 to true, 0 to false)) { sun ->
        val (a, b) = if (sun) rise to set else set to rise
        label(type, a.format(HourMinute), 12f, base + 20f, 12f, color = QuietWhite)
        label(type, b.format(HourMinute), w - 12f, base + 20f, 12f, color = QuietWhite, align = 1f)
    }
    tap(R.id.tap_weather, "Clima", 0f, 0f, w, top - 4f)
    tap(R.id.tap_clock, "Relógio", 0f, top - 4f, w, base)
    tap(R.id.tap_date, "Calendário", 0f, base, w, h)
}

/** Instrument cluster: 60 ticks fill with the minutes, a dot sweeps with the seconds. */
private fun Doc.gauge(f: Forecast?) {
    val r = min(w, h) / 2 - 5f
    val cx = w / 2
    val cy = h / 2 + r * 0.06f
    val long = r * 0.15f
    val short = r * 0.085f
    val step = 270f / 60

    still {
        val dim = stroke(1.5f, FaintWhite).apply { strokeCap = Paint.Cap.BUTT }
        for (i in 0..60) {
            val a = Math.toRadians(135.0 + i * step)
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val inner = r - if (i % 5 == 0) long else short
            drawLine(cx + c * r, cy + s * r, cx + c * inner, cy + s * inner, dim)
        }
    }
    // A sweep gradient starts at 3 o'clock, the scale starts at 135 degrees and ends at 45.
    fun tone(t: Float) = palette.at(0.2f + 0.8f * t)
    val stops = floatArrayOf(0f, 0.125f, 0.375f, 0.6f, 0.8f, 1f)
    val colors = intArrayOf(tone(0.833f), tone(1f), tone(0f), tone(0.3f), tone(0.567f), tone(0.833f))
    val until = calc(MINUTE, 0.5f, Op.ADD)
    fun lit(len: Float, every: Float) {
        rc.painter.setAntiAlias(true).setStyle(Paint.Style.STROKE).setStrokeCap(Paint.Cap.BUTT).setStrokeWidth(px(len))
            .setSweepGradient(px(cx), px(cy), colors, stops).commit()
        val m = px(r - len / 2)
        val i = rc.startLoopVar(0f, every, until)
        rc.drawArc(px(cx) - m, px(cy) - m, px(cx) + m, px(cy) + m, calc(i, step, Op.MUL, 134.1f, Op.ADD), 1.8f)
        rc.endLoop()
    }
    lit(short, 1f)
    lit(long, 5f)
    plainPaint()

    val orbit = px(r - long - 6f)
    val angle = calc(Doc.SECOND, 60f, Op.MOD, step, Op.MUL, 135f, Op.ADD, (PI / 180).toFloat(), Op.MUL)
    val x = calc(angle, Op.COS, orbit, Op.MUL, px(cx), Op.ADD)
    val y = calc(angle, Op.SIN, orbit, Op.MUL, px(cy), Op.ADD)
    at(x, y, 9f) { still { translate(9f, 9f); glowDot(1.9f, palette.accent) } }

    val size = r * 0.55f
    val top = cy - size * 0.35f
    clock(Face.Light, size, cx, top, 0.5f)
    date("date") {
        label(type, "${it.weekdayName().take(3)} ${it.dayOfMonth}", cx, top - r * 0.17f, r * 0.17f, align = 0.5f)
    }
    weather("now", f) { reading(this@gauge, it, cx, cy + r * 0.72f, r * 0.24f, 0.5f) }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, cy + r * 0.42f)
    tap(R.id.tap_weather, "Clima", 0f, cy + r * 0.42f, w, h)
}

/** Tall poster digits: hours over minutes, the date down the side. */
private fun Doc.poster(@Suppress("UNUSED_PARAMETER") f: Forecast?) {
    val gap = h * 0.055f
    val side = 24f
    val probe = type.paint(Face.Poster, 100f)
    val box = Rect().also { probe.getTextBounds("0", 0, 1, it) }
    val wide = (0..9).maxOf { probe.measureText("$it") } * 2
    val size = min((h - 12f - gap) / 2 / box.height() * 100, (w - side - 12f) / wide * 100)
    val cap = size * box.height() / 100
    val block = wide * size / 100
    val left = (w - block - side) / 2
    val top = (h - 2 * cap - gap) / 2
    fun part(a: Float, b: Float) = IntArray(4) { palette.at(a + (b - a) * it / 3) }
    val hh = digits(Face.Poster, size, part(0f, 0.45f), null).pair(hour())
    val mm = digits(Face.Poster, size, part(0.45f, 1f), null).pair(MINUTE)
    hh.draw(px(left), top)
    mm.draw(px(left), top + cap + gap)
    // The label follows the wider of the two numbers.
    rc.save()
    rc.translate(calc(hh.width, mm.width, Op.MAX, px(block), Op.SUB), 0f)
    date("side") {
        val x = left + block + 9f
        rotate(90f, x, top)
        val words = "${it.weekdayName()}  ${it.text("d MMM").trimEnd('.')}".uppercase(PT)
        label(type, words, x, top, 12.5f, Face.Strong, spacing = 0.16f, max = 2 * cap + gap)
    }
    rc.restore()
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, h)
}

/** Everything on one slim line. */
private fun Doc.line(f: Forecast?) {
    val cy = h / 2
    val size = min(h * 0.68f, w * 0.145f)
    clock(Face.Light, size, 12f, cy - size * 0.35f, 0f)
    val x = 12f + size * 2.6f + 9f // room for the widest hour, 00:00
    val reach = min(h * 0.32f, 24f)
    still {
        drawLine(x, cy - reach, x, cy + reach, stroke(1.8f).apply { shader = palette.vertical(cy - reach, cy + reach) })
    }
    date("date") {
        val roomy = w > 290f
        val room = w - x - 13f - 80f
        label(type, if (roomy) it.weekdayName() else it.weekdayName().take(3), x + 13f, cy - 3f, 17f, Face.Strong, Color.WHITE, max = room)
        label(type, it.text(if (roomy) "d 'de' MMMM" else "d MMM").trimEnd('.'), x + 13f, cy + 15f, 13f, max = room)
    }
    weather("now", f) { reading(this@line, it, w - 10f, cy + 8f, 22f, 1f) }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, x, h)
    tap(R.id.tap_date, "Calendário", x, 0f, w - 84f, h)
    tap(R.id.tap_weather, "Clima", w - 84f, 0f, w, h)
}

/** Clock and date on the left, weather on the right. Returns where the drawing below may start. */
internal fun Doc.header(f: Forecast?, scale: Float = 1f): Float {
    val size = min(h * 0.33f, w * 0.18f) * scale
    val cap = size * 0.70f
    clock(Face.Light, size, 14f, 12f, 0f)
    date("date") { label(type, it.text("EEEE, d 'de' MMMM"), 15f, 12f + cap + 20f, 13.5f, max = w * 0.6f) }
    weather("now", f) { reading(this@header, it, w - 14f, 12f + cap * 0.9f, 27f, 1f) }
    f?.day(LocalDate.now())?.let { d ->
        still { label(type, "${d.max}° / ${d.min}°", w - 15f, 12f + cap + 20f, 13.5f, align = 1f) }
    }
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w * 0.6f, 12f + cap + 6f)
    tap(R.id.tap_date, "Calendário", 0f, 12f + cap + 6f, w * 0.6f, 12f + cap + 28f)
    tap(R.id.tap_weather, "Clima", w * 0.6f, 0f, w, h)
    return 12f + cap + 30f
}

/** The day's temperature as a mountain ridge; the light on it is now. */
private fun Doc.ridge(f: Forecast?) {
    val sky = header(f)
    val temps = f?.hoursOf(LocalDate.now())?.map { it.temp }.orEmpty()
    if (temps.size == 24) mountains(temps, sky + 12f)
}

private fun Doc.mountains(temps: List<Float>, peak: Float) {
    val left = 10f
    val right = w - 10f
    val floor = h - 20f
    val lo = temps.min()
    val span = (temps.max() - lo).coerceAtLeast(4f)
    val n = 24 * 4
    fun xAt(i: Int) = left + (right - left) * i / n
    fun warmth(i: Int): Float {
        val t = i / 4f
        val a = temps[t.toInt().coerceAtMost(23)]
        val b = temps[(t.toInt() + 1).coerceAtMost(23)]
        return (a + (b - a) * (t - t.toInt()) - lo) / span
    }
    // Summits carry the temperature; the notches between them make it a range. Positions are
    // quarter hours, uneven so the summits don't look stamped.
    val corners = intArrayOf(0, 6, 11, 18, 24, 29, 36, 42, 47, 53, 60, 65, 71, 78, 83, 90, 96)
    val notch = floatArrayOf(0.26f, 0.17f, 0.32f, 0.22f)
    val low = floor - 20f
    val tops = FloatArray(corners.size) { c ->
        val drop = if (c % 2 == 0) notch[c / 2 % 4] else 0f
        min(low - (low - peak) * warmth(corners[c]) + drop * min(low - peak, 52f), floor - 4f)
    }
    val ys = FloatArray(n + 1) { i ->
        val c = corners.indexOfLast { it <= i }.coerceAtMost(corners.size - 2)
        tops[c] + (tops[c + 1] - tops[c]) * (i - corners[c]) / (corners[c + 1] - corners[c])
    }
    val line = Path().apply {
        moveTo(xAt(0), ys[0])
        for (i in 1..n) lineTo(xAt(i), ys[i])
    }
    still {
        fun fade(top: Float, a: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, top, 0f, floor, palette.accent.alpha(a), palette.glow.alpha(0f), Shader.TileMode.CLAMP)
        }
        // A farther range, then this one, then the shaded side of each summit.
        val far = Path().apply {
            moveTo(left, floor)
            lineTo(left, tops[0] - 5f)
            for (c in 1 until corners.size - 1) lineTo(
                xAt(corners[c]) + (right - left) * 0.03f, tops[c] + if (c % 2 == 0) -10f else 4f,
            )
            lineTo(right, tops.last() - 3f)
            lineTo(right, floor)
            close()
        }
        drawPath(far, fade(peak - 6f, 0.20f))
        drawPath(Path(line).apply { lineTo(right, floor); lineTo(left, floor); close() }, fade(peak, 0.42f))
        for (c in 1 until corners.size - 1 step 2) {
            val x = xAt(corners[c])
            val foot = xAt(corners[c + 1])
            val drop = floor - tops[c]
            val side = Path().apply {
                moveTo(x, tops[c])
                lineTo(foot, tops[c + 1])
                lineTo(x + (foot - x) * 0.62f, tops[c] + drop * 0.86f)
                lineTo(x + (foot - x) * 0.34f, tops[c] + drop * 0.50f)
                lineTo(x - (foot - x) * 0.12f, tops[c] + drop * 0.36f)
                close()
            }
            drawPath(side, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, tops[c], 0f, floor, 0x800E0626.toInt(), 0x000E0626, Shader.TileMode.CLAMP)
            })
        }
        drawPath(line, stroke(1.4f, 0x66FFFFFF))
        for (hour in 0..24 step 6) {
            label(type, "${hour}h", left + (right - left) * hour / 24, h - 4f, 11f, color = QuietWhite, align = hour / 24f)
        }
    }
    val now = calc(Doc.DAY_MINUTE, 15f, Op.DIV)
    val x = calc(now, px((right - left) / n), Op.MUL, px(left), Op.ADD)
    rc.save()
    rc.clipRect(0f, 0f, x, px(h))
    still {
        drawPath(line, stroke(6f, palette.accent.alpha(0.35f)).apply { maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL) })
        drawPath(line, stroke(2f).apply { shader = palette.across(left, right) })
    }
    rc.restore()
    val heights = rc.addFloatArray(FloatArray(n + 2) { px(ys[it.coerceAtMost(n)]) })
    val i = calc(now, Op.FLOOR)
    val next = calc(i, 1f, Op.ADD)
    val y0 = calc(heights, i, Op.A_DEREF)
    val y1 = calc(heights, next, Op.A_DEREF)
    val y = calc(y0, y1, y0, Op.SUB, now, i, Op.SUB, Op.MUL, Op.ADD)
    at(x, y, 16f) { still { translate(16f, 16f); glowDot(3.8f, palette.accent) } }
}

/** The weekday as the hero. */
private fun Doc.weekday(f: Forecast?) {
    val probe = type.paint(Face.Thin, 100f)
    val widest = listOf("segunda", "domingo", "sábado", "quarta").maxOf { probe.measureText(it) }
    val size = min((w - 28f) / widest * 100, h * 0.56f)
    val line = h * 0.5f
    date("name") {
        label(
            type, it.weekdayName(), 12f, line, size, Face.Thin, Color.WHITE,
            shader = { _, _ -> palette.vertical(line - size * 0.72f, line + size * 0.2f) },
        )
    }
    val k = min(1f, w / 317f)
    val row = line + size * 0.2f + 30f * k
    date("date") { label(type, it.text("d 'de' MMMM"), 15f, row, 16f * k) }
    clock(Face.Text, 22f * k, w * 0.61f, row - 22f * k * 0.70f, 0.5f)
    weather("now", f) { reading(this@weekday, it, w - 15f, row, 20f * k, 1f, Face.Text) }
    val split = line + size * 0.2f
    tap(R.id.tap_date, "Calendário", 0f, 0f, w, split)
    tap(R.id.tap_clock, "Relógio", 0f, split, w * 0.74f, h)
    tap(R.id.tap_weather, "Clima", w * 0.74f, split, w, h)
}

private fun Doc.hourOnly(@Suppress("UNUSED_PARAMETER") f: Forecast?) {
    val size = min((w - 20f) / 2.9f, (h - 14f) / 0.70f)
    clock(Face.Thin, size, w / 2, h / 2 - size * 0.35f, 0.5f)
    tap(R.id.tap_clock, "Relógio", 0f, 0f, w, h)
}

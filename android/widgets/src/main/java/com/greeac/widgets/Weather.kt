package com.greeac.widgets

import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class City(val name: String, val lat: Double, val lon: Double, val region: String = "")

data class Hour(val at: LocalDateTime, val temp: Float, val code: Int, val day: Boolean)

/** What one hour shows. Equal readings share one stored picture. */
data class Reading(val temp: Int, val sky: Sky, val day: Boolean)

class DayInfo(
    val date: LocalDate, val rise: LocalTime, val set: LocalTime, val max: Int, val min: Int, val sky: Sky, val rain: Int,
)

enum class Sky {
    Clear, Partly, Cloudy, Fog, Drizzle, Rain, Storm, Snow;

    companion object {
        /** WMO weather codes. */
        fun of(code: Int) = when (code) {
            0 -> Clear
            1, 2 -> Partly
            45, 48 -> Fog
            51, 53, 55, 56, 57 -> Drizzle
            61, 63, 65, 66, 67, 80, 81, 82 -> Rain
            71, 73, 75, 77, 85, 86 -> Snow
            95, 96, 99 -> Storm
            else -> Cloudy
        }
    }
}

class Forecast(json: JSONObject) {
    val hours: List<Hour>
    private val days: List<DayInfo>

    init {
        val h = json.getJSONObject("hourly")
        val time = h.getJSONArray("time")
        val temp = h.getJSONArray("temperature_2m")
        val code = h.getJSONArray("weather_code")
        val day = h.getJSONArray("is_day")
        val list = (0 until time.length()).mapTo(ArrayList()) {
            Hour(LocalDateTime.parse(time.getString(it)), temp.getDouble(it).toFloat(), code.getInt(it), day.getInt(it) == 1)
        }
        // The current reading is better than the forecast for the hour it belongs to.
        json.optJSONObject("current")?.let { c ->
            val at = LocalDateTime.parse(c.getString("time")).withMinute(0)
            val i = list.indexOfFirst { it.at == at }
            if (i >= 0) list[i] = Hour(at, c.getDouble("temperature_2m").toFloat(), c.getInt("weather_code"), c.getInt("is_day") == 1)
        }
        hours = list
        val d = json.getJSONObject("daily")
        days = (0 until d.getJSONArray("time").length()).map {
            DayInfo(
                LocalDate.parse(d.getJSONArray("time").getString(it)),
                LocalDateTime.parse(d.getJSONArray("sunrise").getString(it)).toLocalTime(),
                LocalDateTime.parse(d.getJSONArray("sunset").getString(it)).toLocalTime(),
                d.getJSONArray("temperature_2m_max").getDouble(it).roundToInt(),
                d.getJSONArray("temperature_2m_min").getDouble(it).roundToInt(),
                Sky.of(d.getJSONArray("weather_code").getInt(it)),
                d.getJSONArray("precipitation_probability_max").optInt(it),
            )
        }
    }

    /** Hour of day (0-23) to its reading, for the 24 hours from [now]. */
    fun next24(now: LocalDateTime): Map<Int, Reading> {
        val from = now.withMinute(0).withSecond(0).withNano(0)
        return hours.filter { !it.at.isBefore(from) && it.at.isBefore(from.plusHours(24)) }
            .associate { it.at.hour to Reading(it.temp.roundToInt(), Sky.of(it.code), it.day) }
    }

    fun day(date: LocalDate) = days.find { it.date == date }

    fun daysFrom(date: LocalDate) = days.filter { !it.date.isBefore(date) }

    fun hoursOf(date: LocalDate) = hours.filter { it.at.toLocalDate() == date }
}

object Weather {
    private const val FRESH_MS = 25 * 60_000L

    private fun prefs(c: Context) = c.getSharedPreferences("weather", Context.MODE_PRIVATE)

    fun city(c: Context): City = prefs(c).let {
        City(
            it.getString("name", "São Paulo")!!,
            it.getString("lat", "-23.5505")!!.toDouble(),
            it.getString("lon", "-46.6333")!!.toDouble(),
        )
    }

    fun setCity(c: Context, city: City) = prefs(c).edit()
        .putString("name", city.name).putString("lat", "${city.lat}").putString("lon", "${city.lon}")
        .remove("json").remove("at").apply()

    fun cached(c: Context): Forecast? =
        prefs(c).getString("json", null)?.let { runCatching { Forecast(JSONObject(it)) }.getOrNull() }

    /** Also true when the saved answer is from an older version of the app and no longer fits. */
    fun stale(c: Context) = cached(c) == null || System.currentTimeMillis() - prefs(c).getLong("at", 0) > FRESH_MS

    /** Network call; throws when the service can't be reached or answers nonsense. */
    fun refresh(c: Context) {
        val city = city(c)
        val body = get(
            "https://api.open-meteo.com/v1/forecast?latitude=${city.lat}&longitude=${city.lon}" +
                "&current=temperature_2m,weather_code,is_day&hourly=temperature_2m,weather_code,is_day" +
                "&daily=sunrise,sunset,temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max&timezone=auto&forecast_days=8",
        )
        Forecast(JSONObject(body)) // reject a bad answer before it replaces a good one
        if (city == city(c)) prefs(c).edit().putString("json", body).putLong("at", System.currentTimeMillis()).apply()
    }

    fun search(name: String): List<City> {
        val q = URLEncoder.encode(name.trim(), "UTF-8")
        val found = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=5&language=pt"))
            .optJSONArray("results") ?: return emptyList()
        return (0 until found.length()).map { found.getJSONObject(it) }.map {
            City(
                it.getString("name"), it.getDouble("latitude"), it.getDouble("longitude"),
                listOf(it.optString("admin1"), it.optString("country")).filter(String::isNotBlank).joinToString(", "),
            )
        }
    }

    private fun get(url: String): String {
        val http = URL(url).openConnection() as HttpURLConnection
        http.connectTimeout = 10_000
        http.readTimeout = 10_000
        try {
            check(http.responseCode == 200) { "HTTP ${http.responseCode}" }
            return http.inputStream.bufferedReader().readText()
        } finally {
            http.disconnect()
        }
    }
}

/** Line icon of [sky], [size] dp wide, centered on ([cx],[cy]), tinted from top to bottom by [palette]. */
fun Canvas.skyIcon(sky: Sky, day: Boolean, cx: Float, cy: Float, size: Float, palette: Palette, shade: Boolean = false) {
    // A dark copy underneath keeps the thin lines readable on bright wallpapers.
    if (!shade) skyIcon(sky, day, cx, cy, size, palette, shade = true)
    save()
    translate(cx - size / 2, cy - size / 2)
    scale(size / 24f, size / 24f)
    val line = stroke(1.6f).apply {
        if (shade) color = Doc.SHADOW_COLOR else shader = palette.vertical(2f, 22f)
        setShadowLayer(3f, 0f, 0.5f, Doc.SHADOW_COLOR)
    }

    fun sun(x: Float, y: Float, r: Float, rays: IntRange = 0..7) {
        drawCircle(x, y, r, line)
        for (i in rays) {
            val a = Math.PI / 4 * i
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            drawLine(x + c * (r + 2.4f), y + s * (r + 2.4f), x + c * (r + 4.4f), y + s * (r + 4.4f), line)
        }
    }

    fun moon(x: Float, y: Float, r: Float) {
        val full = Path().apply { addCircle(x, y, r, Path.Direction.CW) }
        val bite = Path().apply { addCircle(x + r * 0.55f, y - r * 0.45f, r * 0.85f, Path.Direction.CW) }
        drawPath(Path().apply { op(full, bite, Path.Op.DIFFERENCE) }, line)
    }

    fun cloud(dy: Float) {
        // Three puffs on a flat base; the union leaves one clean outline.
        val shape = Path().apply { addRoundRect(RectF(2.5f, 11.5f + dy, 21.5f, 19f + dy), 3.75f, 3.75f, Path.Direction.CW) }
        shape.op(Path().apply { addCircle(10.6f, 11.4f + dy, 5.2f, Path.Direction.CW) }, Path.Op.UNION)
        shape.op(Path().apply { addCircle(16.4f, 13.6f + dy, 3.7f, Path.Direction.CW) }, Path.Op.UNION)
        // Whatever stands behind the cloud is hidden by it.
        drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.CLEAR })
        drawPath(shape, line)
    }

    when (sky) {
        Sky.Clear -> if (day) sun(12f, 12f, 4.6f) else moon(11.5f, 12.5f, 8f)
        Sky.Partly -> {
            if (day) sun(17f, 8f, 3.4f) else moon(17.5f, 7f, 4.6f)
            cloud(2f)
        }
        Sky.Cloudy -> cloud(0f)
        Sky.Fog -> {
            cloud(-3.5f)
            drawLine(5f, 19f, 19f, 19f, line)
            drawLine(8f, 22f, 16f, 22f, line)
        }
        Sky.Drizzle, Sky.Rain -> {
            cloud(-3.5f)
            val drops = if (sky == Sky.Rain) listOf(8f, 12.7f, 17.4f) else listOf(10f, 15.4f)
            for (x in drops) drawLine(x, 18.8f, x - 1.5f, 22.4f, line)
        }
        Sky.Storm -> {
            cloud(-3.5f)
            drawPath(Path().apply { moveTo(13.4f, 13.2f); lineTo(10.4f, 17.8f); lineTo(14.2f, 17.8f); lineTo(11.2f, 22.6f) }, line)
        }
        Sky.Snow -> {
            cloud(-3.5f)
            for (x in listOf(8f, 12f, 16f)) drawPoint(x, if (x == 12f) 21.8f else 19.4f, line)
        }
    }
    restore()
}

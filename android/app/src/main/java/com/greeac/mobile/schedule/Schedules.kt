package com.greeac.mobile.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.greeac.mobile.gree.AcMode
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

enum class Device { Ac, Lamp }

/**
 * A programmed action. [days] is a bitmask (bit 0 = Monday ... bit 6 = Sunday);
 * 0 means "once", and the schedule disables itself after running.
 */
data class Schedule(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val days: Int,
    val turnOn: Boolean,
    val mode: AcMode = AcMode.Cool,
    val temp: Int = 23,
    val enabled: Boolean = true,
    val device: Device = Device.Ac,
    val brightness: Int = 80,
    val kelvin: Int = 4000,
)

object Schedules {
    private const val PREFS = "schedules"
    const val ACTION_RUN = "com.greeac.mobile.RUN_SCHEDULE"
    const val EXTRA_ID = "id"

    val DAY_LETTERS = listOf("S", "T", "Q", "Q", "S", "S", "D")
    private val DAY_SHORT = listOf("Seg", "Ter", "Qua", "Qui", "Sex", "Sáb", "Dom")

    fun all(context: Context): List<Schedule> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]")!!
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Schedule(
                id = o.getInt("id"),
                hour = o.getInt("hour"),
                minute = o.getInt("minute"),
                days = o.getInt("days"),
                turnOn = o.getBoolean("on"),
                mode = AcMode.of(o.optInt("mode", 1)),
                temp = o.optInt("temp", 23),
                enabled = o.optBoolean("enabled", true),
                device = if (o.optString("device") == Device.Lamp.name) Device.Lamp else Device.Ac,
                brightness = o.optInt("brightness", 80),
                kelvin = o.optInt("kelvin", 4000),
            )
        }.sortedWith(compareBy({ it.hour }, { it.minute }))
    }

    fun of(context: Context, device: Device) = all(context).filter { it.device == device }

    fun save(context: Context, list: List<Schedule>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("hour", it.hour).put("minute", it.minute).put("days", it.days)
                    .put("on", it.turnOn).put("mode", it.mode.code).put("temp", it.temp).put("enabled", it.enabled)
                    .put("device", it.device.name).put("brightness", it.brightness).put("kelvin", it.kelvin),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", arr.toString()).apply()
        sync(context)
    }

    fun upsert(context: Context, s: Schedule) = save(context, all(context).filter { it.id != s.id } + s)

    fun delete(context: Context, id: Int) = save(context, all(context).filter { it.id != id })

    fun newId(context: Context) = (all(context).maxOfOrNull { it.id } ?: 0) + 1

    /** "Seg–Sex", "Todos os dias", "Fim de semana", "Uma vez" or a list of days. */
    fun describeDays(days: Int): String = when (days) {
        0 -> "Uma vez"
        0b1111111 -> "Todos os dias"
        0b0011111 -> "Seg–Sex"
        0b1100000 -> "Fim de semana"
        else -> (0..6).filter { days and (1 shl it) != 0 }.joinToString(", ") { DAY_SHORT[it] }
    }

    /** Next time this schedule fires, in epoch millis. */
    fun nextTrigger(s: Schedule, now: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, s.hour)
            set(Calendar.MINUTE, s.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        if (s.days == 0) return cal.timeInMillis
        repeat(7) {
            // Calendar: Sunday = 1 ... Saturday = 7. Our bits: Monday = 0 ... Sunday = 6.
            val bit = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
            if (s.days and (1 shl bit) != 0) return cal.timeInMillis
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    /** Re-arms one exact alarm per enabled schedule and cancels the rest. */
    fun sync(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val armed = prefs.getStringSet("armed", emptySet())!!.mapNotNull { it.toIntOrNull() }
        armed.forEach { alarms.cancel(pendingIntent(context, it)) }

        val now = mutableSetOf<String>()
        for (s in all(context).filter { it.enabled }) {
            val at = nextTrigger(s)
            val pi = pendingIntent(context, s.id)
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
            now += s.id.toString()
        }
        prefs.edit().putStringSet("armed", now).apply()
    }

    private fun pendingIntent(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        id,
        Intent(context, ScheduleReceiver::class.java).setAction(ACTION_RUN).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

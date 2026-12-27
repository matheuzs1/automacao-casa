package com.greeac.mobile.schedule

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.greeac.mobile.AcRepository
import com.greeac.mobile.GreeApp
import com.greeac.mobile.R
import com.greeac.mobile.gree.AcCommand
import com.greeac.mobile.lamp.LampRepository
import com.greeac.mobile.ui.modeName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Fires programmed actions, and re-arms alarms after boot or a clock change. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Schedules.ACTION_RUN) {
            Schedules.sync(context)
            return
        }

        val id = intent.getIntExtra(Schedules.EXTRA_ID, -1)
        val schedule = Schedules.all(context).firstOrNull { it.id == id } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AcRepository.init(context)
                LampRepository.init(context)

                // Right after Doze the Wi-Fi may need a few seconds to come back.
                var ok = false
                for (attempt in 0 until 6) {
                    ok = run(schedule)
                    if (ok) break
                    delay(5000)
                }

                if (schedule.days == 0) {
                    Schedules.upsert(context, schedule.copy(enabled = false))
                } else {
                    Schedules.sync(context)
                }

                android.util.Log.i("Schedule", "schedule ${schedule.id} ran: ok=$ok")
                notify(context, schedule, ok)
            } finally {
                com.greeac.mobile.cloud.GreeCloud.closeMqtt()
                pending.finish()
            }
        }
    }

    private suspend fun run(s: Schedule): Boolean = when (s.device) {
        Device.Ac -> AcRepository.send(if (s.turnOn) AcCommand.turnOn(s.mode, s.temp) else AcCommand.power(false))
        Device.Lamp -> if (s.turnOn) LampRepository.scene(s.kelvin, s.brightness) else LampRepository.power(false)
    }

    private fun notify(context: Context, s: Schedule, ok: Boolean) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val time = "%02d:%02d".format(s.hour, s.minute)
        val title = when {
            !ok -> "Não consegui ${if (s.turnOn) "ligar" else "desligar"} ${if (s.device == Device.Ac) "o ar" else "a lâmpada"}"
            s.device == Device.Lamp -> if (s.turnOn) "Lâmpada ligada a ${s.brightness}%" else "Lâmpada desligada"
            s.turnOn -> "Ar ligado · ${modeName(s.mode)} ${s.temp}°"
            else -> "Ar desligado"
        }
        val text = if (ok) "Programação das $time" else "Programação das $time · ${if (s.device == Device.Ac) "o ar" else "a lâmpada"} não respondeu"
        val notification = Notification.Builder(context, GreeApp.CHANNEL_SCHEDULE)
            .setSmallIcon(if (s.device == Device.Ac) R.drawable.ic_tile else R.drawable.ic_bulb)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(1000 + s.id, notification)
    }
}

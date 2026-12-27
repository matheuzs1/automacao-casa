package com.greeac.mobile

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class GreeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AcRepository.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_SCHEDULE, "Programação", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Avisos quando um horário programado liga ou desliga o ar ou a lâmpada"
            },
        )
    }

    companion object {
        const val CHANNEL_SCHEDULE = "schedule"
    }
}

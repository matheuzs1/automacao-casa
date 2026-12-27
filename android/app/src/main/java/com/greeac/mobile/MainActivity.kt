package com.greeac.mobile

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.greeac.mobile.tile.AcTileService
import com.greeac.mobile.tile.LampTileService
import com.greeac.mobile.tile.PcTileService
import com.greeac.mobile.ui.QsSheet
import com.greeac.mobile.ui.QsTheme

/**
 * Not in the app drawer. Used for: the same detail sheet when opened from Device Controls,
 * the one-time "add tile" prompt, and permission prompts for schedules.
 */
class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        requestBatteryExemption()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AcRepository.init(this)

        if (intent.getBooleanExtra(EXTRA_PERMISSIONS, false)) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                requestBatteryExemption()
                finish()
            }
            return
        }

        intent.getStringExtra(EXTRA_ADD_TILE)?.let { tile ->
            val (service, label, icon) = when (tile) {
                "lamp" -> Triple(LampTileService::class.java, "Lâmpada", R.drawable.ic_bulb)
                "pc" -> Triple(PcTileService::class.java, "PC", R.drawable.ic_pc)
                else -> Triple(AcTileService::class.java, "Ar-condicionado", R.drawable.ic_tile)
            }
            getSystemService(android.app.StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(this, service),
                label,
                Icon.createWithResource(this, icon),
                mainExecutor,
            ) { finish() }
            return
        }

        setContent {
            QsTheme {
                QsSheet(onDone = ::finish, onScheduleSaved = {
                    startActivity(Intent(this, MainActivity::class.java).putExtra(EXTRA_PERMISSIONS, true))
                })
            }
        }
    }

    /** Lets schedules wake the phone and reach the network on time. */
    private fun requestBatteryExemption() {
        val power = getSystemService(PowerManager::class.java)
        if (!power.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
    }

    companion object {
        const val EXTRA_PERMISSIONS = "permissions"
        const val EXTRA_ADD_TILE = "add_tile"
    }
}

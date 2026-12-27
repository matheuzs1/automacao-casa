package com.greeac.mobile.tile

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.compose.runtime.Composable
import com.greeac.mobile.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** A Quick Settings tile that opens its device panel over the shade, like the system's own tiles. */
abstract class PanelTileService : TileService() {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Composable
    protected abstract fun Panel(onDone: () -> Unit, onScheduleSaved: () -> Unit, blurAvailable: Boolean)

    override fun onClick() {
        // On the lock screen, unlock first, then open.
        if (isLocked) unlockAndRun(::open) else open()
    }

    private fun open() = showDialog(QsDialog(this) { onDone, blur -> Panel(onDone, ::requestSchedulePermissions, blur) })

    /**
     * Schedules need notification permission and no battery restriction. Permission prompts
     * need an activity, so collapse the shade into a tiny transparent one, only once.
     */
    private fun requestSchedulePermissions() {
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("schedulePermsAsked", false)) return
        prefs.edit().putBoolean("schedulePermsAsked", true).apply()
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_PERMISSIONS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

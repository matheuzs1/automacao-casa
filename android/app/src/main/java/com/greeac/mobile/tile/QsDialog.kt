package com.greeac.mobile.tile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import com.greeac.mobile.ui.QsTheme
import com.greeac.mobile.ui.SheetWindows

/**
 * Hosts a device panel, shown by its tile through TileService.showDialog(): a full-screen
 * frosted window like Samsung's own Wi-Fi/Bluetooth/brightness details.
 *
 * It behaves like a system panel: it closes when the screen turns off, on the Home
 * gesture, when the notification shade is pulled, or when another app comes to front.
 */
class QsDialog(context: Context, private val panel: @Composable (onDone: () -> Unit, blurAvailable: Boolean) -> Unit) :
    ComponentDialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {

    private val handler = Handler(Looper.getMainLooper())
    private val dismissIfStillAway = Runnable { if (isShowing && SheetWindows.open == 0 && window?.decorView?.hasWindowFocus() == false) dismiss() }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dismiss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val blur = context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true

        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (blur) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.apply { blurBehindRadius = 110 }
            }
            setWindowAnimations(0)
            // Keyboard (Gree+ login) pushes the content up instead of covering it.
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
        }

        setContentView(
            ComposeView(context).apply {
                setContent {
                    QsTheme {
                        panel(::dismiss, blur)
                    }
                }
            },
        )
    }

    override fun onStart() {
        super.onStart()
        context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        // Nothing stays open in the background: drop the cloud connection with the sheet.
        Thread { com.greeac.mobile.cloud.GreeCloud.closeMqtt() }.start()
        runCatching { context.unregisterReceiver(screenOff) }
        handler.removeCallbacks(dismissIfStillAway)
        super.onStop()
    }

    /**
     * Losing focus means the user went Home, pulled the shade or switched apps. Wait a beat
     * (focus can blip during transitions) and ignore our own schedule editor window.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        handler.removeCallbacks(dismissIfStillAway)
        if (!hasFocus) handler.postDelayed(dismissIfStillAway, 250)
    }
}

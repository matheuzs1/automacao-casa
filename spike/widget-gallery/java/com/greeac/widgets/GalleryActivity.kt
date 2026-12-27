package com.greeac.widgets

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.concurrent.thread

/** Development only: shows designs over the wallpaper. Extras: d = indexes, p = palette, s = sizes, f = fonts, t = minute of the day. */
class GalleryActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 150, 0, 0); gravity = 1 }
        setContentView(col)
        intent.getStringExtra("t")?.toFloat()?.let { Doc.DAY_MINUTE = it; Doc.HOUR = (it.toInt() / 60).toFloat() }
        val which = (intent.getStringExtra("d") ?: "0").split(",").map { Design.entries[it.toInt()] }
        val d = resources.displayMetrics.density
        intent.getStringExtra("pin")?.let {
            android.appwidget.AppWidgetManager.getInstance(this)
                .requestPinAppWidget(android.content.ComponentName(this, "com.greeac.widgets.${it}Widget"), null, null)
        }
        thread {
            if (Weather.stale(this)) runCatching { Weather.refresh(this) }.onFailure { Log.e("Widgets", "fetch", it) }
            runOnUiThread {
                val sizes = intent.getStringExtra("s")?.split(",")?.map { it.split("x").map(String::toFloat) }
                val fonts = intent.getStringExtra("f")?.split(",")?.map { Family.find(it) }
                which.forEachIndexed { n, design ->
                    val (sw, sh) = sizes?.get(n) ?: listOf(design.w, design.h)
                    val f = FrameLayout(this)
                    col.addView(f, LinearLayout.LayoutParams((sw * d).toInt(), (sh * d).toInt()).apply { bottomMargin = 36 })
                    try {
                        f.addView(Widgets.views(this, design, SizeF(sw, sh), Palette.find(this, intent.getStringExtra("p")), fonts?.getOrNull(n) ?: design.family).apply(this, f))
                    } catch (e: Exception) { Log.e("Widgets", "gallery $design", e) }
                }
            }
            Thread.sleep(1500)
            runOnUiThread {
                which.forEachIndexed { i, design ->
                    val v = col.getChildAt(i)
                    val image = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
                    v.draw(android.graphics.Canvas(image))
                    openFileOutput("preview_${design.name.lowercase()}.png", 0).use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
        }
    }
}

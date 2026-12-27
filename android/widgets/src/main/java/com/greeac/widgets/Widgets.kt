package com.greeac.widgets

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import kotlin.concurrent.thread

private const val TAG = "Widgets"

abstract class DesignWidget(private val design: Design) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = background {
        ids.forEach { Widgets.show(context, manager, it, design) }
        RefreshJob.keepGoing(context)
        if (Weather.stale(context)) RefreshJob.soon(context)
    }

    override fun onDisabled(context: Context) {
        if (!Widgets.anyPlaced(context)) RefreshJob.stop(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        background { Widgets.show(context, manager, id, design) }

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { Widgets.forget(context, it) }

    private fun background(work: () -> Unit) {
        val pending = goAsync()
        thread {
            try {
                work()
            } catch (e: Exception) {
                Log.e(TAG, "update of $design failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}

class TwilightWidget : DesignWidget(Design.Twilight)
class GaugeWidget : DesignWidget(Design.Gauge)
class PosterWidget : DesignWidget(Design.Poster)
class LineWidget : DesignWidget(Design.Line)
class RidgeWidget : DesignWidget(Design.Ridge)
class WeekdayWidget : DesignWidget(Design.Weekday)
class HourWidget : DesignWidget(Design.Hour)
class CircuitWidget : DesignWidget(Design.Circuit)
class CityWidget : DesignWidget(Design.City)
class StarsWidget : DesignWidget(Design.Stars)
class TideWidget : DesignWidget(Design.Tide)
class FlowerWidget : DesignWidget(Design.Flower)
class AuroraWidget : DesignWidget(Design.Aurora)
class VinylWidget : DesignWidget(Design.Vinyl)
class MoonWidget : DesignWidget(Design.Moon)
class WordsWidget : DesignWidget(Design.Words)
class TunerWidget : DesignWidget(Design.Tuner)
class YearWidget : DesignWidget(Design.Year)
class BeachWidget : DesignWidget(Design.Beach)

object Widgets {
    private val providers = mapOf(
        Design.Twilight to TwilightWidget::class.java,
        Design.Gauge to GaugeWidget::class.java,
        Design.Poster to PosterWidget::class.java,
        Design.Line to LineWidget::class.java,
        Design.Ridge to RidgeWidget::class.java,
        Design.Weekday to WeekdayWidget::class.java,
        Design.Hour to HourWidget::class.java,
        Design.Circuit to CircuitWidget::class.java,
        Design.City to CityWidget::class.java,
        Design.Stars to StarsWidget::class.java,
        Design.Tide to TideWidget::class.java,
        Design.Flower to FlowerWidget::class.java,
        Design.Aurora to AuroraWidget::class.java,
        Design.Vinyl to VinylWidget::class.java,
        Design.Moon to MoonWidget::class.java,
        Design.Words to WordsWidget::class.java,
        Design.Tuner to TunerWidget::class.java,
        Design.Year to YearWidget::class.java,
        Design.Beach to BeachWidget::class.java,
    )

    private fun prefs(c: Context) = c.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun paletteKey(c: Context, id: Int): String? = prefs(c).getString("palette.$id", null)

    fun setPalette(c: Context, id: Int, key: String) = prefs(c).edit().putString("palette.$id", key).apply()

    fun family(c: Context, id: Int, design: Design): Family = Family.find(prefs(c).getString("font.$id", null)) ?: design.family

    fun setFamily(c: Context, id: Int, family: Family) = prefs(c).edit().putString("font.$id", family.name).apply()

    fun forget(c: Context, id: Int) = prefs(c).edit().remove("palette.$id").remove("font.$id").apply()

    fun designOf(c: Context, id: Int): Design? {
        val name = AppWidgetManager.getInstance(c).getAppWidgetInfo(id)?.provider?.className
        return providers.entries.find { it.value.name == name }?.key
    }

    fun size(c: Context, id: Int, design: Design): SizeF =
        AppWidgetManager.getInstance(c).getAppWidgetOptions(id)
            .getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            ?.firstOrNull { it.width > 40 && it.height > 30 } ?: SizeF(design.w, design.h)

    fun views(c: Context, design: Design, size: SizeF, palette: Palette, family: Family): RemoteViews {
        val doc = design.render(c, size.width, size.height, palette, family, Weather.cached(c))
        Log.d(TAG, "$design ${size.width}x${size.height}: ${doc.size / 1024} KB")
        val views = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(doc)).build())
        fun launcher(app: String) = c.packageManager.getLaunchIntentForPackage(app)
        val taps = mapOf(
            R.id.tap_clock to launcher("com.sec.android.app.clockpackage"),
            R.id.tap_date to launcher("com.samsung.android.calendar"),
            // Samsung's weather app has no launcher entry on most phones.
            R.id.tap_weather to Intent("com.samsung.android.weather.intent.action.DETAIL").setPackage("com.sec.android.daemonapp"),
        )
        for ((id, intent) in taps) if (intent != null) views.setOnClickPendingIntent(id, open(c, id, intent))
        return views
    }

    private fun open(c: Context, code: Int, intent: Intent) = PendingIntent.getActivity(
        c, code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun show(c: Context, manager: AppWidgetManager, id: Int, design: Design) =
        manager.updateAppWidget(id, views(c, design, size(c, id, design), Palette.find(c, paletteKey(c, id)), family(c, id, design)))

    fun showAll(c: Context) {
        val manager = AppWidgetManager.getInstance(c)
        for ((design, type) in providers) {
            manager.getAppWidgetIds(ComponentName(c, type)).forEach { show(c, manager, it, design) }
        }
    }

    fun anyPlaced(c: Context) = AppWidgetManager.getInstance(c).let { m ->
        providers.values.any { m.getAppWidgetIds(ComponentName(c, it)).isNotEmpty() }
    }
}

/**
 * Fetches the forecast and redraws. The clock needs none of this: the launcher moves it. So the
 * only background work is one hourly job, which the system batches with its own wake-ups and holds
 * back while the phone sleeps. The forecast covers 8 days, so a late run still shows the right hour.
 */
class RefreshJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val fetched = runCatching { Weather.refresh(this) }
                .onFailure { Log.w(TAG, "weather refresh failed: $it") }.isSuccess
            // Without news the cached hours and the date still move on.
            runCatching { Widgets.showAll(this) }.onFailure { Log.e(TAG, "redraw failed", it) }
            jobFinished(params, !fetched && params.jobId == SOON)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = params.jobId == SOON

    companion object {
        private const val SOON = 1
        private const val HOURLY = 2
        private const val HOUR_MS = 60 * 60_000L

        private fun jobs(c: Context) = c.getSystemService(JobScheduler::class.java)

        private fun job(c: Context, id: Int) = JobInfo.Builder(id, ComponentName(c, RefreshJob::class.java))

        fun soon(c: Context) {
            jobs(c).schedule(job(c, SOON).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
        }

        fun keepGoing(c: Context) {
            if (jobs(c).getPendingJob(HOURLY) == null) {
                jobs(c).schedule(job(c, HOURLY).setPeriodic(HOUR_MS, HOUR_MS / 2).setRequiresBatteryNotLow(true).build())
            }
        }

        fun stop(c: Context) = jobs(c).cancelAll()
    }
}

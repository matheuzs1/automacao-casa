package com.greeac.mobile.controls

import android.app.PendingIntent
import android.content.Intent
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.BooleanAction
import android.service.controls.actions.ControlAction
import android.service.controls.actions.FloatAction
import android.service.controls.templates.ControlButton
import android.service.controls.templates.RangeTemplate
import android.service.controls.templates.ToggleRangeTemplate
import com.greeac.mobile.AcRepository
import com.greeac.mobile.Link
import com.greeac.mobile.MainActivity
import com.greeac.mobile.gree.AcCommand
import com.greeac.mobile.gree.AcState
import com.greeac.mobile.ui.modeName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.Flow
import java.util.function.Consumer

/** Android "Device controls": the AC as a native card with power toggle and temperature slider. */
class AcControlsService : ControlsProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        AcRepository.init(this)
    }

    override fun createPublisherForAllAvailable(): Flow.Publisher<Control> = Flow.Publisher { subscriber ->
        subscriber.onSubscribe(NoopSubscription)
        subscriber.onNext(
            Control.StatelessBuilder(CONTROL_ID, openApp())
                .setTitle("Ar-condicionado")
                .setSubtitle("Gree")
                .setDeviceType(DeviceTypes.TYPE_AC_UNIT)
                .build(),
        )
        subscriber.onComplete()
    }

    override fun createPublisherFor(controlIds: List<String>): Flow.Publisher<Control> = Flow.Publisher { subscriber ->
        val job = scope.launch {
            launch { AcRepository.refresh() }
            AcRepository.state.combine(AcRepository.link) { s, l -> s to l }.collect { (s, l) ->
                subscriber.onNext(build(s, l))
            }
        }
        subscriber.onSubscribe(object : Flow.Subscription {
            override fun request(n: Long) = Unit
            override fun cancel() {
                job.cancel()
            }
        })
    }

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        consumer.accept(ControlAction.RESPONSE_OK)
        val command = when (action) {
            is BooleanAction -> AcCommand.power(action.newState)
            is FloatAction -> AcCommand.target(action.newValue.toInt())
            else -> return
        }
        scope.launch { AcRepository.send(command) }
    }

    private fun build(s: AcState, link: Link): Control {
        val toggle = ControlButton(s.power, if (s.power) "Desligar" else "Ligar")
        val range = RangeTemplate("temp", AcState.MIN.toFloat(), AcState.MAX.toFloat(), s.target.toFloat(), 1f, "%.0f °C")
        val room = s.room?.let { " · ambiente $it°" } ?: ""
        return Control.StatefulBuilder(CONTROL_ID, openApp())
            .setTitle("Ar-condicionado")
            .setSubtitle(if (s.power) "${modeName(s.mode)}$room" else "Desligado$room")
            .setStructure("Casa")
            .setDeviceType(DeviceTypes.TYPE_AC_UNIT)
            .setControlTemplate(ToggleRangeTemplate("power_temp", toggle, range))
            .setStatus(if (link == Link.Offline) Control.STATUS_ERROR else Control.STATUS_OK)
            .setStatusText(if (link == Link.Offline) "Fora de casa" else if (s.power) "Ligado" else "Desligado")
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private object NoopSubscription : Flow.Subscription {
        override fun request(n: Long) = Unit
        override fun cancel() = Unit
    }

    companion object {
        const val CONTROL_ID = "gree_ac"
    }
}

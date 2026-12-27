package com.greeac.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import com.greeac.mobile.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greeac.mobile.AcRepository
import com.greeac.mobile.gree.AcCommand
import com.greeac.mobile.gree.AcState
import com.greeac.mobile.schedule.Device
import com.greeac.mobile.schedule.Schedule
import com.greeac.mobile.schedule.Schedules
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Air-conditioner detail sheet in the One UI language: title and power on top, frosted groups
 * over a backdrop in the wallpaper's own colors, "Programação | Concluído" at the bottom.
 */
@Composable
fun QsSheet(
    onDone: () -> Unit,
    onScheduleSaved: () -> Unit,
    blurAvailable: Boolean = true,
) {
    val s by AcRepository.state.collectAsStateWithLifecycle()
    val link by AcRepository.link.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    var page by remember { mutableIntStateOf(0) }
    var tempPreview by remember { mutableStateOf<Int?>(null) }
    var stepJob by remember { mutableStateOf<Job?>(null) }
    var schedules by remember { mutableStateOf(Schedules.of(context, Device.Ac)) }
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var loginOpen by remember { mutableStateOf(false) }
    var cloudAccount by remember { mutableStateOf(com.greeac.mobile.cloud.GreeCloud.account) }
    val accent by animateColorAsState(if (s.power) modeColor(s.mode) else OffColor, tween(400), label = "accent")

    LaunchedEffect(Unit) {
        while (true) {
            AcRepository.refresh()
            kotlinx.coroutines.delay(4000)
        }
    }

    fun send(command: Map<String, Int>) {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        scope.launch { AcRepository.send(command) }
    }

    fun commitTemp(value: Int) {
        stepJob?.cancel()
        tempPreview = value
        scope.launch {
            if (value != AcRepository.state.value.target) AcRepository.send(AcCommand.target(value))
            // A newer step may have started meanwhile; do not wipe it.
            if (tempPreview == value) tempPreview = null
        }
    }

    // Shows each step at once and sends a single command after a short pause.
    fun stepTemp(delta: Int) {
        val current = tempPreview ?: s.target
        val next = (current + delta).coerceIn(AcState.MIN, AcState.MAX)
        if (next == current) return
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        tempPreview = next
        stepJob?.cancel()
        stepJob = scope.launch {
            kotlinx.coroutines.delay(450)
            stepJob = null
            commitTemp(next)
        }
    }

    SheetFrame(
        title = "Ar-condicionado",
        status = statusText(s.power, s.room, link),
        page = page,
        onPage = { page = it },
        onDone = onDone,
        blurAvailable = blurAvailable,
        power = { PowerButton(s.power, accent) { send(AcCommand.power(!s.power)) } },
    ) { p ->
        if (p == 0) {
            ControlsPage(
                s = s,
                accent = accent,
                tempPreview = tempPreview,
                onTempStep = ::stepTemp,
                onTempPreview = { stepJob?.cancel(); tempPreview = it },
                onTempCommit = ::commitTemp,
                onSend = ::send,
            )
        } else {
            ScheduleSection(
                hint = "Programe o ar para ligar antes de você chegar ou desligar de madrugada.",
                schedules = schedules,
                color = accent,
                onAdd = { editing = Schedule(Schedules.newId(context), 22, 0, 0b1111111, turnOn = true, mode = s.mode, temp = s.target) },
                onEdit = { editing = it },
                onToggle = { item, on ->
                    Schedules.upsert(context, item.copy(enabled = on))
                    schedules = Schedules.of(context, Device.Ac)
                },
            )
            RemoteAccessRow(
                accent = accent,
                account = cloudAccount,
                onConnect = { loginOpen = true },
                onDisconnect = {
                    com.greeac.mobile.cloud.GreeCloud.signOut()
                    cloudAccount = null
                },
            )
        }
    }

    if (loginOpen) {
        CloudLoginSheet(accent = accent, onDismiss = { loginOpen = false }, onSuccess = {
            loginOpen = false
            cloudAccount = com.greeac.mobile.cloud.GreeCloud.account
            scope.launch { AcRepository.refresh() }
        })
    }

    editing?.let { current ->
        ScheduleEditor(
            initial = current,
            isNew = schedules.none { it.id == current.id },
            color = accent,
            onDismiss = { editing = null },
            onSave = {
                Schedules.upsert(context, it)
                schedules = Schedules.of(context, Device.Ac)
                editing = null
                onScheduleSaved()
            },
            onDelete = {
                Schedules.delete(context, current.id)
                schedules = Schedules.of(context, Device.Ac)
                editing = null
            },
        )
    }
}

private fun statusText(power: Boolean, room: Int?, link: Link): String = when (link) {
    Link.Offline -> if (com.greeac.mobile.cloud.GreeCloud.isConfigured) "Sem conexão com o ar" else "Fora de casa. Conecte o Gree+ em Programação"
    Link.Searching -> "Conectando…"
    Link.Local, Link.Remote -> {
        val state = if (power) "Ligado" else "Desligado"
        val where = if (link == Link.Remote) " pela internet" else ""
        if (room != null) "$state$where, ambiente a $room°" else "$state$where"
    }
}

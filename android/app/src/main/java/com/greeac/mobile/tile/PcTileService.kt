package com.greeac.mobile.tile

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import androidx.compose.runtime.Composable
import com.greeac.mobile.R
import com.greeac.mobile.pc.PcPhase
import com.greeac.mobile.pc.PcRepository
import com.greeac.mobile.ui.PcSheet
import kotlinx.coroutines.launch

/** Desktop PC tile: turn on, sleep, shut down. */
class PcTileService : PanelTileService() {
    @Composable
    override fun Panel(onDone: () -> Unit, onScheduleSaved: () -> Unit, blurAvailable: Boolean) = PcSheet(onDone, blurAvailable)

    override fun onStartListening() {
        PcRepository.init(this)
        render()
        scope.launch {
            PcRepository.refresh()
            render()
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val phase = PcRepository.state.value.phase
        tile.icon = Icon.createWithResource(this, R.drawable.ic_pc)
        tile.label = "PC"
        tile.state = if (phase == PcPhase.On || phase.busy) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = when (phase) {
            PcPhase.NotSetUp -> "Não conectado"
            PcPhase.Away -> "Fora de casa"
            PcPhase.Checking -> "Verificando…"
            PcPhase.Off -> "Desligado"
            PcPhase.Asleep -> "Suspenso"
            PcPhase.Waking -> "Ligando…"
            PcPhase.On -> "Ligado"
            PcPhase.Countdown, PcPhase.ShuttingDown -> "Desligando…"
            PcPhase.FallingAsleep -> "Suspendendo…"
        }
        tile.stateDescription = tile.subtitle
        tile.updateTile()
    }
}

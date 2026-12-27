package com.greeac.mobile.tile

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import androidx.compose.runtime.Composable
import com.greeac.mobile.R
import com.greeac.mobile.lamp.LampLink
import com.greeac.mobile.lamp.LampRepository
import com.greeac.mobile.ui.LampSheet
import kotlinx.coroutines.launch

/** Xiaomi lamp tile. */
class LampTileService : PanelTileService() {
    @Composable
    override fun Panel(onDone: () -> Unit, onScheduleSaved: () -> Unit, blurAvailable: Boolean) =
        LampSheet(onDone, onScheduleSaved, blurAvailable)

    override fun onStartListening() {
        LampRepository.init(this)
        render()
        scope.launch {
            LampRepository.refresh()
            render()
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val s = LampRepository.state.value
        val link = LampRepository.link.value
        tile.icon = Icon.createWithResource(this, R.drawable.ic_bulb)
        tile.label = "Lâmpada"
        tile.state = if (s.on && link != LampLink.Offline) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = when {
            link == LampLink.NotSetUp -> "Não conectada"
            link == LampLink.Offline -> "Sem conexão"
            s.on -> "Ligada, ${s.brightness}%"
            else -> "Desligada"
        }
        tile.stateDescription = tile.subtitle
        tile.updateTile()
    }
}

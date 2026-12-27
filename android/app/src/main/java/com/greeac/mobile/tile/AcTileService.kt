package com.greeac.mobile.tile

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import androidx.compose.runtime.Composable
import com.greeac.mobile.AcRepository
import com.greeac.mobile.Link
import com.greeac.mobile.R
import com.greeac.mobile.ui.QsSheet
import com.greeac.mobile.ui.modeName
import kotlinx.coroutines.launch

/** Air conditioner tile. */
class AcTileService : PanelTileService() {
    override fun onCreate() {
        super.onCreate()
        AcRepository.init(this)
    }

    @Composable
    override fun Panel(onDone: () -> Unit, onScheduleSaved: () -> Unit, blurAvailable: Boolean) =
        QsSheet(onDone, onScheduleSaved, blurAvailable)

    override fun onStartListening() {
        render()
        scope.launch {
            AcRepository.refresh()
            render()
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val s = AcRepository.state.value
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        tile.label = "Ar-condicionado"
        tile.state = if (s.power) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = when {
            AcRepository.link.value == Link.Offline -> "Sem conexão"
            s.power -> "${modeName(s.mode)} · ${s.target}°"
            else -> "Desligado"
        }
        tile.stateDescription = tile.subtitle
        tile.updateTile()
    }
}

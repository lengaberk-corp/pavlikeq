package com.pavlikeq.equalizer.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.pavlikeq.equalizer.PavlikEqApp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.DspHealth
import com.pavlikeq.equalizer.dsp.DynamicsProcessingEngine

/**
 * Pure-Kotlin state snapshot for the Quick Settings tile.
 */
data class TileStateModel(
    val tileState: Int,
    val label: String,
    val subtitle: String,
    val contentDescription: String
)

/**
 * Pure-Kotlin mapper computing honest Quick Settings tile presentation.
 *
 * Guarantees the tile NEVER claims processing is ACTIVE when the DSP backend is
 * unavailable or degraded/failed.
 */
object TileStateMapper {
    fun map(
        appLabel: String,
        isEnabled: Boolean,
        isServiceRunning: Boolean,
        dspAvailable: Boolean?,
        dspHealth: DspHealth,
        activeProfileName: String?,
        activeLabelText: String,
        inactiveLabelText: String,
        unavailableLabelText: String,
        noProfileText: String
    ): TileStateModel {
        val profileSubtitle = activeProfileName?.takeIf { it.isNotBlank() } ?: noProfileText
        if (dspAvailable == false) {
            return TileStateModel(
                tileState = Tile.STATE_UNAVAILABLE,
                label = appLabel,
                subtitle = unavailableLabelText,
                contentDescription = "$appLabel. $unavailableLabelText"
            )
        }
        val effectiveActive = isEnabled && isServiceRunning && dspHealth != DspHealth.DEGRADED
        val state = if (effectiveActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val stateText = when {
            effectiveActive -> activeLabelText
            dspHealth == DspHealth.DEGRADED -> unavailableLabelText
            else -> inactiveLabelText
        }
        return TileStateModel(
            tileState = state,
            label = appLabel,
            subtitle = if (activeProfileName.isNullOrBlank()) "$stateText · $noProfileText" else "$stateText · $profileSubtitle",
            contentDescription = "$appLabel, $stateText, $profileSubtitle"
        )
    }
}

/**
 * Triggers lightweight on-demand Quick Settings tile refreshes whenever state changes
 * inside the app or service — without any persistent polling.
 */
object TileServiceUpdater {
    private const val TAG = "TileServiceUpdater"

    fun requestUpdate(context: Context) {
        try {
            val component = ComponentName(context, PavlikEqTileService::class.java)
            TileService.requestListeningState(context, component)
        } catch (e: Exception) {
            Log.d(TAG, "requestListeningState unavailable: ${e.message}")
        }
    }
}

/**
 * Android Quick Settings [TileService] for PavlikEQ.
 *
 * - Toggles equalizer processing directly from the notification shade.
 * - Shows real DSP processing state and the active device profile alias.
 * - Reflects in-app changes and handles service/process death gracefully.
 * - Never runs a persistent background polling loop.
 */
class PavlikEqTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? PavlikEqApp ?: return
        val store = app.settings
        val current = store.config.value
        val service = EqualizerService.running.value
        val dspAvailable = DynamicsProcessingEngine.queryPlatformSupport().first
        val health = service?.dspBackend?.health?.value ?: DspHealth.HEALTHY

        if (dspAvailable == false || health == DspHealth.DEGRADED) {
            syncTile()
            return
        }

        val targetEnabled = !(current.enabled && service != null)
        if (targetEnabled) {
            store.update(current.copy(enabled = true))
            val started = EqualizerService.startIfAllowed(this)
            if (!started) {
                Log.w("PavlikEqTileService", "Could not start foreground service from tile")
                syncTile(overrideEnabled = false)
                return
            }
        } else {
            store.update(current.copy(enabled = false))
        }
        syncTile(overrideEnabled = targetEnabled)
    }

    private fun syncTile(overrideEnabled: Boolean? = null) {
        val tile = qsTile ?: return
        val app = application as? PavlikEqApp ?: return
        val store = app.settings
        val service = EqualizerService.running.value
        val config = store.config.value
        val activeAlias = store.activeAlias()
        val dspAvailable = DynamicsProcessingEngine.queryPlatformSupport().first
        val health = service?.dspBackend?.health?.value ?: DspHealth.HEALTHY
        val isEnabled = overrideEnabled ?: config.enabled

        val resContext = app.localizedContext()
        val model = TileStateMapper.map(
            appLabel = resContext.getString(R.string.app_name),
            isEnabled = isEnabled,
            isServiceRunning = service != null || (overrideEnabled == true),
            dspAvailable = dspAvailable,
            dspHealth = health,
            activeProfileName = activeAlias?.displayName,
            activeLabelText = resContext.getString(R.string.tile_state_on),
            inactiveLabelText = resContext.getString(R.string.tile_state_off),
            unavailableLabelText = resContext.getString(R.string.tile_state_unavailable),
            noProfileText = resContext.getString(R.string.tile_no_profile)
        )

        tile.state = model.tileState
        tile.label = model.label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = model.subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = model.subtitle
        }
        tile.contentDescription = model.contentDescription
        tile.updateTile()
    }
}

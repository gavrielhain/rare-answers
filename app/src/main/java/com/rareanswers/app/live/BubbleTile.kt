package com.rareanswers.app.live

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Quick settings tile: turns the bubble on and off without leaving the browser. */
class BubbleTile : TileService() {
    private var job: Job? = null

    override fun onStartListening() {
        job = CoroutineScope(Dispatchers.Main).launch {
            LiveHub.bubbleOn.collect { on ->
                qsTile?.apply {
                    state = when {
                        !LiveHub.serviceConnected.value -> Tile.STATE_UNAVAILABLE
                        on -> Tile.STATE_ACTIVE
                        else -> Tile.STATE_INACTIVE
                    }
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        job?.cancel()
    }

    override fun onClick() {
        if (LiveHub.serviceConnected.value) LiveHub.bubbleOn.value = !LiveHub.bubbleOn.value
    }
}

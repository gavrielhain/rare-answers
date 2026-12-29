package com.rareanswers.app.live

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Quick settings tile: turns the bubble on and off without leaving the browser. */
class BubbleTile : TileService() {
    private var job: Job? = null

    override fun onStartListening() {
        job = CoroutineScope(Dispatchers.Main).launch {
            combine(LiveHub.bubbleOn, LiveHub.serviceConnected) { on, connected -> on to connected }.collect { (on, connected) ->
                qsTile?.apply {
                    state = when {
                        !connected -> Tile.STATE_UNAVAILABLE
                        on -> Tile.STATE_ACTIVE
                        else -> Tile.STATE_INACTIVE
                    }
                    subtitle = if (!connected) "צריך להפעיל נגישות" else if (on) "פועלת" else "כבויה"
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        job?.cancel()
    }

    override fun onClick() {
        Log.i("RareAnswers", "tile clicked, service connected=${LiveHub.serviceConnected.value}")
        if (LiveHub.serviceConnected.value) LiveHub.bubbleOn.value = !LiveHub.bubbleOn.value
    }
}

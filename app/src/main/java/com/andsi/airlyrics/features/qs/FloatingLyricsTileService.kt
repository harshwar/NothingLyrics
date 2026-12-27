package com.andsi.airlyrics.features.qs

import android.content.Intent
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.andsi.airlyrics.floating.FloatingLyricsService
import com.andsi.airlyrics.settings.store.QuickFloatingStore

class FloatingLyricsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(this, com.andsi.airlyrics.app.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivityAndCollapse(intent)
            return
        }
        val next = !QuickFloatingStore.isDesiredVisible(this)
        QuickFloatingStore.setDesiredVisible(this, next)
        val serviceIntent = Intent(this, FloatingLyricsService::class.java)
        if (next) {
            runCatching { startForegroundService(serviceIntent) }
        } else {
            runCatching { stopService(serviceIntent) }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val active = QuickFloatingStore.isDesiredVisible(this)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Nothing Lyrics"
        tile.subtitle = if (active) "Overlay On" else "Overlay Off"
        tile.updateTile()
    }
}

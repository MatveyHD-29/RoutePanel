package com.routepanel.android.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.routepanel.android.MainActivity

class RoutePanelTileService : TileService() {

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, RoutePanelTileService::class.java))
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val rt = RoutePanelVpnService.runtime.value
        if (rt.connected || rt.connecting) {
            RoutePanelVpnService.stop(applicationContext)
        } else {
            val prep = VpnService.prepare(applicationContext)
            if (prep == null) {
                RoutePanelVpnService.start(applicationContext)
            } else {
                val open = Intent(applicationContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("auto_connect", true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = android.app.PendingIntent.getActivity(
                        this, 0, open,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(open)
                }
            }
        }
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val rt = RoutePanelVpnService.runtime.value
        tile.state = if (rt.connected || rt.connecting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "RoutePanel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                rt.connected -> "Подключено"
                rt.connecting -> "Подключение…"
                else -> "Отключено"
            }
        }
        tile.updateTile()
    }
}

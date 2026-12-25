package com.v2gurd.app

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class VpnTile : TileService() {
    override fun onStartListening() = show(XrayVpnService.lastConnected)

    private fun show(on: Boolean) {
        qsTile?.apply { state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; updateTile() }
    }

    override fun onClick() {
        val service = Intent(this, XrayVpnService::class.java)
        if (XrayVpnService.lastConnected) {
            startService(service.setAction(XrayVpnService.ACTION_STOP)); show(false); return
        }
        val last = getSharedPreferences("v2", MODE_PRIVATE).getString("last", null)
        if (last == null || VpnService.prepare(this) != null) {
            val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            else @Suppress("DEPRECATION") startActivityAndCollapse(open)
            return
        }
        service.setAction(XrayVpnService.ACTION_START).putExtra(XrayVpnService.EXTRA_CONFIG, last)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        show(true)
    }
}

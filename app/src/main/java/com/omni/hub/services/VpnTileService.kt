package com.omni.hub.services

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.omni.hub.MainActivity
import com.omni.hub.api.HostBridgeImpl
import com.omni.hub.api.OmniLogger
import com.omni.hub.api.VpnDispatcher
import com.omni.hub.loader.PluginLoader

class VpnTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (!VpnDispatcher.isPrepared(this)) {
            Toast.makeText(this, "Grant VPN permission inside VPN app", Toast.LENGTH_SHORT).show()
            val intent = Intent(this, MainActivity::class.java).apply {
                putExtra("extra_open_plugin_id", "vpn")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = android.app.PendingIntent.getActivity(
                    this,
                    8849,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }

        try {
            val loaded = PluginLoader.loadFromDir(applicationContext, "vpn", "com.omni.plugin.vpn.VpnPlugin")
            val bridge = HostBridgeImpl(applicationContext, loaded.dataDir, "vpn") {}
            loaded.instance.onSystemEvent(
                "TOGGLE_VPN",
                mapOf("context" to applicationContext, "bridge" to bridge)
            )
            refreshTile()
        } catch (e: Exception) {
            OmniLogger.log("VPN_TILE_ERR", "Tile toggle failed: ${e.message}")
            Toast.makeText(this, "Install VPN module in Omni Hub first", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshTile() {
        val t = qsTile ?: return
        val active = VpnDispatcher.isServiceRunning()
        t.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "VPN"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            t.subtitle = if (active) "Active" else "Off"
        }
        t.updateTile()
    }
}
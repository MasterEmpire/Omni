package com.omni.hub.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.omni.hub.MainActivity
import com.omni.hub.api.HostBridgeImpl
import com.omni.hub.api.OmniLogger
import com.omni.hub.api.VpnDispatcher
import com.omni.hub.api.VpnServiceHandle
import com.omni.hub.api.VpnTunnelConfig
import com.omni.hub.loader.PluginLoader
import java.net.DatagramSocket
import java.net.Socket
import java.util.Locale

class OmniVpnService : VpnService(), VpnServiceHandle {

    override fun onCreate() {
        super.onCreate()
        try {
            createNotificationChannel()
            startForeground(NOTIFICATION_ID, buildNotification("VPN", "Firewall protection active"))
        } catch (e: Exception) {
            OmniLogger.log("VPN_SVC_WARN", "onCreate startForeground failed: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action

        if (action == ACTION_STOP_VPN) {
            OmniLogger.log("VPN_SVC", "Received ACTION_STOP_VPN")
            markVpnWantedFalse()
            clearPluginPendingNotification()
            VpnDispatcher.detachService()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent == null && !isVpnWanted()) {
            OmniLogger.log("VPN_SVC", "Sticky restart blocked (vpn_wanted=false)")
            clearPluginPendingNotification()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            createNotificationChannel()
            startForeground(NOTIFICATION_ID, buildNotification("VPN", "Firewall protection active"))
        } catch (e: Exception) {
            OmniLogger.log("VPN_SVC_WARN", "onStartCommand startForeground failed: ${e.message}")
        }

        VpnDispatcher.attachService(this)

        if (intent == null && VpnDispatcher.getListener() == null && isVpnWanted()) {
            OmniLogger.log("VPN_SVC", "Sticky restart detected; resuming wanted vpn plugin")
            try {
                val loaded = PluginLoader.loadFromDir(applicationContext, "vpn", "com.omni.plugin.vpn.VpnPlugin")
                val bridge = HostBridgeImpl(applicationContext, loaded.dataDir, "vpn") {}
                loaded.instance.onSystemEvent(
                    "VPN_AUTO_RESUME",
                    mapOf("context" to applicationContext, "bridge" to bridge)
                )
            } catch (e: Exception) {
                OmniLogger.log("VPN_SVC_ERR", "Sticky auto-resume failed: ${e.message}")
            }
        }

        return START_STICKY
    }

    private fun isVpnWanted(): Boolean {
        return try {
            getSharedPreferences("omni_vpn_prefs", Context.MODE_PRIVATE).getBoolean("vpn_wanted", false)
        } catch (_: Exception) {
            false
        }
    }

    private fun markVpnWantedFalse() {
        try {
            getSharedPreferences("omni_vpn_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("vpn_wanted", false)
                .apply()
        } catch (_: Exception) {}
    }

    private fun clearPluginPendingNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(8850)
        } catch (_: Exception) {}
    }

    override fun establish(config: VpnTunnelConfig): ParcelFileDescriptor? {
        val originalLocale = Locale.getDefault()
        val locales = mutableListOf(Locale.ENGLISH)
        Locale.getAvailableLocales()?.let { locales.addAll(it) }

        var attempt = 0
        while (true) {
            val builder = Builder()
            builder.setSession(config.sessionName)
            builder.setMtu(config.mtu)
            builder.addAddress(config.ipv4Address, config.ipv4Prefix)
            config.routesIpv4.forEach { (addr, prefix) ->
                builder.addRoute(addr, prefix)
            }
            if (!config.ipv6Address.isNullOrBlank()) {
                try {
                    builder.addAddress(config.ipv6Address, config.ipv6Prefix)
                    config.routesIpv6.forEach { (addr, prefix) ->
                        builder.addRoute(addr, prefix)
                    }
                } catch (e: Exception) {
                    OmniLogger.log("VPN_SVC_WARN", "IPv6 route setup skipped: ${e.message}")
                }
            }
            config.dnsServers.forEach { dns ->
                try { builder.addDnsServer(dns) } catch (_: Exception) {}
            }
            config.disallowedApps.forEach { pkg ->
                try { builder.addDisallowedApplication(pkg) } catch (_: Exception) {}
            }
            if (config.allowBypass) {
                try { builder.allowBypass() } catch (_: Exception) {}
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try { builder.setMetered(false) } catch (_: Exception) {}
            }

            try {
                val pfd = builder.establish()
                if (Locale.getDefault() != originalLocale) {
                    Locale.setDefault(originalLocale)
                }
                return pfd
            } catch (e: IllegalArgumentException) {
                if (attempt >= locales.size) {
                    Locale.setDefault(originalLocale)
                    OmniLogger.log("VPN_SVC_ERR", "establish IllegalArgumentException: ${e.message}")
                    return null
                }
                Locale.setDefault(locales[attempt])
                attempt++
            } catch (e: Exception) {
                Locale.setDefault(originalLocale)
                OmniLogger.log("VPN_SVC_ERR", "establish failed: ${e.message}")
                return null
            }
        }
    }

    override fun protectFd(fd: Int): Boolean = protect(fd)

    override fun protectSocket(socket: Socket): Boolean = protect(socket)

    override fun protectDatagram(socket: DatagramSocket): Boolean = protect(socket)

    override fun stopVpnService() {
        markVpnWantedFalse()
        clearPluginPendingNotification()
        VpnDispatcher.detachService()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        OmniLogger.log("VPN_SVC", "VPN revoked by OS or competing VPN")
        markVpnWantedFalse()
        clearPluginPendingNotification()
        VpnDispatcher.detachService()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        VpnDispatcher.detachService()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "VPN Firewall",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps local firewall tunnel active"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("extra_open_plugin_id", "vpn")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            this,
            8848,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "omni_vpn_channel"
        const val NOTIFICATION_ID = 8848
        const val ACTION_START_VPN = "com.omni.hub.action.START_VPN"
        const val ACTION_STOP_VPN = "com.omni.hub.action.STOP_VPN"
    }
}
package com.omni.hub.api

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.net.DatagramSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

data class VpnTunnelConfig(
    val sessionName: String = "VPN",
    val ipv4Address: String = "10.0.8.1",
    val ipv4Prefix: Int = 32,
    val ipv6Address: String? = "fd00:1:fd00:1:fd00:1:fd00:1",
    val ipv6Prefix: Int = 128,
    val mtu: Int = 30000,
    val routesIpv4: List<Pair<String, Int>> = listOf("0.0.0.0" to 0),
    val routesIpv6: List<Pair<String, Int>> = listOf("::" to 0),
    val dnsServers: List<String> = emptyList(),
    val disallowedApps: List<String> = emptyList(),
    val allowBypass: Boolean = false
)

interface VpnServiceHandle {
    fun establish(config: VpnTunnelConfig): ParcelFileDescriptor?
    fun protectFd(fd: Int): Boolean
    fun protectSocket(socket: Socket): Boolean
    fun protectDatagram(socket: DatagramSocket): Boolean
    fun stopVpnService()
}

interface VpnSessionListener {
    fun onVpnHandleReady(handle: VpnServiceHandle)
    fun onVpnRevoked()
}

object VpnConsentDispatcher {
    private val launchers = ConcurrentHashMap<Int, (Intent, (Int) -> Unit) -> Unit>()
    private val ownerOrder = Collections.synchronizedList(mutableListOf<Int>())
    @Volatile private var activeOwnerId: Int = 0

    fun registerLauncher(owner: Any, block: (Intent, (Int) -> Unit) -> Unit) {
        val key = System.identityHashCode(owner)
        launchers[key] = block
        synchronized(ownerOrder) {
            ownerOrder.remove(key)
            ownerOrder.add(key)
        }
        activeOwnerId = key
    }

    fun setActiveOwner(owner: Any) {
        val key = System.identityHashCode(owner)
        if (launchers.containsKey(key)) {
            activeOwnerId = key
        }
    }

    fun unregisterLauncher(owner: Any) {
        val key = System.identityHashCode(owner)
        launchers.remove(key)
        synchronized(ownerOrder) {
            ownerOrder.remove(key)
            if (activeOwnerId == key) {
                activeOwnerId = ownerOrder.lastOrNull() ?: 0
            }
        }
    }

    fun requestConsent(prepareIntent: Intent, callback: (Boolean) -> Unit) {
        val launcher = launchers[activeOwnerId] ?: synchronized(ownerOrder) {
            ownerOrder.lastOrNull()?.let { launchers[it] }
        }
        if (launcher != null) {
            Handler(Looper.getMainLooper()).post {
                launcher(prepareIntent) { resultCode ->
                    callback(resultCode == Activity.RESULT_OK)
                }
            }
        } else {
            Handler(Looper.getMainLooper()).post {
                callback(false)
            }
        }
    }
}

object VpnDispatcher {
    @Volatile
    private var activeHandle: VpnServiceHandle? = null

    @Volatile
    private var listener: VpnSessionListener? = null

    private val pendingReadyCallbacks = Collections.synchronizedList(mutableListOf<(VpnServiceHandle?) -> Unit>())

    fun setListener(sessionListener: VpnSessionListener?) {
        listener = sessionListener
    }

    fun getListener(): VpnSessionListener? = listener

    fun isServiceRunning(): Boolean = activeHandle != null

    fun getActiveHandle(): VpnServiceHandle? = activeHandle

    fun attachService(handle: VpnServiceHandle) {
        activeHandle = handle
        OmniLogger.log("VPN_BRIDGE", "OmniVpnService attached to VpnDispatcher")
        val waiters = synchronized(pendingReadyCallbacks) {
            val copy = pendingReadyCallbacks.toList()
            pendingReadyCallbacks.clear()
            copy
        }
        Handler(Looper.getMainLooper()).post {
            waiters.forEach { cb ->
                try { cb(handle) } catch (_: Exception) {}
            }
            try { listener?.onVpnHandleReady(handle) } catch (_: Exception) {}
        }
    }

    fun detachService() {
        val hadHandle = activeHandle != null
        activeHandle = null
        val waiters = synchronized(pendingReadyCallbacks) {
            val copy = pendingReadyCallbacks.toList()
            pendingReadyCallbacks.clear()
            copy
        }
        if (hadHandle || waiters.isNotEmpty()) {
            OmniLogger.log("VPN_BRIDGE", "OmniVpnService detached from VpnDispatcher")
            Handler(Looper.getMainLooper()).post {
                waiters.forEach { cb ->
                    try { cb(null) } catch (_: Exception) {}
                }
                if (hadHandle) {
                    try { listener?.onVpnRevoked() } catch (_: Exception) {}
                }
            }
        }
    }

    fun isPrepared(context: Context): Boolean {
        return try {
            VpnService.prepare(context) == null
        } catch (_: Exception) {
            false
        }
    }

    fun prepare(context: Context, onResult: (Boolean) -> Unit) {
        val prepareIntent = try {
            VpnService.prepare(context)
        } catch (e: Exception) {
            OmniLogger.log("VPN_BRIDGE_ERR", "VpnService.prepare failed: ${e.message}")
            Handler(Looper.getMainLooper()).post { onResult(false) }
            return
        }
        if (prepareIntent == null) {
            Handler(Looper.getMainLooper()).post { onResult(true) }
        } else {
            VpnConsentDispatcher.requestConsent(prepareIntent, onResult)
        }
    }

    fun startService(context: Context, onReady: (VpnServiceHandle?) -> Unit) {
        val existing = activeHandle
        if (existing != null) {
            Handler(Looper.getMainLooper()).post { onReady(existing) }
            return
        }
        pendingReadyCallbacks.add(onReady)
        try {
            val intent = Intent().apply {
                setClassName(context.packageName, "com.omni.hub.services.OmniVpnService")
                action = "com.omni.hub.action.START_VPN"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            OmniLogger.log("VPN_BRIDGE_ERR", "Failed starting OmniVpnService: ${e.message}")
            pendingReadyCallbacks.remove(onReady)
            Handler(Looper.getMainLooper()).post { onReady(null) }
        }
    }

    fun stopService(context: Context) {
        val waiters = synchronized(pendingReadyCallbacks) {
            val copy = pendingReadyCallbacks.toList()
            pendingReadyCallbacks.clear()
            copy
        }
        if (waiters.isNotEmpty()) {
            Handler(Looper.getMainLooper()).post {
                waiters.forEach { cb -> try { cb(null) } catch (_: Exception) {} }
            }
        }
        val handle = activeHandle
        if (handle != null) {
            try {
                handle.stopVpnService()
                return
            } catch (_: Exception) {}
        }
        try {
            val intent = Intent().apply {
                setClassName(context.packageName, "com.omni.hub.services.OmniVpnService")
                action = "com.omni.hub.action.STOP_VPN"
            }
            context.startService(intent)
        } catch (e: Exception) {
            OmniLogger.log("VPN_BRIDGE_ERR", "Failed stopping OmniVpnService: ${e.message}")
        }
    }

    fun protectFd(fd: Int): Boolean = activeHandle?.protectFd(fd) ?: false
    fun protectSocket(socket: Socket): Boolean = activeHandle?.protectSocket(socket) ?: false
    fun protectDatagram(socket: DatagramSocket): Boolean = activeHandle?.protectDatagram(socket) ?: false
}
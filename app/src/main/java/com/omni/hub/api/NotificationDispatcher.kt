package com.omni.hub.api

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class ReplyActionTarget(
    val pendingIntent: PendingIntent,
    val remoteInputs: Array<RemoteInput>
)

object NotificationDispatcher {
    @Volatile
    private var activeService: NotificationListenerService? = null

    private const val MAX_HISTORY = 250
    private val history = Collections.synchronizedList(mutableListOf<JSONObject>())
    private val replyTargets = ConcurrentHashMap<String, ReplyActionTarget>()

    private val isoFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    }

    fun setService(service: NotificationListenerService?) {
        activeService = service
        OmniLogger.log("NOTIF", if (service != null) "OmniNotificationService attached" else "OmniNotificationService detached")
    }

    fun isServiceActive(context: Context): Boolean {
        if (activeService != null) return true
        return try {
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
            val cn = ComponentName(context.packageName, "com.omni.hub.services.OmniNotificationService").flattenToString()
            enabled.contains(cn) || enabled.contains(context.packageName + "/com.omni.hub.services.OmniNotificationService")
        } catch (_: Exception) {
            false
        }
    }

    fun openNotificationListenerSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun onNotificationPosted(context: Context, sbn: StatusBarNotification) {
        try {
            val obj = serializeSbn(context, sbn) ?: return
            synchronized(history) {
                history.removeAll { it.optString("key") == obj.optString("key") && it.optLong("ts") == obj.optLong("ts") }
                history.add(0, obj)
                if (history.size > MAX_HISTORY) {
                    history.removeAt(history.lastIndex)
                }
            }
        } catch (_: Exception) {}
    }

    fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        replyTargets.remove(key)
    }

    fun snapshotActive(context: Context) {
        val svc = activeService ?: return
        try {
            val current = svc.activeNotifications ?: return
            current.forEach { onNotificationPosted(context, it) }
        } catch (_: Exception) {}
    }

    fun getNotificationsJson(
        context: Context,
        activeOnly: Boolean = false,
        packageOrAppQuery: String = "",
        keyword: String = "",
        limit: Int = 40
    ): String {
        val qApp = packageOrAppQuery.trim().lowercase()
        val qKw = keyword.trim().lowercase()
        val maxItems = limit.coerceIn(1, 200)

        val sourceList: List<JSONObject> = if (activeOnly) {
            val svc = activeService
            if (svc != null) {
                try {
                    (svc.activeNotifications ?: emptyArray()).mapNotNull { serializeSbn(context, it) }
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }
        } else {
            val svc = activeService
            if (svc != null && history.isEmpty()) {
                snapshotActive(context)
            }
            synchronized(history) { history.toList() }
        }

        val out = JSONArray()
        for (item in sourceList) {
            val pkg = item.optString("package", "").lowercase()
            val app = item.optString("app", "").lowercase()
            val title = item.optString("title", "").lowercase()
            val text = item.optString("text", "").lowercase()
            val bigText = item.optString("big_text", "").lowercase()

            if (qApp.isNotEmpty() && !pkg.contains(qApp) && !app.contains(qApp)) continue
            if (qKw.isNotEmpty() && !title.contains(qKw) && !text.contains(qKw) && !bigText.contains(qKw)) continue

            out.put(item)
            if (out.length() >= maxItems) break
        }
        return out.toString()
    }

    fun replyToNotification(context: Context, key: String, replyText: String): Boolean {
        val target = replyTargets[key] ?: return false
        return try {
            val fillIn = Intent()
            val results = Bundle()
            target.remoteInputs.forEach { ri ->
                results.putCharSequence(ri.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(target.remoteInputs, fillIn, results)
            target.pendingIntent.send(context, 0, fillIn)
            true
        } catch (e: Exception) {
            OmniLogger.log("NOTIF_ERR", "Reply failed for $key: ${e.message}")
            false
        }
    }

    fun dismissNotification(key: String): Boolean {
        val svc = activeService ?: return false
        return try {
            svc.cancelNotification(key)
            replyTargets.remove(key)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun dismissAllNotifications(): Boolean {
        val svc = activeService ?: return false
        return try {
            svc.cancelAllNotifications()
            replyTargets.clear()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun serializeSbn(context: Context, sbn: StatusBarNotification): JSONObject? {
        val notif = sbn.notification ?: return null
        val extras = notif.extras ?: Bundle()
        val pkg = sbn.packageName ?: return null
        val pm = context.packageManager
        val appLabel = try {
            val ai = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, android.content.pm.PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            pkg
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        // Cache inline RemoteInput reply action if present
        var canReply = false
        notif.actions?.forEach { act ->
            val ris = act.remoteInputs
            if (ris != null && ris.isNotEmpty() && act.actionIntent != null) {
                replyTargets[sbn.key] = ReplyActionTarget(act.actionIntent, ris)
                canReply = true
            }
        }

        val ts = sbn.postTime
        val timeIso = isoFormat.get()?.format(Date(ts)) ?: ts.toString()

        return JSONObject().apply {
            put("key", sbn.key)
            put("package", pkg)
            put("app", appLabel)
            put("title", title)
            put("text", text)
            if (bigText.isNotBlank() && bigText != text) put("big_text", bigText)
            if (subText.isNotBlank()) put("sub_text", subText)
            put("ts", ts)
            put("time_iso", timeIso)
            put("ongoing", sbn.isOngoing)
            put("can_reply", canReply)
        }
    }
}
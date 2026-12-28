package com.omni.hub.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.omni.hub.MainActivity
import com.omni.hub.R
import org.json.JSONArray
import org.json.JSONObject

object ZeroChatStore {
    const val PREFS_NAME = "zero_chat_prefs"
    const val KEY_FCM_TOKEN = "fcm_token"
    const val KEY_TOKEN_UPDATED_AT = "token_updated_at"
    const val KEY_TOKEN_ERROR = "token_error"
    const val KEY_INBOX_JSON = "inbox_json"
    const val ACTION_EVENT = "com.omni.hub.ZERO_CHAT_EVENT"
    const val ACTION_REFRESH_TOKEN = "com.omni.hub.action.ZERO_CHAT_REFRESH_TOKEN"
    private const val CHANNEL_ID = "zero_chat_channel"
    private const val MAX_INBOX_ITEMS = 100

    fun saveToken(context: Context, token: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_FCM_TOKEN, token)
            .putLong(KEY_TOKEN_UPDATED_AT, System.currentTimeMillis())
            .remove(KEY_TOKEN_ERROR)
            .apply()
        notifyPlugin(context)
    }

    fun saveTokenError(context: Context, error: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_TOKEN_ERROR, error)
            .apply()
        notifyPlugin(context)
    }

    fun appendIncomingMessage(
        context: Context,
        id: String,
        senderName: String,
        body: String,
        transport: String,
        tsMillis: Long,
        senderDeviceId: String = "",
        isTruncated: Boolean = false,
        byteSize: Int = 0
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = try {
            JSONArray(prefs.getString(KEY_INBOX_JSON, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }

        val updated = JSONArray()
        val item = JSONObject().apply {
            put("id", id)
            put("sender_name", senderName)
            put("sender_device_id", senderDeviceId)
            put("body", body)
            put("transport", transport)
            put("ts", tsMillis)
            put("received_at", System.currentTimeMillis())
            put("is_truncated", isTruncated)
            put("byte_size", byteSize)
        }
        updated.put(item)

        val limit = minOf(existing.length(), MAX_INBOX_ITEMS - 1)
        for (i in 0 until limit) {
            updated.put(existing.get(i))
        }

        prefs.edit().putString(KEY_INBOX_JSON, updated.toString()).apply()
        notifyPlugin(context)
        showNotification(context, senderName, body, id.hashCode())
    }

    fun notifyPlugin(context: Context) {
        val intent = Intent(ACTION_EVENT).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }

    private fun showNotification(context: Context, title: String, body: String, notifId: Int) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Zero Chat Messages",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Zero-balance incoming FCM messages"
                }
                nm.createNotificationChannel(channel)
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(notifId, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet; message is still saved in local inbox
        } catch (_: Exception) {
            // Keep service resilient
        }
    }
}

class ZeroChatFcmService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        ZeroChatStore.saveToken(applicationContext, token)
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val data = remoteMessage.data
        val body = data["body"]
            ?: remoteMessage.notification?.body
            ?: return

        val id = data["id"] ?: remoteMessage.messageId ?: System.currentTimeMillis().toString()
        val sender = data["sender_name"]
            ?: remoteMessage.notification?.title
            ?: "Zero Chat"
        val transport = data["transport"] ?: "fcm_console"
        val ts = data["ts"]?.toLongOrNull() ?: System.currentTimeMillis()
        val senderDeviceId = data["sender_device_id"] ?: ""
        val isTruncated = data["is_truncated"] == "true"
        val byteSize = data["byte_size"]?.toIntOrNull() ?: body.toByteArray(Charsets.UTF_8).size

        ZeroChatStore.appendIncomingMessage(
            context = applicationContext,
            id = id,
            senderName = sender,
            body = body,
            transport = transport,
            tsMillis = ts,
            senderDeviceId = senderDeviceId,
            isTruncated = isTruncated,
            byteSize = byteSize
        )
    }
}

class ZeroChatTokenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ZeroChatStore.ACTION_REFRESH_TOKEN) return
        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        try {
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token ->
                    ZeroChatStore.saveToken(appCtx, token)
                    pendingResult.finish()
                }
                .addOnFailureListener { err ->
                    ZeroChatStore.saveTokenError(appCtx, err.message ?: "Failed to fetch FCM token")
                    pendingResult.finish()
                }
        } catch (e: Exception) {
            ZeroChatStore.saveTokenError(appCtx, e.message ?: "Firebase not initialized")
            pendingResult.finish()
        }
    }
}
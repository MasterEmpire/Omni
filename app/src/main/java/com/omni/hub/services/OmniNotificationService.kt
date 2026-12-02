package com.omni.hub.services

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.omni.hub.api.NotificationDispatcher

class OmniNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationDispatcher.setService(this)
        NotificationDispatcher.snapshotActive(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) {
            NotificationDispatcher.setService(this)
            NotificationDispatcher.onNotificationPosted(this, sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        NotificationDispatcher.onNotificationRemoved(sbn)
    }

    override fun onListenerDisconnected() {
        NotificationDispatcher.setService(null)
        super.onListenerDisconnected()
    }
}
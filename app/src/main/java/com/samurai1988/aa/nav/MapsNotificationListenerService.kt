package com.samurai1988.aa.nav

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.samurai1988.aa.data.ExternalNavInfo
import com.samurai1988.aa.sensors.SamuraiSensorEngine

/**
 * Legge in sola lettura SOLO la notifica persistente di Google Maps quando
 * l'utente ha realmente impostato una destinazione e avviato la navigazione.
 * Se Google Maps non sta navigando, il banner sulla plancia resta nascosto.
 */
class MapsNotificationListenerService : NotificationListenerService() {

    private val mapsPackage = "com.google.android.apps.maps"

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != mapsPackage) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val isOngoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

        if (isOngoing && (title.isNotEmpty() || text.isNotEmpty())) {
            SamuraiSensorEngine.updateExternalNav(
                ExternalNavInfo(active = true, title = title, text = text)
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != mapsPackage) return
        SamuraiSensorEngine.updateExternalNav(ExternalNavInfo(active = false))
    }
}

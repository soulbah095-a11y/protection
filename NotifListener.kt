package com.protection.app

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Lit les notifications de Max it / Orange (une opération = une seule ligne, même vue par SMS). */
class NotifListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { "" }
        val ok = pkg.contains("orange", true) || pkg.contains("maxit", true) ||
            label.contains("max it", true) || label.contains("orange", true)
        if (!ok) return
        val e = sbn.notification.extras
        val txt = listOfNotNull(
            e.getCharSequence("android.title"), e.getCharSequence("android.text"), e.getCharSequence("android.bigText")
        ).joinToString(" ")
        if (txt.isNotBlank()) Ingest.handle(applicationContext, txt, sbn.postTime, "notif")
    }
}

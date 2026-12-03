package com.protection.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Se relance chaque minute et au redémarrage : horaires et verrous toujours réappliqués. */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Lockdown.enforce(context)
        schedule(context)
    }

    companion object {
        fun schedule(c: Context) {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                c, 0, Intent("com.protection.app.TICK").setPackage(c.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val at = System.currentTimeMillis() + 60_000L
            // setAlarmClock : fonctionne en veille sans permission spéciale
            try {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, pi), pi)
            } catch (e: SecurityException) {
                try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) } catch (e2: Exception) { }
            }
        }
    }
}

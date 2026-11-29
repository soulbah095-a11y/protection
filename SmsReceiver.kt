package com.protection.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/** Reçoit les SMS de confirmation Orange Money / Max it (y compris après un code USSD). */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        // Un SMS long arrive en plusieurs morceaux : on les recolle par expéditeur.
        parts.groupBy { it.originatingAddress ?: "" }.forEach { (sender, msgs) ->
            val body = msgs.joinToString("") { it.messageBody ?: "" }
            Ingest.sms(context, sender, body, msgs.first().timestampMillis)
        }
    }
}

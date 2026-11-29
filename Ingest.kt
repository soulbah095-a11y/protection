package com.protection.app

import android.content.Context
import android.provider.Telephony

/** Point d'entrée unique : SMS, notifications Max it, import de l'historique. */
object Ingest {

    private fun looksLikeOM(sender: String, body: String): Boolean {
        val s = sender.lowercase(); val b = body.lowercase()
        return s.contains("orange") || s.contains("maxit") || s.contains("max it") || s == "om" ||
            b.contains("orange money") || b.contains("max it") || b.contains("maxit")
    }

    /** Numéro -> indice du compte/ami (les 5 numéros saisis dans l'appli), ou -1 si inconnu. */
    fun circuitOf(c: Context, party: String?): Int {
        if (party == null || party.isEmpty() || !party.all { it.isDigit() }) return -1
        val want = party.takeLast(9)
        return Config.accounts(c).indexOfFirst { it.filter { d -> d.isDigit() }.takeLast(9) == want }
    }

    fun handle(c: Context, body: String, ts: Long, source: String): Boolean {
        var p = Parser.parse(body) ?: return false
        val circuit = circuitOf(c, p.party)
        p = when {
            circuit >= 0 && p.nature == "transfert" -> p.copy(nature = "envoi_ami", certain = true)
            circuit >= 0 && (p.nature == "entrant" || p.nature == "depot_recu") ->
                p.copy(nature = "retour_ami", certain = true)
            else -> p
        }
        return TxDb(c).insert(p, ts, source, body, circuit)
    }

    fun sms(c: Context, sender: String, body: String, ts: Long) {
        if (looksLikeOM(sender, body)) handle(c, body, ts, "sms")
    }

    /** Relit les anciens SMS de la boîte de réception (au plus 2000). */
    fun importInbox(c: Context): Int {
        var n = 0
        try {
            c.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                null, null, "date DESC LIMIT 2000"
            )?.use {
                while (it.moveToNext()) {
                    val a = it.getString(0) ?: ""; val b = it.getString(1) ?: ""
                    if (looksLikeOM(a, b) && handle(c, b, it.getLong(2), "sms")) n++
                }
            }
        } catch (e: SecurityException) { }
        return n
    }
}

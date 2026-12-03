package com.protection.app

import android.content.Context
import java.util.Calendar

/**
 * Règle 60/40 : au plus 40 % des gains nets peuvent être consommés, chaque jour ET chaque mois.
 * TOUTES les dépenses comptent dans ces 40 % (retraits, paiements, achats de pass, envois vers numéros inconnus,
 * frais compris). Il n'y a pas d'autre plafond.
 *
 * - Argent envoyé aux amis = capital engagé (ni dépense, ni perte comptée tout de suite).
 * - Argent revenu (amis ou GeniusBet) : sert d'abord à récupérer ce capital ; seul le surplus est un GAIN.
 * - Les sommes « à classer » ne sont JAMAIS des gains. Le budget non utilisé n'est jamais reporté.
 */
object Finance {
    const val SHARE_PCT = 40
    const val OBSERVE_DAYS = 3      // 3 premiers jours : tout est calculé et affiché, rien n'est bloqué

    data class State(
        val gainDay: Long, val gainMonth: Long, val gainTotal: Long,
        val spentDay: Long, val spentMonth: Long, val spentTotal: Long,
        val capital: Long,
        val budgetDay: Long, val budgetMonth: Long, val remaining: Long
    )

    fun compute(c: Context): State {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val d0 = cal.timeInMillis
        cal.set(Calendar.DAY_OF_MONTH, 1)
        val m0 = cal.timeInMillis

        var capital = 0L
        var gD = 0L; var gM = 0L; var gT = 0L
        var sD = 0L; var sM = 0L; var sT = 0L
        for (r in TxDb(c).allAsc()) {
            when (r.nature) {
                "envoi_ami" -> capital += r.amount + r.fee
                "retour_ami", "retrait_bet" -> {
                    val received = maxOf(0L, r.amount - (if (r.nature == "retrait_bet") r.fee else 0L))
                    val recovered = minOf(capital, received)
                    capital -= recovered
                    val gain = received - recovered
                    gT += gain
                    if (r.ts >= m0) gM += gain
                    if (r.ts >= d0) gD += gain
                }
                "retrait", "paiement", "transfert" -> {
                    val out = r.amount + r.fee
                    sT += out
                    if (r.ts >= m0) sM += out
                    if (r.ts >= d0) sD += out
                }
            }
        }
        val bD = gD * SHARE_PCT / 100
        val bM = gM * SHARE_PCT / 100
        val remaining = maxOf(0L, minOf(bD - sD, bM - sM))
        return State(gD, gM, gT, sD, sM, sT, capital, bD, bM, remaining)
    }

    fun observing(c: Context): Boolean {
        val start = Config.endMs(c) - Lockdown.COMMIT_DAYS * 86_400_000L
        return System.currentTimeMillis() < start + OBSERVE_DAYS * 86_400_000L
    }

    /** Budget de 40 % épuisé (jour ou mois) : Max it suspendu, USSD fermé. */
    fun shouldBlock(c: Context, st: State = compute(c)): Boolean =
        Config.endMs(c) > 0 && !observing(c) && st.remaining <= 0
}

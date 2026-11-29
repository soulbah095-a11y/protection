package com.protection.app

import android.content.Context
import java.util.Calendar

/**
 * Règle 60/40 : au plus 40 % des gains nets peuvent être consommés, chaque jour ET chaque mois,
 * avec en plus au plus 2 opérations et 5 000 GNF par jour (sous-limites, jamais un budget en plus).
 *
 * Calcul sur les mouvements réels :
 * - Argent envoyé aux amis = capital engagé (ce n'est ni une dépense ni une perte comptée tout de suite).
 * - Argent revenu (amis ou GeniusBet) : sert d'abord à récupérer le capital engagé ; seul le surplus est un GAIN.
 *   Un transfert entre circuits n'est donc jamais un gain à lui seul.
 * - Dépenses = retraits chez un agent, paiements, envois vers des numéros inconnus (frais compris).
 * - Les sommes « à classer » (reçues d'un numéro inconnu) ne sont JAMAIS des gains.
 * - Le budget non utilisé n'est pas reporté et n'est jamais un nouveau gain.
 */
object Finance {
    const val SHARE_PCT = 40
    const val DAY_OPS = 2
    const val DAY_CAP = 5_000L
    const val OBSERVE_DAYS = 3      // 3 premiers jours : tout est calculé et affiché, rien n'est bloqué

    data class State(
        val gainDay: Long, val gainMonth: Long, val gainTotal: Long,
        val spentDay: Long, val spentMonth: Long, val spentTotal: Long,
        val opsDay: Int, val capital: Long,
        val budgetDay: Long, val budgetMonth: Long,
        val remaining: Long, val opsLeft: Int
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
        var ops = 0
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
                    if (r.ts >= d0) { sD += out; ops++ }
                }
            }
        }
        val bD = gD * SHARE_PCT / 100
        val bM = gM * SHARE_PCT / 100
        val remaining = maxOf(0L, minOf(bD - sD, DAY_CAP - sD, bM - sM))
        return State(gD, gM, gT, sD, sM, sT, ops, capital, bD, bM, remaining, maxOf(0, DAY_OPS - ops))
    }

    fun observing(c: Context): Boolean {
        val start = Config.endMs(c) - Lockdown.COMMIT_DAYS * 86_400_000L
        return System.currentTimeMillis() < start + OBSERVE_DAYS * 86_400_000L
    }

    /** Max it est suspendu quand une limite du jour ou du mois est atteinte. */
    fun shouldBlock(c: Context, st: State = compute(c)): Boolean =
        Config.endMs(c) > 0 && !observing(c) && (st.remaining <= 0 || st.opsLeft <= 0)
}

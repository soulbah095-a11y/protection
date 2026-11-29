package com.protection.app

/**
 * Analyse un message Orange Money / Max it.
 * Calibré sur de vrais SMS : envoi, retrait chez un agent, paiement marchand, dépôt reçu
 * (y compris « de la part de ... Genuis Bet » = argent récupéré de GeniusBet).
 * Tout message non reconnu est marqué « incertain » et ne compte JAMAIS comme gain disponible.
 */
object Parser {

    data class Parsed(
        val amount: Long,
        val fee: Long,
        val nature: String,   // transfert | retrait | paiement | retrait_bet | depot_recu | entrant | inconnu
        val balance: Long?,
        val txId: String?,
        val party: String?,   // numéro destinataire / agent, ou nom de l'expéditeur / du marchand
        val certain: Boolean
    )

    private val I = RegexOption.IGNORE_CASE
    private val amountRe = Regex("""(\d[\d\s\u00A0.,]*)\s*(?:GNF|FG)\b""", I)
    private val feeRe = Regex("""frais[^\d]{0,6}(\d[\d\s\u00A0.,]*)""", I)
    private val balanceRe = Regex("""solde[^\d]{0,25}(\d[\d\s\u00A0.,]*)""", I)
    private val idRe = Regex("""(?:\bid\b|\bref(?:[ée]rence)?\b)\s*:?\s*([A-Z0-9][A-Z0-9.\-]{5,})""", I)
    private val toRe = Regex("""vers le\s*(\d{8,12})""", I)
    private val byRe = Regex("""[ée]mis par le\s*(\d{8,12})""", I)
    private val fromRe = Regex("""de la part de\s+(.+?)\s+est\b""", I)
    private val shopRe = Regex("""chez\s+(.+?)\.?\s*frais""", I)
    private val numRe = Regex("""\b(6\d{8})\b""")
    private val partOfRe = Regex("""de la part (?:du|de)\s*(\d{8,12})""", I)
    private val betRe = Regex("""gen[iu]{1,2}s\s*bet""", I)

    private fun toLong(raw: String): Long? {
        var t = raw.trim().replace('\u00A0', ' ')
        if (Regex("""^\d+[.,]\d{2}$""").matches(t)) t = t.dropLast(3)      // 8000.00 -> 8000
        return t.filter { it.isDigit() }.toLongOrNull()
    }

    fun parse(body: String): Parsed? {
        val text = body.replace("\n", " ")
        val low = text.lowercase()
        val amount = amountRe.find(text)?.groupValues?.get(1)?.let { toLong(it) } ?: return null
        if (amount <= 0) return null

        val fee = feeRe.find(text)?.groupValues?.get(1)?.let { toLong(it) } ?: 0L
        val balance = balanceRe.find(text)?.groupValues?.get(1)?.let { toLong(it) }
        val txId = idRe.find(text)?.groupValues?.get(1)?.trimEnd('.', '-')

        var party: String? = null
        val nature = when {
            "retrait de" in low -> { party = byRe.find(text)?.groupValues?.get(1); "retrait" }
            "envoi de" in low -> { party = toRe.find(text)?.groupValues?.get(1); "transfert" }
            "paiement" in low -> { party = shopRe.find(text)?.groupValues?.get(1); "paiement" }
            "reception de" in low || "réception de" in low -> {
                party = partOfRe.find(text)?.groupValues?.get(1) ?: numRe.find(text)?.groupValues?.get(1); "entrant"
            }
            "dépôt" in low || "depot" in low -> {
                party = fromRe.find(text)?.groupValues?.get(1) ?: numRe.find(text)?.groupValues?.get(1)
                if (betRe.containsMatchIn(low)) "retrait_bet" else "depot_recu"
            }
            "vous avez reçu" in low || "vous avez recu" in low || "reçu de" in low || "recu de" in low -> {
                party = numRe.find(text)?.groupValues?.get(1); "entrant"
            }
            else -> "inconnu"
        }
        // Certain : mouvement clairement identifié. Les sommes reçues d'un tiers restent à classer
        // (gain, dépôt d'un ami ou remboursement ?) : incertain tant que ce n'est pas tranché.
        val certain = nature in setOf("retrait", "paiement", "retrait_bet")   // envois : certains seulement si le numéro est connu (voir Ingest)
        return Parsed(amount, fee, nature, balance, txId, party, certain)
    }
}

package com.protection.app

import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Stockage privé de l'appli (réglages validés + coffre du mot de passe). */
object Config {
    private fun p(c: Context): SharedPreferences =
        c.createDeviceProtectedStorageContext().getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun endMs(c: Context) = p(c).getLong("end", 0L)
    fun packages(c: Context): Set<String> = p(c).getStringSet("pkgs", emptySet()) ?: emptySet()
    fun dnsHost(c: Context) = p(c).getString("dns", "") ?: ""
    fun vault(c: Context): String? = p(c).getString("vault", null)

    /** Identifiants des comptes GeniusBet (texte reconnu à l'écran). */
    fun accounts(c: Context): List<String> =
        (p(c).getString("accts", "") ?: "").split("\n").filter { it.isNotBlank() }

    private fun rollover(c: Context) {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val sp = p(c)
        if (sp.getString("uday", "") != today) {
            val e = sp.edit().putString("uday", today)
            for (i in 0..11) e.putInt("u$i", 0)
            for (i in 0..4) e.putLong("dep$i", 0L)
            e.apply()
        }
    }
    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    /** Site entièrement bloqué pour aujourd'hui (punition). */
    fun siteBlockedToday(c: Context) = p(c).getString("siteblock", "") == today()
    fun blockSiteToday(c: Context) { p(c).edit().putString("siteblock", today()).apply() }
    /** Verrouillage du téléphone en cours jusqu'à cette heure (ms). */
    fun lockUntil(c: Context) = p(c).getLong("lockuntil", 0L)
    fun setLockUntil(c: Context, t: Long) { p(c).edit().putLong("lockuntil", t).apply() }

    /** Dernière seconde où GeniusBet était affiché : sert à verrouiller le choix de compte pendant l'usage. */
    fun lastOnGenius(c: Context) = p(c).getLong("lastgen", 0L)
    fun markOnGenius(c: Context) { p(c).edit().putLong("lastgen", System.currentTimeMillis()).apply() }

    /** Dépôts GeniusBet comptés aujourd'hui pour un compte (GNF). */
    fun deposited(c: Context, i: Int): Long { rollover(c); return p(c).getLong("dep$i", 0L) }
    fun addDeposit(c: Context, i: Int, amount: Long) {
        rollover(c); val sp = p(c); sp.edit().putLong("dep$i", sp.getLong("dep$i", 0L) + amount).apply()
    }

    fun current(c: Context) = p(c).getInt("cur", -1)
    fun setCurrent(c: Context, i: Int) { p(c).edit().putInt("cur", i).apply() }

    /** Secondes utilisées aujourd'hui : comptes 0..4, 5 = non reconnu, 7..11 = temps de grâce de chaque compte épuisé. */
    fun used(c: Context, i: Int): Int { rollover(c); return p(c).getInt("u$i", 0) }
    fun addUsed(c: Context, i: Int, sec: Int) {
        rollover(c); val sp = p(c); sp.edit().putInt("u$i", sp.getInt("u$i", 0) + sec).apply()
    }

    /** Format "2:18-20;7:18-20" = jour Calendar : début-fin (heures). */
    fun schedule(c: Context): Map<Int, Pair<Int, Int>> {
        val raw = p(c).getString("sched", "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return raw.split(";").mapNotNull {
            val (d, r) = it.split(":"); val (s, e) = r.split("-")
            d.toInt() to (s.toInt() to e.toInt())
        }.toMap()
    }

    fun saveCommitment(
        c: Context, end: Long, sched: Map<Int, Pair<Int, Int>>, pkgs: Set<String>, dns: String,
        accts: List<String>
    ) {
        p(c).edit()
            .putLong("end", end)
            .putString("sched", sched.entries.joinToString(";") { "${it.key}:${it.value.first}-${it.value.second}" })
            .putStringSet("pkgs", pkgs)
            .putString("dns", dns)
            .putString("accts", accts.joinToString("\n"))
            .remove("vault") // nouveau cycle = nouveau mot de passe
            .apply()
    }

    /** Génère un mot de passe aléatoire fort, le garde dans l'appli, ne l'affiche pas. */
    fun createVault(c: Context): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#%*-_"
        val r = SecureRandom()
        val pwd = (1..28).map { chars[r.nextInt(chars.length)] }.joinToString("")
        p(c).edit().putString("vault", pwd).apply()
        return pwd
    }
}

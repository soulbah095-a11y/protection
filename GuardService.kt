package com.protection.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Compteur de 12 minutes par compte GeniusBet (site dans Chrome, ou appli) + punition.
 * - Compte reconnu par le numéro de téléphone saisi à la connexion, puis retenu.
 * - 12 min atteintes : Aviator est refusé (retour à l'accueil) tant que le compte n'est pas changé.
 * - Compte épuisé : 45 s cumulées par jour pour changer de compte ou quitter le site.
 *   Passé ce délai : tout le site est bloqué jusqu'à demain + téléphone verrouillé 10 minutes.
 * - Compte non reconnu : budget de secours de 3 min par jour.
 */
class GuardService : AccessibilityService() {

    companion object {
        @Volatile var lastTexts: List<String> = emptyList()
    }

    private val h = Handler(Looper.getMainLooper())

    private val loop = object : Runnable {
        override fun run() {
            try { step() } catch (e: Exception) { }
            h.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() { h.removeCallbacks(loop); h.post(loop) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { h.removeCallbacks(loop); super.onDestroy() }

    private fun step() {
        val ctx = applicationContext
        val apps = Config.packages(ctx)
        val root = rootInActiveWindow ?: return
        val p = root.packageName?.toString()
        val barId = if (p != null) Lockdown.BROWSERS[p] else null
        if (p == null || (p !in apps && barId == null)) { root.recycle(); return }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) { root.recycle(); return }

        // Sommes-nous sur GeniusBet ? (appli, ou page web dans le navigateur)
        var onGenius = p in apps
        var url = ""
        if (barId != null) {
            url = root.findAccessibilityNodeInfosByViewId(barId).firstOrNull()?.text?.toString() ?: ""
            onGenius = url.contains("geniusbet", ignoreCase = true)
        }
        if (!onGenius) { root.recycle(); return }

        val texts = scan(root, ctx)
        root.recycle()

        if (Config.endMs(ctx) == 0L) return          // pas encore engagé : mode test, rien n'est compté

        // Site bloqué / hors horaires / plus aucun compte utilisable : dehors.
        if (!Lockdown.canOpen(ctx)) { kick(); return }

        val accts = Config.accounts(ctx)
        val cur = Config.current(ctx)

        // ----- Compte épuisé -----
        if (cur in accts.indices && Config.used(ctx, cur) >= Lockdown.LIMIT_SEC) {
            val g = Lockdown.GRACE_BASE + cur
            // Aviator sur GeniusBet : l'adresse ne change pas, on reconnaît l'écran du jeu
            // (titre « Aviator » / SPRIBE + boutons « Miser », « Auto », « Retirer »...).
            val low = texts.map { it.trim().lowercase() }
            val hasAviator = low.any { it == "aviator" || it.contains("spribe") }
            val gameUi = low.any {
                it == "miser" || it == "auto" || it.startsWith("miser ") || it.contains("retirer") ||
                    it.contains("cash out") || it.contains("official game") || it == "finished"
            }
            val aviator = url.contains("aviator", ignoreCase = true) || (hasAviator && gameUi)
            if (aviator) {
                Config.addUsed(ctx, g, 15)           // chaque tentative d'Aviator ronge le délai
                performGlobalAction(GLOBAL_ACTION_HOME)
            } else {
                Config.addUsed(ctx, g, 1)
            }
            if (Config.used(ctx, g) >= Lockdown.GRACE_SEC) punish()
            return
        }

        // ----- Compte normal (ou non reconnu) -----
        val idx = if (cur in accts.indices) cur else Lockdown.UNID
        val limit = if (idx == Lockdown.UNID) Lockdown.UNIDENT_SEC else Lockdown.LIMIT_SEC
        if (Config.used(ctx, idx) >= limit) { kick(); return }
        Config.addUsed(ctx, idx, 1)
    }

    /** Lit les textes à l'écran, reconnaît le compte par son numéro de téléphone. */
    private fun scan(root: AccessibilityNodeInfo, ctx: Context): Set<String> {
        val texts = LinkedHashSet<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var count = 0
        while (stack.isNotEmpty() && count < 500) {
            val node = stack.removeLast(); count++
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { texts.add(it) }
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { texts.add(it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let { stack.add(it) }
        }
        lastTexts = texts.take(80)

        for ((i, id) in Config.accounts(ctx).withIndex()) {
            val want = id.filter { it.isDigit() }.takeLast(9)
            if (want.length >= 6 && texts.any { t -> t.filter { it.isDigit() }.contains(want) }) {
                Config.setCurrent(ctx, i); return texts
            }
        }
        // Écran de connexion sans numéro reconnu = déconnecté : compte inconnu en attendant la saisie.
        val login = texts.any { it.equals("Se connecter", true) } && texts.any { it.contains("Mot de passe", true) }
        if (login) Config.setCurrent(ctx, -1)
        return texts
    }

    private fun kick() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        Lockdown.enforce(applicationContext)
    }

    /** Punition : tout le site bloqué jusqu'à demain + téléphone verrouillé 10 minutes. */
    private fun punish() {
        val ctx = applicationContext
        Config.blockSiteToday(ctx)
        performGlobalAction(GLOBAL_ACTION_HOME)
        Lockdown.enforce(ctx)
        Lockdown.startPhoneLock(ctx)
    }
}

package com.protection.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Surveillance GeniusBet (site dans Chrome, ou appli) :
 * - 8 minutes par compte et par jour ; le compte est reconnu par son numéro de téléphone quand il apparaît
 *   à l'écran (page de dépôt, par exemple) ou, sinon, par le choix fait dans l'appli.
 * - 8 min atteintes, ou aucun compte choisi : le site est fermé de force (retour arrière répété).
 * - Dépôts : au plus 10 000 GNF par compte et par jour. Un montant saisi qui dépasse ce reste fait fermer le site.
 */
class GuardService : AccessibilityService() {

    companion object {
        @Volatile var lastTexts: List<String> = emptyList()
    }

    private val h = Handler(Looper.getMainLooper())
    private var ticks = 0
    private var lastClick = 0L
    private var depositPage = false
    private var withdrawPage = false
    private var lastDepositAmount = 0L
    private var lastDepositSeen = 0L
    private var lastDepositCounted = 0L

    private val loop = object : Runnable {
        override fun run() {
            try { step() } catch (e: Exception) { }
            ticks++
            if (ticks % 60 == 0) { try { Lockdown.enforce(applicationContext) } catch (e: Exception) { } }
            h.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() { h.removeCallbacks(loop); h.post(loop) }
    /** Appui sur le bouton « Dépôt » : on compte le montant saisi pour le compte en cours. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val label = (e.text.joinToString(" ") + " " + (e.contentDescription ?: "")).trim()
        if (!label.equals("Dépôt", true) && !label.equals("Depot", true)) return
        val ctx = applicationContext
        if (Config.endMs(ctx) == 0L) return
        val now = System.currentTimeMillis()
        val cur = Config.current(ctx)
        if (lastDepositAmount > 0 && now - lastDepositSeen < 15_000 && now - lastDepositCounted > 5_000 && cur >= 0) {
            Config.addDeposit(ctx, cur, lastDepositAmount)
            lastDepositCounted = now
        }
    }
    override fun onInterrupt() {}
    override fun onDestroy() { h.removeCallbacks(loop); super.onDestroy() }

    private fun step() {
        val ctx = applicationContext
        val apps = Config.packages(ctx)
        val root = rootInActiveWindow ?: return
        val p = root.packageName?.toString()
        if (p != null && handleMoney(ctx, root, p)) { root.recycle(); return }
        val barId = if (p != null) Lockdown.BROWSERS[p] else null
        if (p == null || (p !in apps && barId == null)) { backStreak = 0; root.recycle(); return }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) { root.recycle(); return }

        // Sommes-nous sur GeniusBet ? (appli, ou page web dans le navigateur)
        var onGenius = p in apps
        var url = ""
        if (barId != null) {
            url = root.findAccessibilityNodeInfosByViewId(barId).firstOrNull()?.text?.toString() ?: ""
            onGenius = url.contains("geniusbet", ignoreCase = true)
        }
        if (!onGenius) { backStreak = 0; root.recycle(); return }

        Config.markOnGenius(ctx)
        val texts = scan(root, ctx)
        root.recycle()

        // Retrait de tes gains : ni compté dans les 8 minutes, ni fermé de force, ni limité.
        if (withdrawPage) { backStreak = 0; return }

        if (Config.endMs(ctx) == 0L) return          // pas encore engagé : mode test, rien n'est compté

        val accts = Config.accounts(ctx)
        val cur = Config.current(ctx)

        // Plus aucun compte utilisable, aucun compte choisi, ou compte épuisé (8 min) :
        // l'appli ferme le site de force (retour arrière répété). Chrome reste utilisable.
        if (!Lockdown.canOpen(ctx) || cur !in accts.indices || Config.used(ctx, cur) >= Lockdown.LIMIT_SEC) {
            forceBack(); return
        }
        // Dépôt : au plus 10 000 GNF par compte et par jour (on réagit dès que le montant saisi dépasse le reste).
        if (depositPage && lastDepositAmount > 0 &&
            Config.deposited(ctx, cur) + lastDepositAmount > Lockdown.DEPOSIT_CAP) {
            val now = System.currentTimeMillis()
            if (now - lastToast > 5_000) {
                lastToast = now
                Toast.makeText(ctx, "Dépôt refusé : 10 000 GNF maximum par jour et par compte", Toast.LENGTH_LONG).show()
            }
            forceBack(); return
        }
        Config.addUsed(ctx, cur, 1)
    }

    private var backStreak = 0

    // ---------- Orange Money : budget de 40 % ----------
    private var moneyCheckAt = 0L
    private var moneyBlocked = false
    private var lastToast = 0L
    private val dialers = setOf("com.samsung.android.dialer", "com.google.android.dialer", "com.android.dialer")
    private val ussdRe = Regex("""\*14\d[\d*#]*""")
    private val moneyPkgRe = Regex("max ?it|maxit|orange ?money|orangemoney|com\\.orange", RegexOption.IGNORE_CASE)

    /**
     * Budget de 40 % épuisé (jour ou mois) : la fenêtre USSD est fermée de force, un code *14x... tapé dans le
     * clavier renvoie à l'accueil. (Max it, lui, est suspendu.) Retourne true si une intervention a eu lieu.
     */
    private fun handleMoney(ctx: Context, root: AccessibilityNodeInfo, p: String): Boolean {
        val isPhone = p == "com.android.phone"
        val isDialer = p in dialers
        val isMaxIt = !isPhone && !isDialer && moneyPkgRe.containsMatchIn(p)
        if (!isPhone && !isDialer && !isMaxIt) return false
        if (Config.endMs(ctx) == 0L) return false
        val now = System.currentTimeMillis()
        if (now - moneyCheckAt > 10_000) {
            moneyBlocked = try { Finance.shouldBlock(ctx) } catch (e: Exception) { false }
            moneyCheckAt = now
        }
        if (!moneyBlocked) return false

        var hit = isPhone || isMaxIt
        if (!hit && isDialer) {
            val q = ArrayDeque<AccessibilityNodeInfo>(); q.add(root)
            var n = 0
            while (q.isNotEmpty() && n < 200 && !hit) {
                val node = q.removeFirst(); n++
                if (ussdRe.containsMatchIn(node.text?.toString() ?: "")) hit = true
                for (i in 0 until node.childCount) node.getChild(i)?.let { q.add(it) }
            }
        }
        if (!hit) return false
        if (now - lastToast > 5_000) {
            lastToast = now
            Toast.makeText(ctx, "Limite Orange Money atteinte : opération fermée", Toast.LENGTH_LONG).show()
        }
        performGlobalAction(if (isDialer) GLOBAL_ACTION_HOME else GLOBAL_ACTION_BACK)
        return true
    }

    /** Fermeture forcée : retour arrière jusqu'à ce que la page GeniusBet disparaisse. */
    private fun forceBack() {
        backStreak++
        if (backStreak > 6) { performGlobalAction(GLOBAL_ACTION_HOME); backStreak = 0 }
        else performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /** Lit les textes à l'écran (page entière, champs de saisie en tête), reconnaît le compte par son numéro. */
    private fun scan(root: AccessibilityNodeInfo, ctx: Context): Set<String> {
        val texts = LinkedHashSet<String>()
        val inputs = ArrayList<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var count = 0
        while (queue.isNotEmpty() && count < 4000) {
            val node = queue.removeFirst(); count++
            val t = node.text?.toString()
            // Certaines pages (type Flutter) cachent leur contenu tant qu'on n'active pas l'accessibilité :
            // on touche une fois ce bouton caché pour rendre le formulaire lisible.
            val d0 = node.contentDescription?.toString() ?: ""
            if ((t?.contains("enable accessibility", true) == true || d0.contains("enable accessibility", true)) &&
                System.currentTimeMillis() - lastClick > 10_000) {
                lastClick = System.currentTimeMillis()
                var n: AccessibilityNodeInfo? = node
                var hops = 0
                while (n != null && hops < 3) {
                    if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) break
                    n = n.parent; hops++
                }
            }
            if (!t.isNullOrBlank()) {
                texts.add(t)
                if (node.isEditable || node.className?.toString()?.contains("EditText") == true) inputs.add(t)
            }
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { texts.add(it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        // Page de RETRAIT (« Detail de retrait ») : aucune limite, jamais confondue avec la page de dépôt.
        withdrawPage = texts.any {
            it.contains("de retrait", ignoreCase = true) && it.contains("tail", ignoreCase = true)
        }
        depositPage = !withdrawPage && texts.any { it.contains("tails du d", ignoreCase = true) }   // « Détails du dépôt »
        if (depositPage) {
            val accts9 = Config.accounts(ctx).map { it.filter { ch -> ch.isDigit() }.takeLast(9) }
            val amount = inputs.mapNotNull { v ->
                val d = v.filter { ch -> ch.isDigit() }
                if (d.isEmpty() || d.length >= 9 || accts9.any { a -> a.isNotEmpty() && d.endsWith(a) }) null else d.toLongOrNull()
            }.maxOrNull() ?: 0L
            lastDepositAmount = amount
            if (amount > 0) lastDepositSeen = System.currentTimeMillis()
        } else {
            lastDepositAmount = 0L
        }
        lastTexts = (inputs.map { "[champ] $it" } + listOf("[${count} éléments lus]") + texts).take(200)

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

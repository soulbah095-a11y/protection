package com.protection.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.os.PersistableBundle
import android.text.InputType
import android.view.View
import android.widget.*
import java.util.Calendar

class MainActivity : Activity() {

    private val days = listOf(
        Calendar.MONDAY to "Lundi", Calendar.TUESDAY to "Mardi", Calendar.WEDNESDAY to "Mercredi",
        Calendar.THURSDAY to "Jeudi", Calendar.FRIDAY to "Vendredi",
        Calendar.SATURDAY to "Samedi", Calendar.SUNDAY to "Dimanche"
    )
    private val chosenPkgs = mutableSetOf<String>()
    private val dayBox = HashMap<Int, CheckBox>()
    private val startBox = HashMap<Int, EditText>()
    private val endBox = HashMap<Int, EditText>()
    private lateinit var dnsBox: EditText
    private lateinit var appsInfo: TextView
    private val accBox = ArrayList<EditText>()

    override fun onResume() {
        super.onResume()
        try {
            if (Lockdown.isOwner(this)) { Lockdown.ensureService(this); TickReceiver.schedule(this) }
            build()
        } catch (e: Throwable) {
            showError(e)
        }
    }

    private fun showError(e: Throwable) {
        val tv = TextView(this).apply {
            textSize = 13f; setPadding(30, 80, 30, 30)
            text = "Erreur dans l'appli (envoie-moi une capture de cet écran) :\n\n" + e.toString() + "\n" +
                e.stackTrace.take(12).joinToString("\n")
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }

    private fun text(col: LinearLayout, s: String, size: Float = 16f, bold: Boolean = false) {
        col.addView(TextView(this).apply {
            text = s; textSize = size; setPadding(0, 14, 0, 14)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
    }

    private fun button(col: LinearLayout, s: String, enabled: Boolean = true, onClick: () -> Unit) {
        col.addView(Button(this).apply { text = s; isEnabled = enabled; setOnClickListener { onClick() } })
    }

    private fun build() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 70, 40, 70) }
        val root = ScrollView(this).apply { addView(col) }
        setContentView(root)

        text(col, "Protection", 28f, true)

        if (!Lockdown.isOwner(this)) {
            text(col, "Installation incomplète : l'appli n'est pas encore administrateur du téléphone.\n\n" +
                "Suis les étapes du fichier README (réinitialisation du téléphone sans compte, puis la commande " +
                "dpm set-device-owner com.protection.app/.AdminReceiver).")
            return
        }

        if (!serviceOn()) {
            text(col, "⚠ Le comptage des 8 minutes n'est pas actif. Va dans Réglages > Accessibilité > " +
                "Applications installées > Protection, et active-le.", 15f, true)
        }
        if (Config.endMs(this) > 0) { accountSection(col); dashboardSection(col) }

        val active = Lockdown.isActive(this)
        if (active) {
            text(col, "🔒 Engagement en cours : ${Lockdown.remainingDays(this)} jour(s) restant(s).", 18f, true)
            text(col, "Horaires : libres, 00h à 24h. Seule limite : 8 min par compte et par jour.")
            text(col, "Temps utilisé aujourd'hui :\n" + usageSummary())
            if (Config.siteBlockedToday(this)) text(col, "⛔ Le site GeniusBet est bloqué jusqu'à demain.", 16f, true)
            text(col, "Rien ne peut être modifié avant la fin de l'engagement.")
        } else {
            if (Config.endMs(this) > 0) text(col, "✅ Engagement terminé. Tu peux renouveler ou modifier.", 18f, true)
            setupForm(col)
        }
        vaultSection(col, active)
        moneySection(col)
    }

    private fun usageSummary(): String {
        val accts = Config.accounts(this)
        return accts.mapIndexed { i, a ->
            "Compte ${i + 1} (…${a.filter { it.isDigit() }.takeLast(3)}) : ${Config.used(this, i) / 60} / ${Lockdown.LIMIT_SEC / 60} min"
        }.joinToString("\n")
    }

    private fun showScreenText() {
        val t = GuardService.lastTexts
        AlertDialog.Builder(this)
            .setTitle("Ce que l'appli lit")
            .setMessage(if (t.isEmpty()) "Rien lu pour l'instant. Ouvre GeniusBet (connecté à un compte), puis reviens ici."
                        else t.joinToString("\n"))
            .setPositiveButton("Fermer", null).show()
    }

    private fun scheduleSummary(): String {
        val s = Config.schedule(this)
        return days.joinToString("\n") { (d, n) ->
            val r = s[d]; "$n : " + (if (r == null) "interdit" else "${r.first}h – ${r.second}h")
        }
    }

    // ---------- Formulaire de réglage ----------
    private fun setupForm(col: LinearLayout) {
        text(col, "2. Appli GeniusBet (seulement si tu en as une)", 18f, true)
        text(col, "Toutes les autres applis de paris et de jeux de hasard (1xBet, Melbet, Betwinner, Premier Bet, Yellowbet, Lonagui, Guinée Games, Aviator...) sont bloquées en permanence, automatiquement, même installées plus tard.", 14f)
        appsInfo = TextView(this).apply { text = "${chosenPkgs.size} appli(s) choisie(s)" }
        col.addView(appsInfo)
        button(col, "Choisir l'appli GeniusBet") { pickApps() }

        text(col, "3. Tes comptes GeniusBet (8 min par jour chacun)", 18f, true)
        text(col, "Entre le numéro de téléphone de chacun de tes comptes (celui que tu tapes pour te connecter). L'appli reconnaît le compte quand ce numéro est saisi à la connexion, puis compte les minutes. Pour vérifier, ouvre GeniusBet dans Chrome, tape un numéro, reviens ici et touche le bouton.", 14f)
        accBox.clear()
        val oldAcc = Config.accounts(this)
        for (i in 0 until Lockdown.MAX_ACCOUNTS) {
            val et = EditText(this).apply { hint = "Compte ${i + 1} : numéro de téléphone"; inputType = InputType.TYPE_CLASS_PHONE; setText(oldAcc.getOrNull(i) ?: "") }
            accBox.add(et); col.addView(et)
        }
        button(col, "Voir ce que l'appli lit dans GeniusBet") { showScreenText() }

        text(col, "4. Filtre DNS (facultatif)", 18f, true)
        text(col, "Facultatif : les sites de paris sont déjà bloqués dans Chrome par l'appli. Laisse vide si tu n'as pas de profil NextDNS.", 14f)
        dnsBox = EditText(this).apply { hint = "ex : a1b2c3"; setText(Config.dnsHost(this@MainActivity)) }
        col.addView(dnsBox)

        text(col, "5. Validation", 18f, true)
        button(col, "VALIDER ET VERROUILLER ${Lockdown.COMMIT_DAYS} JOURS") { confirm() }
    }

    private fun pickApps() {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null && it.packageName != packageName }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }
        val labels = apps.map { pm.getApplicationLabel(it).toString() }.toTypedArray()
        val hint = Regex("genius", RegexOption.IGNORE_CASE)
        val checked = BooleanArray(apps.size) {
            apps[it].packageName in chosenPkgs ||
                (chosenPkgs.isEmpty() && (hint.containsMatchIn(labels[it]) || hint.containsMatchIn(apps[it].packageName)))
        }
        AlertDialog.Builder(this)
            .setTitle("Appli GeniusBet")
            .setMultiChoiceItems(labels, checked) { _, i, v -> checked[i] = v }
            .setPositiveButton("OK") { _, _ ->
                chosenPkgs.clear()
                apps.forEachIndexed { i, a -> if (checked[i]) chosenPkgs.add(a.packageName) }
                appsInfo.text = "${chosenPkgs.size} appli(s) choisie(s)"
            }.show()
    }

    private fun confirm() {
        val sched = HashMap<Int, Pair<Int, Int>>()

        val accts = accBox.map { it.text.toString().trim() }.filter { it.isNotEmpty() }
        if (accts.isEmpty()) { toast("Entre au moins un numéro de compte GeniusBet"); return }

        AlertDialog.Builder(this)
            .setTitle("Dernière confirmation")
            .setMessage("Pendant ${Lockdown.COMMIT_DAYS} jours, tu ne pourras plus rien modifier ni désactiver. " +
                "Cette action est irréversible.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Je m'engage") { _, _ ->
                if (Lockdown.commit(this, sched, chosenPkgs.toSet(), dnsBox.text.toString(), accts)) build()
                else toast("Impossible de valider")
            }.show()
    }

    // ---------- Coffre du mot de passe Google ----------
    private fun vaultSection(col: LinearLayout, active: Boolean) {
        text(col, "Mot de passe Google protégé", 18f, true)
        val has = Config.vault(this) != null
        text(col, if (has) "Un mot de passe est gardé dans l'appli. Il sera révélable à la fin de l'engagement."
        else "Génère un mot de passe aléatoire : il est copié sans être affiché. Colle-le dans la page " +
            "« changer le mot de passe » de ton compte Google. L'appli le garde et ne te le montre qu'à la fin.", 14f)
        button(col, "Générer et copier (sans l'afficher)", !has && Config.endMs(this) > 0) {
            val pwd = Config.createVault(this)
            val clip = ClipData.newPlainText("", pwd)
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
            toast("Copié. Colle-le maintenant dans Google.")
            build()
        }
        button(col, "Révéler le mot de passe", has && !active) {
            AlertDialog.Builder(this).setTitle("Ton mot de passe Google")
                .setMessage(Config.vault(this)).setPositiveButton("Fermer", null).show()
        }
    }

    // ---------- Tableau de bord financier (règle 60/40) ----------
    private fun serviceOn(): Boolean {
        val cn = ComponentName(this, GuardService::class.java).flattenToString()
        return (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(":").contains(cn)
    }

    /**
     * Choix du compte en cours. Si l'appli arrive à LIRE un numéro de compte à l'écran, c'est lui qui fait foi
     * (il corrige ce choix). Sinon, c'est ta déclaration. Le choix est verrouillé tant que GeniusBet est ouvert,
     * et un compte épuisé ne peut pas être choisi.
     */
    private fun accountSection(col: LinearLayout) {
        val accts = Config.accounts(this)
        if (accts.isEmpty()) return
        val cur = Config.current(this)
        val locked = System.currentTimeMillis() - Config.lastOnGenius(this) < 8000
        text(col, "Compte que tu utilises", 18f, true)
        text(col, if (cur in accts.indices) "Compte en cours : ${cur + 1}" else "Aucun compte choisi (3 min de secours par jour)", 15f, true)
        if (locked) text(col, "Ferme GeniusBet d'abord pour changer de compte.", 14f)
        accts.forEachIndexed { i, a ->
            val left = maxOf(0, Lockdown.LIMIT_SEC - Config.used(this, i)) / 60
            val tail = a.filter { it.isDigit() }.takeLast(3)
            button(col, "Compte ${i + 1} (…$tail) : $left min · dépôts ${Config.deposited(this, i)} / ${Lockdown.DEPOSIT_CAP}",
                !locked && Config.used(this, i) < Lockdown.LIMIT_SEC) {
                Config.setCurrent(this, i); build()
            }
        }
        text(col, "Choisis le compte AVANT d'ouvrir GeniusBet, et celui sur lequel tu es vraiment connecté.", 13f)
    }

    private fun gnf(x: Long) = String.format(java.util.Locale.FRANCE, "%,d", x) + " GNF"

    private fun dashboardSection(col: LinearLayout) {
        val st = Finance.compute(this)
        text(col, "Tableau de bord", 22f, true)

        text(col, "Gains (réels, nets)", 18f, true)
        text(col, "Aujourd'hui : ${gnf(st.gainDay)}\nCe mois : ${gnf(st.gainMonth)}\nCumulés : ${gnf(st.gainTotal)}\n" +
            "Capital engagé non récupéré : ${gnf(st.capital)}", 15f)

        text(col, "Dépenses", 18f, true)
        text(col, "Aujourd'hui : ${gnf(st.spentDay)} sur ${gnf(st.budgetDay)} (40 %)\n" +
            "Ce mois : ${gnf(st.spentMonth)} sur ${gnf(st.budgetMonth)} (40 %)\n" +
            "Budget restant autorisé : ${gnf(st.remaining)}", 15f)

        text(col, "Épargne protégée (60 %)", 18f, true)
        val saved = st.gainMonth - st.spentMonth
        val pct = if (st.gainMonth > 0) saved * 100 / st.gainMonth else 0
        text(col, "Aujourd'hui : ${gnf(st.gainDay - st.budgetDay)}\nCe mois : ${gnf(st.gainMonth - st.budgetMonth)}\n" +
            "Épargne cumulée : ${gnf(st.gainTotal - st.spentTotal)}\n" +
            "Progression du mois : $pct % des gains conservés", 15f)

        text(col, "Protection", 18f, true)
        val maxIt = when {
            Finance.observing(this) -> "période d'observation (rien n'est bloqué)"
            Finance.shouldBlock(this, st) -> "BLOQUÉ (limite atteinte)"
            else -> "autorisé"
        }
        text(col, "Max it : $maxIt\nGeniusBet : " + (if (Lockdown.canOpen(this)) "ouvert" else "verrouillé"), 15f)
    }

    // ---------- Mouvements d'argent (Orange Money / Max it) ----------
    private fun moneySection(col: LinearLayout) {
        text(col, "Mouvements Orange Money / Max it", 18f, true)
        val db = TxDb(this)
        db.reclassify(Config.accounts(this))
        text(col, "${db.count()} opération(s) enregistrée(s), dont ${db.uncertain()} incertaine(s) " +
            "(jamais comptées comme gains).", 14f)
        button(col, "Importer mes anciens SMS Orange Money") {
            toast("${Ingest.importInbox(this)} opération(s) importée(s)"); build()
        }
        val fmt = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.FRANCE)
        val labels = mapOf(
            "transfert" to "Envoi (numéro inconnu)", "envoi_ami" to "Envoi à un ami", "retour_ami" to "Retour d'un ami", "retrait" to "Retrait", "paiement" to "Paiement",
            "retrait_bet" to "Reçu de GeniusBet", "depot_recu" to "Dépôt reçu", "entrant" to "Reçu", "inconnu" to "Inconnu"
        )
        val sums = db.summary()
        if (sums.isNotEmpty()) {
            text(col, "Par ami (envoyé / retourné)", 16f, true)
            val accts = Config.accounts(this)
            sums.forEach { (ci, sent, back) ->
                val tail = accts.getOrNull(ci)?.filter { it.isDigit() }?.takeLast(3) ?: "?"
                text(col, "Compte ${ci + 1} (…$tail) : envoyé ${String.format(java.util.Locale.FRANCE, "%,d", sent)} GNF · " +
                    "retourné ${String.format(java.util.Locale.FRANCE, "%,d", back)} GNF", 14f)
            }
        }
        db.recent(15).forEach { r ->
            val amount = String.format(java.util.Locale.FRANCE, "%,d", r.amount)
            val who = r.party?.let { if (it.all { c -> c.isDigit() }) "…" + it.takeLast(3) else it } ?: ""
            text(col, "${fmt.format(java.util.Date(r.ts))}  ${labels[r.nature] ?: r.nature}  $amount GNF" +
                (if (r.fee > 0) " (frais ${r.fee})" else "") + (if (who.isNotEmpty()) "  → $who" else "") +
                (if (r.certain) "" else "  ⚠ à classer"), 14f)
        }
        val gaps = db.gaps()
        if (gaps.isNotEmpty()) {
            text(col, "Contrôle des soldes", 16f, true)
            gaps.takeLast(5).forEach { text(col, it, 14f) }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

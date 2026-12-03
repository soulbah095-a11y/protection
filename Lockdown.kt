package com.protection.app

import android.app.admin.DevicePolicyManager
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.os.UserManager
import java.util.Calendar

object Lockdown {
    const val COMMIT_DAYS = 30
    const val LIMIT_SEC = 8 * 60       // 8 minutes par compte et par jour
    const val UNIDENT_SEC = 3 * 60     // budget de secours si le compte n'est pas reconnu
    const val GRACE_SEC = 45           // compte épuisé : temps total/jour pour se déconnecter
    const val MAX_ACCOUNTS = 5
    const val DEPOSIT_CAP = 10_000L    // dépôt GeniusBet maximum par compte et par jour (GNF)
    const val UNID = 5                 // case de comptage « compte non reconnu »
    const val GRACE_BASE = 7           // 7..11 : temps de grâce de chaque compte épuisé
    const val LOCK_MS = 10 * 60_000L   // verrouillage du téléphone : 10 minutes

    /** Navigateurs suivis (appli -> champ d'adresse). Les autres navigateurs sont suspendus. */
    val BROWSERS = mapOf("com.android.chrome" to "com.android.chrome:id/url_bar")
    val GENIUS_SITE = arrayOf("geniusbet.com.gn", "geniusbet.com", "geniusbet.gn")

    private fun dpm(c: Context) = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private fun admin(c: Context) = ComponentName(c, AdminReceiver::class.java)

    fun isOwner(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)
    fun isActive(c: Context) = System.currentTimeMillis() < Config.endMs(c)
    fun remainingDays(c: Context) =
        maxOf(0L, (Config.endMs(c) - System.currentTimeMillis() + 86_399_999L) / 86_400_000L)

    /** Valide les réglages : impossible tant qu'un engagement est en cours. */
    fun commit(
        c: Context, sched: Map<Int, Pair<Int, Int>>, pkgs: Set<String>, dnsInput: String, accts: List<String>
    ): Boolean {
        if (!isOwner(c) || isActive(c)) return false
        val dns = dnsInput.trim().let { if (it.isEmpty() || it.contains(".")) it else "$it.dns.nextdns.io" }
        Config.saveCommitment(c, System.currentTimeMillis() + COMMIT_DAYS * 86_400_000L, sched, pkgs, dns, accts)
        enforce(c)
        return true
    }

    /** Réapplique tout (chaque minute + au démarrage). */
    fun enforce(c: Context) {
        if (!isOwner(c)) return
        ensureService(c)

        // Verrouillage du téléphone : seules l'appli et le téléphone (appels) restent accessibles.
        try {
            val dialer = (c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).defaultDialerPackage
            dpm(c).setLockTaskPackages(admin(c), listOfNotNull(c.packageName, dialer).toTypedArray())
            dpm(c).setLockTaskFeatures(admin(c), DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
        } catch (e: Exception) { }
        if (lockActive(c)) launchLock(c)

        if (Config.endMs(c) == 0L) return
        val d = dpm(c); val a = admin(c)
        val active = isActive(c)

        val restrictions = listOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_CONFIG_VPN,
            UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_ADD_USER,
        )
        restrictions.forEach { if (active) d.addUserRestriction(a, it) else d.clearUserRestriction(a, it) }
        d.setUninstallBlocked(a, c.packageName, active)
        d.setAutoTimeEnabled(a, true)
        d.setPermittedAccessibilityServices(a, if (active) listOf(c.packageName) else null)

        val dns = Config.dnsHost(c)
        if (dns.isNotEmpty()) d.setGlobalPrivateDnsModeSpecifiedHost(a, dns)

        val pm = c.packageManager
        val allowed = Config.packages(c)

        // 1) Toute autre appli de jeux de hasard (liste en dur) : bloquée en permanence,
        //    y compris celles installées plus tard.
        val always = pm.getInstalledApplications(0)
            .filter {
                (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                    it.packageName != c.packageName &&
                    it.packageName !in allowed &&
                    BlockList.matches(it.packageName, pm.getApplicationLabel(it).toString())
            }.map { it.packageName }
        if (always.isNotEmpty()) d.setPackagesSuspended(a, always.toTypedArray(), true)

        // 2) L'appli autorisée (GeniusBet) : accessible seulement pendant les horaires.
        if (allowed.isNotEmpty()) d.setPackagesSuspended(a, allowed.toTypedArray(), !canOpen(c))

        enforceWeb(c, d, a)
        enforceMoney(c, d, a)
    }

    private val moneyRegex = Regex("max ?it|maxit|orange ?money|orangemoney|com\\.orange", RegexOption.IGNORE_CASE)

    /** Limites 60/40 atteintes : Max it (et Orange Money) suspendus ; réautorisés quand la situation change. */
    private fun enforceMoney(c: Context, d: DevicePolicyManager, a: ComponentName) {
        val pm = c.packageManager
        val pkgs = pm.getInstalledApplications(0)
            .filter {
                (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != c.packageName &&
                    (moneyRegex.containsMatchIn(it.packageName) ||
                        moneyRegex.containsMatchIn(pm.getApplicationLabel(it).toString()))
            }.map { it.packageName }
        if (pkgs.isEmpty()) return
        try { d.setPackagesSuspended(a, pkgs.toTypedArray(), Finance.shouldBlock(c)) } catch (e: Exception) { }
    }

    /** Site GeniusBet : bloqué dans Chrome hors horaires / sans temps ; autres navigateurs suspendus. */
    private fun enforceWeb(c: Context, d: DevicePolicyManager, a: ComponentName) {
        val b = Bundle()
        // Tous les sites de paris (liste en dur) sont bloqués en permanence dans Chrome.
        // geniusbet.com.gn n'est bloqué que quand plus aucun compte n'a de temps.
        val blocked = ArrayList<String>(BlockList.DOMAINS)
        if (!canOpen(c)) blocked.add("geniusbet.com.gn")
        b.putStringArray("URLBlocklist", blocked.toTypedArray())
        b.putInt("IncognitoModeAvailability", 1)          // pas de navigation privée
        try { d.setApplicationRestrictions(a, "com.android.chrome", b) } catch (e: Exception) { }

        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val keep = setOf("android", c.packageName) + BROWSERS.keys
        val others = c.packageManager.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.distinct().filter { it !in keep }
        if (others.isNotEmpty()) {
            try { d.setPackagesSuspended(a, others.toTypedArray(), true) } catch (e: Exception) { }
        }
    }

    /** Active le service de comptage (accessibilité) tout seul. Nécessite la permission accordée à l'installation. */
    fun ensureService(c: Context) {
        if (!isOwner(c)) return
        // Lecture des SMS et des notifications (Orange Money / Max it) : autorisée sans demander.
        for (perm in listOf(Manifest.permission.WRITE_SECURE_SETTINGS, Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)) {
            try {
                dpm(c).setPermissionGrantState(admin(c), c.packageName, perm, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            } catch (e: Exception) { }
        }
        try {
            val ln = ComponentName(c, NotifListener::class.java).flattenToString()
            val cur = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: ""
            if (!cur.split(":").contains(ln)) {
                Settings.Secure.putString(c.contentResolver, "enabled_notification_listeners",
                    if (cur.isEmpty()) ln else "$cur:$ln")
            }
        } catch (e: SecurityException) { }
        try {
            val cn = ComponentName(c, GuardService::class.java).flattenToString()
            val cr = c.contentResolver
            val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            if (!cur.split(":").contains(cn)) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    if (cur.isEmpty()) cn else "$cur:$cn")
            }
            Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "1")
        } catch (e: SecurityException) { }
    }

    fun lockActive(c: Context) = Config.lockUntil(c) > System.currentTimeMillis()

    /** Punition : verrouille le téléphone 10 minutes (se libère tout seul à la fin). */
    fun startPhoneLock(c: Context) {
        if (!lockActive(c)) Config.setLockUntil(c, System.currentTimeMillis() + LOCK_MS)
        launchLock(c)
    }

    private fun launchLock(c: Context) {
        try {
            c.startActivity(Intent(c, LockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (e: Exception) { }
    }

    /** Déconnecte le compte en cours en effaçant les données de l'appli. */
    fun logout(c: Context, pkg: String) {
        if (!isOwner(c)) return
        try { dpm(c).clearApplicationUserData(admin(c), pkg, c.mainExecutor) { _, _ -> } } catch (e: Exception) { }
    }

    /** GeniusBet ouvrable : bon horaire, budget de secours non épuisé, et au moins un compte avec du temps. */
    fun canOpen(c: Context): Boolean {
        val n = Config.accounts(c).size
        if (n > 0 && (0 until n).all { Config.used(c, it) >= LIMIT_SEC }) return false   // tous les comptes sont épuisés
        return true
    }

    /** Pas d'horaires : GeniusBet est accessible de 00h à 24h. Seule limite : le temps de chaque compte. */
    fun allowedNow(c: Context): Boolean = true
}

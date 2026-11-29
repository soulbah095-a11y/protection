package com.protection.app

/**
 * Liste codée en dur des paris / jeux de hasard présents en Guinée et en Afrique de l'Ouest
 * (opérateurs licenciés par la LONAGUI, bookmakers internationaux, casinos, Aviator).
 * Les mots-clés servent à détecter automatiquement toute appli de ce type, même installée plus tard.
 */
object BlockList {

    // Détection par nom d'appli ou nom de paquet (insensible aux majuscules).
    val APP_KEYWORDS = listOf(
        "geniusbet", "genius bet", "genius",
        "1xbet", "xbet", "1xgames", "melbet", "betwinner", "22bet", "linebet", "1win",
        "paripesa", "megapari", "mostbet", "stake", "premierbet", "premier bet", "premierbet",
        "afropari", "betmomo", "yellowbet", "yellow bet", "guineegames", "guinee games", "guinée games",
        "lonagui", "lonaguibet", "betclic", "bet365", "betway", "sportybet", "betandyou", "betika",
        "1xbit", "winwin", "avavbet", "pmu", "aviator", "spribe", "casino", "betting", "bookmaker",
        "paris sportif", "jackpot", "roulette", "poker", "slots", "loto"
    )

    // Domaines connus (pour le filtre de sites NextDNS — voir domaines.txt).
    // Les sites de paris changent souvent d'adresse miroir : la catégorie « Gambling »
    // de NextDNS complète cette liste.
    val DOMAINS = listOf(
        "geniusbet.com", "geniusbet.gn",
        "1xbet.com", "1xbet.gn", "1xbet.org", "1x001.com", "1xlite.com", "1xbit.com",
        "melbet.com", "melbet.org",
        "betwinner.com", "22bet.com", "linebet.com", "1win.com", "1win.pro",
        "paripesa.com", "megapari.com", "mostbet.com", "stake.com",
        "premierbet.com", "premierbet.gn", "afropari.com", "betmomo.com",
        "yellowbet.com.gn", "yellowbet.com",
        "guinee-games.com", "guineegames.com", "lonagui.gn", "lonaguibet.com", "lonaguibet.gn",
        "betclic.com", "bet365.com", "betway.com", "sportybet.com", "betandyou.com",
        "spribe.co", "aviator-game.com", "aviatorgame.com"
    )

    private val regex = Regex(
        APP_KEYWORDS.joinToString("|") { Regex.escape(it) },
        RegexOption.IGNORE_CASE
    )

    fun matches(packageName: String, label: String) =
        regex.containsMatchIn(packageName) || regex.containsMatchIn(label)
}

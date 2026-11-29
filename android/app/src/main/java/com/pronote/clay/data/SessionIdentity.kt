package com.pronote.clay.data

/**
 * Couple **jeton mobile / identité d'appareil** : la règle qui fait survivre une
 * session PRONOTE d'un lancement à l'autre.
 *
 * PRONOTE lie le jeton `jetonConnexionAppliMobile` à l'`uuidAppliMobile` qui l'a
 * obtenu, et en émet un nouveau à chaque connexion par jeton. Garder un jeton
 * tout en changeant d'identité produit un couple que le serveur refuse : la
 * relance suivante repasse par un mot de passe, encore et encore, jusqu'au
 * blocage anti-bruteforce du compte.
 *
 * L'ancien code faisait exactement ça — `token = nouveau ?: ancien` et
 * `deviceUuid = auth.deviceUuid ?: ancien` — d'où une session morte à chaque
 * ouverture. La règle vit ici, hors de tout stockage, pour être vérifiable :
 *
 *  - un jeton fraîchement émis est toujours adopté, avec l'identité qui l'a émis ;
 *  - sans nouveau jeton, l'ancien ne survit que si l'identité d'appareil n'a pas
 *    changé ;
 *  - une identité neuve sans jeton laisse le coffre sans jeton (le mot de passe
 *    reprendra la main, honnêtement, au lieu d'être refusé à chaque fois).
 */
data class SessionIdentity(
    val token: String? = null,
    val deviceUuid: String? = null,
) {
    /**
     * Identité à enregistrer après une connexion qui a renvoyé [mintedToken] et
     * l'identité [authDeviceUuid] (les deux peuvent être absents ou vides).
     */
    fun rotated(mintedToken: String?, authDeviceUuid: String?): SessionIdentity {
        val minted = mintedToken?.takeIf { it.isNotBlank() }
        val uuid = authDeviceUuid?.takeIf { it.isNotBlank() } ?: deviceUuid
        val keptToken = token?.takeIf { it.isNotBlank() && uuid == deviceUuid }
        return SessionIdentity(token = minted ?: keptToken, deviceUuid = uuid)
    }

    companion object {
        /** Lit le couple déjà enregistré, sans rien interpréter d'autre. */
        fun stored(token: String?, deviceUuid: String?): SessionIdentity =
            SessionIdentity(
                token = token?.takeIf { it.isNotBlank() },
                deviceUuid = deviceUuid?.takeIf { it.isNotBlank() },
            )
    }
}

package com.pronote.clay.data.remote

import com.pronote.clay.core.PronoteError

/**
 * AuthGuard — protège le compte (et l'adresse IP de l'utilisateur) contre les
 * rafales de connexions, un compte PRONOTE à la fois.
 *
 * PRONOTE compte chaque `Identification` + `Authentification` comme une
 * tentative et bloque temporairement le compte au-delà d'un seuil. Une
 * application qui affiche quatre blocs (notes, emploi du temps, devoirs,
 * absences) déclenchait donc jusqu'à quatre connexions simultanées dès que la
 * session mourait, et chaque refus en ajoutait d'autres : l'utilisateur voyait
 * « trop de tentatives » à sa première tentative.
 *
 * Le garde répond à une seule question : « a-t-on le droit de contacter le
 * serveur maintenant ? ». Il ne fait aucun réseau, ce qui le rend testable.
 *
 *  - refus explicite de PRONOTE → pause longue, l'erreur d'origine est
 *    réaffichée telle quelle sans nouvelle requête ;
 *  - serveur occupé → pause courte ;
 *  - sessions qui meurent juste après avoir été refabriquées → pause moyenne
 *    (c'est le signe qu'un autre appareil, ou le serveur, ferme nos sessions :
 *    se reconnecter à chaque lecture ne ferait qu'aggraver le blocage).
 */
internal class AuthGuard(private val now: () -> Long = System::currentTimeMillis) {

    private var blockedUntil = 0L
    private var blockedError: PronoteError? = null
    private var lastLoginAt = 0L
    private var sessionLosses = 0

    /**
     * Erreur à réutiliser sans contacter le serveur, ou null quand une tentative
     * est permise.
     */
    fun blocked(): PronoteError? {
        val error = blockedError ?: return null
        return if (now() < blockedUntil) error else null
    }

    fun onLoginSucceeded() {
        lastLoginAt = now()
        blockedUntil = 0L
        blockedError = null
        sessionLosses = 0
    }

    fun onLoginFailed(error: PronoteError) {
        when (error) {
            is PronoteError.TooManyAttempts -> block(RATE_LIMIT_BLOCK_MS, error)
            is PronoteError.PronoteUnavailable -> block(UNAVAILABLE_BLOCK_MS, error)
            else -> Unit
        }
    }

    /** Une session vient de mourir côté serveur (lecture refusée). */
    fun onSessionLost() {
        sessionLosses++
        val afterFreshLogin = lastLoginAt > 0L && now() - lastLoginAt < FLAP_WINDOW_MS
        if (sessionLosses >= MAX_SESSION_LOSSES && afterFreshLogin) {
            block(FLAP_BLOCK_MS, PronoteError.SessionExpired)
        }
    }

    /** Une lecture a abouti : la session tient, le compteur retombe. */
    fun onSessionRead() {
        sessionLosses = 0
    }

    private fun block(durationMs: Long, error: PronoteError) {
        blockedUntil = now() + durationMs
        blockedError = error
    }

    companion object {
        /** Refus explicite : on laisse PRONOTE débloquer avant de réessayer. */
        const val RATE_LIMIT_BLOCK_MS = 15 * 60_000L

        /** Page « occupée » : quelques minutes suffisent. */
        const val UNAVAILABLE_BLOCK_MS = 2 * 60_000L

        /** Sessions qui claquent juste après reconnexion. */
        const val FLAP_BLOCK_MS = 5 * 60_000L
        const val FLAP_WINDOW_MS = 90_000L
        const val MAX_SESSION_LOSSES = 2
    }
}

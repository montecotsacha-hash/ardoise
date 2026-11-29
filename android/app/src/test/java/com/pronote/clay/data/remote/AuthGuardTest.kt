package com.pronote.clay.data.remote

import com.pronote.clay.core.PronoteError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * L'utilisateur voyait « trop de tentatives » à sa première tentative : l'app
 * rejouait une connexion par écran et par synchro. Le garde doit couper net.
 */
class AuthGuardTest {

    private var now = 1_000_000L
    private val guard = AuthGuard { now }

    @Test
    fun `un refus de Pronote coupe les tentatives au lieu de les rejouer`() {
        guard.onLoginFailed(PronoteError.TooManyAttempts)

        assertEquals(PronoteError.TooManyAttempts, guard.blocked())

        now += AuthGuard.RATE_LIMIT_BLOCK_MS - 1
        assertEquals(PronoteError.TooManyAttempts, guard.blocked())
    }

    @Test
    fun `la pause expire et une nouvelle tentative redevient possible`() {
        guard.onLoginFailed(PronoteError.TooManyAttempts)

        now += AuthGuard.RATE_LIMIT_BLOCK_MS
        assertNull(guard.blocked())

        guard.onLoginSucceeded()
        assertNull(guard.blocked())
    }

    @Test
    fun `un serveur occupe ne bloque que quelques minutes`() {
        guard.onLoginFailed(PronoteError.PronoteUnavailable)

        assertEquals(PronoteError.PronoteUnavailable, guard.blocked())

        now += AuthGuard.UNAVAILABLE_BLOCK_MS
        assertNull(guard.blocked())
    }

    @Test
    fun `une erreur banale ne bloque rien`() {
        guard.onLoginFailed(PronoteError.NetworkUnavailable)

        assertNull(guard.blocked())
    }

    @Test
    fun `deux sessions perdues juste apres reconnexion suspendent les reconnexions`() {
        guard.onLoginSucceeded()

        now += 10_000
        guard.onSessionLost()
        // Une seule perte : une reconnexion reste permise.
        assertNull(guard.blocked())

        now += 10_000
        guard.onSessionLost()
        // La session meurt à nouveau aussitôt : insister ne ferait qu'empirer.
        assertEquals(PronoteError.SessionExpired, guard.blocked())
    }

    @Test
    fun `une lecture reussie remet le compteur a zero`() {
        guard.onLoginSucceeded()
        guard.onSessionLost()
        guard.onSessionRead()

        now += 10_000
        guard.onSessionLost()

        assertNull(guard.blocked())
    }
}

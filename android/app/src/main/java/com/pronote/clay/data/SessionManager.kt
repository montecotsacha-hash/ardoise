package com.pronote.clay.data

import com.pronote.clay.core.Logger
import com.pronote.clay.core.PronoteError
import com.pronote.clay.core.PronoteResult
import com.pronote.clay.data.remote.PronoteAuthResult
import com.pronote.clay.data.remote.PronoteCompatibilityLayer
import com.pronote.clay.data.security.SecureCredentialsManager
import com.pronote.clay.domain.PronoteSession

/**
 * SessionManager — owns the Pronote session lifecycle.
 *
 * restoreSession() rehydrates from the encrypted vault, with a two-step
 * reconnection chain: mobile token first, then the stored password.
 * isSessionValid() is a cheap expiry check, never a network call.
 * refreshSession() tries the chain above; null only when everything failed.
 * clearSession()   wipes the vault entry for the account.
 */
class SessionManager(
    private val connector: PronoteCompatibilityLayer,
    private val vault: CredentialVault,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * Dernière tentative par mot de passe, par compte.
     *
     * PRONOTE compte chaque connexion et suspend temporairement le compte
     * au-delà d'un seuil : rejouer le mot de passe à chaque écran ou à chaque
     * synchro de fond faisait afficher « trop de tentatives » dès la première
     * tentative de l'utilisateur.
     */
    private val lastPasswordAttempt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun save(accountId: String, credentials: SecureCredentialsManager.StoredCredentials) {
        vault.save(accountId, credentials)
        lastPasswordAttempt.remove(accountId)
    }

    fun load(accountId: String): SecureCredentialsManager.StoredCredentials? = vault.load(accountId)

    fun clearSession(accountId: String) = vault.clear(accountId)

    /** A session is valid when a token exists and has not expired. */
    fun isSessionValid(session: PronoteSession?, skewMs: Long = 30_000L): Boolean {
        if (session == null || !session.connected || session.token.isEmpty()) return false
        return session.expiresAt - skewMs > System.currentTimeMillis()
    }

    /**
     * Rehydrate a session from the vault.
     *
     * 1. Reconnexion avec le jeton mobile PRONOTE (rapide, une seule requête).
     * 2. Secours : le jeton a été invalidé côté serveur (autre appareil, purge
     *    des sessions, uuid d'appareil différent…). Le mot de passe chiffré
     *    dans le vault permet de re-fabriquer un jeton sans rien demander à
     *    l'utilisateur — la reconnexion doit être invisible.
     *
     * The password stays in the vault after a token login: it is the safety
     * net that makes every future session loss self-healing, so it is never
     * downgraded to null while the account remains active.
     */
    /**
     * @param force geste explicite de l'utilisateur (« Se reconnecter ») : il
     * ignore la fenêtre anti-rafale du mot de passe. La laisser s'appliquer à
     * une reconnexion demandée rendait le bouton sans effet pendant cinq minutes.
     */
    suspend fun restoreSession(
        accountId: String,
        force: Boolean = false,
    ): PronoteResult<PronoteSession> {
        val stored = vault.load(accountId) ?: return PronoteResult.Failure(PronoteError.SessionExpired)

        var lastFailure: PronoteError? = null

        // Un jeton vide n'est pas une session : le tenter renvoie une erreur du
        // serveur qui ressemble à de mauvais identifiants. On saute directement
        // au mot de passe du coffre.
        stored.token?.takeIf { it.isNotBlank() }?.let { token ->
            val restored = connector.restoreSession(
                token = token,
                schoolUrl = stored.schoolUrl,
                username = stored.username,
                deviceUuid = stored.deviceUuid.orEmpty(),
            )
            when (restored) {
                is PronoteResult.Success -> return commit(accountId, stored, restored.value)
                is PronoteResult.Failure -> {
                    lastFailure = restored.error
                    // Pronote vient de refuser la connexion (suspension
                    // temporaire, site indisponible) : relancer aussitôt le
                    // mot de passe, c'est une deuxième connexion qui prolonge
                    // le blocage. On rend la vraie erreur et on s'arrête là.
                    if (restored.error is PronoteError.TooManyAttempts ||
                        restored.error is PronoteError.PronoteUnavailable
                    ) {
                        return restored
                    }
                }
            }
        }

        stored.password?.takeIf { force || canTryPassword(accountId) }?.let { password ->
            lastPasswordAttempt[accountId] = clock()
            // L'uuid du coffre, pas un nouveau : le jeton lié reste valable.
            val reauth = connector.authenticate(
                stored.schoolUrl,
                stored.username,
                password,
                stored.deviceUuid,
            )
            when (reauth) {
                is PronoteResult.Success -> return commit(accountId, stored, reauth.value)
                is PronoteResult.Failure -> lastFailure = reauth.error
            }
        }

        Logger.warn("Session restore failed (token and password)")
        return PronoteResult.Failure(lastFailure ?: PronoteError.SessionExpired)
    }

    /**
     * Enregistre la session obtenue par une reconnexion et la transmet à
     * l'appelant — le seul endroit qui décide ce qui est gardé dans le vault.
     *
     * Un login par identifiants ne renvoie pas toujours de jeton mobile : ne
     * jamais écraser un jeton valide par une valeur vide, sinon la reconnexion
     * suivante part avec un jeton vide et échoue en « mauvais mot de passe ».
     */
    private fun commit(
        accountId: String,
        stored: SecureCredentialsManager.StoredCredentials,
        auth: PronoteAuthResult,
    ): PronoteResult<PronoteSession> {
        // Règle jeton/uuid : voir [SessionIdentity], testée à part. Un jeton n'est
        // valable que pour l'identité d'appareil qui l'a obtenu.
        val identity = SessionIdentity.stored(stored.token, stored.deviceUuid)
            .rotated(auth.token, auth.deviceUuid)
        vault.save(
            accountId,
            stored.copy(
                token = identity.token,
                schoolName = auth.schoolName,
                expiresAt = auth.expiresAt,
                deviceUuid = identity.deviceUuid,
            ),
        )
        lastPasswordAttempt.remove(accountId)
        return PronoteResult.Success(
            PronoteSession(
                token = auth.token,
                expiresAt = auth.expiresAt,
                schoolUrl = stored.schoolUrl,
                schoolName = auth.schoolName,
                connected = true,
            ),
        )
    }

    /**
     * Le mot de passe n'est rejoué qu'une fois par fenêtre : entre-temps le
     * jeton mobile (tournant, donc à jour après chaque reconnexion) suffit.
     */
    private fun canTryPassword(accountId: String): Boolean {
        val last = lastPasswordAttempt[accountId] ?: return true
        return clock() - last >= PASSWORD_RETRY_WINDOW_MS
    }

    /** Attempt a refresh; null when the session cannot be salvaged. */
    suspend fun refreshSession(accountId: String, force: Boolean = false): PronoteSession? =
        when (val result = restoreSession(accountId, force)) {
            is PronoteResult.Success -> result.value
            is PronoteResult.Failure -> null
        }
}

/**
 * Ce que [SessionManager] attend d'un coffre : lire, écrire, oublier.
 *
 * L'implémentation réelle chiffre avec Android Keystore ; les tests en ont une
 * en mémoire. Sans cette couture, la règle jeton/uuid — le cœur du correctif de
 * session — n'était vérifiable qu’avec un téléphone et un vrai compte PRONOTE.
 */
interface CredentialVault {
    fun load(accountId: String): SecureCredentialsManager.StoredCredentials?

    fun save(accountId: String, credentials: SecureCredentialsManager.StoredCredentials)

    fun clear(accountId: String)
}

/** Fenêtre minimale entre deux tentatives par mot de passe. */
private const val PASSWORD_RETRY_WINDOW_MS = 5 * 60_000L

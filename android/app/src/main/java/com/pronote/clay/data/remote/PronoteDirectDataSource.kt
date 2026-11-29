package com.pronote.clay.data.remote

import com.pronote.clay.core.Logger
import com.pronote.clay.core.PronoteError
import com.pronote.clay.core.PronoteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Connexion directe à Pronote, implémentée sur l'appareil d'après le protocole
 * public documenté par les wrappers open source (Pawnote — GPL-3.0-or-later,
 * pronotepy — MIT) et adapté aux serveurs PRONOTE 2024→2026.
 *
 * Spécificités 2026 découvertes et gérées ici :
 *  - la page à interroger est `mobile.{eleve,parent,professeur}.html` avec un
 *    User-Agent de l'application mobile PRONOTE (sans lui, le serveur renvoie
 *    une page « navigateur incompatible » sans données de session) ;
 *  - le marqueur de session est `Start ( {...} );}` ; le parseur tolère les
 *    espaces et la parenthèse `)` finale ; l'ancien parseur cherchait
 *    literallement `)}catch` et échouait, d'où le faux message « lien
 *    d'établissement invalide » ;
 *  - les numéros d'ordre des requêtes vont de 2 en 2 (1, 3, 5, …) ;
 *    l'ordre 1 est chiffré avec un IV zéro (16 octets nuls), les suivants
 *    avec l'IV réel ;
 *  - l'IV AES réel vaut MD5(ivTemp) ; la clé initiale vaut MD5("") ;
 *    l'Uuid transmis = IV brut en base64 quand MR/ER sont absents ou
 *    start.http = true ; Uuid chiffré RSA seulement si MR ou ER présents
 *    et start.http = false ;
 *  - la clé AES de session arrive dans `Authentification → cle` ;
 *    elle se déchiffre avec la clé du challenge, puis les codes virgulés
 *    deviennent les octets bruts de la clé (pronotepy `_enBytes`) ;
 *    la clé de session = MD5(de ces octets bruts) ;
 *  - sur les serveurs ≥ 2025.1.3 sans CrA/CoA, chiffrement et compression
 *    sont désactivés ; `dataSec` circule en objet JSON `{ "data": … }` ;
 *  - le challenge 2026 circule en clair et est chiffré tel quel ;
 *    la transformation « déchiffrer + 1 char sur 2 » du protocole Pawnote
 *    produit du charabia sur Pronote 2026 (ne pas l'appliquer) ;
 *  - pour le flux login avec jeton (compte de l'application mobile),
 *    cookie `appliMobile=1` sur la requête GET de page et les champs
 *    `enConnexionAppliMobile` / `demandeConnexionAppliMobile` sont inversés ;
 *    la clé challenge = MD5(user + SHA256(alea + jeton) hex MAJ) ;
 *    l'alea de la réponse Identification est inclus dans la dérivation ;
 *  - le jeton mobile est TOURNANT : chaque connexion par jeton en renvoie un
 *    nouveau (`jetonConnexionAppliMobile`). Garder l'ancien condamnait la
 *    reconnexion suivante, qui retombait sur le mot de passe — d'où une
 *    connexion par rafraîchissement, puis le blocage « trop de tentatives ».
 */
class PronoteDirectDataSource : PronoteDataSource {

    override val strategy: String = "Connexion directe — protocole PRONOTE"

    private data class ActiveSession(
        val refreshToken: String,
        val session: PronoteSession,
    )

    private val sessions = java.util.concurrent.ConcurrentHashMap<String, ActiveSession>()

    /**
     * Une seule connexion à la fois par compte. Les blocs de l'accueil (notes,
     * emploi du temps, devoirs, absences) demandent leurs données en parallèle :
     * avec une session morte, chacun se reconnectait de son côté, et PRONOTE
     * comptait autant de tentatives — jusqu'à bloquer le compte.
     */
    private val authLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /** Pauses anti-rafale, une par compte (voir [AuthGuard]). */
    private val guards = java.util.concurrent.ConcurrentHashMap<String, AuthGuard>()

    private fun guard(key: String): AuthGuard = guards.getOrPut(key) { AuthGuard() }

    private fun authLock(key: String): Mutex = authLocks.getOrPut(key) { Mutex() }

    override suspend fun authenticate(
        schoolUrl: String,
        username: String,
        password: String,
        deviceUuid: String?,
    ): PronoteResult<PronoteAuthResult> = withContext(Dispatchers.IO) {
        val key = sessionKey(schoolUrl, username)
        val guard = guard(key)
        guard.blocked()?.let { return@withContext PronoteResult.Failure(it) }
        return@withContext authLock(key).withLock {
            guard.blocked()?.let { return@withLock PronoteResult.Failure(it) }
            // L'identité du coffre est réutilisée : PRONOTE lie le jeton mobile à
            // l'uuid qui l'a obtenu, et un uuid neuf à chaque connexion par mot
            // de passe invalidait le jeton déjà enregistré.
            val uuid = deviceUuid?.takeIf { it.isNotBlank() }
                ?: java.util.UUID.randomUUID().toString()
            try {
                // Une autre connexion a pu aboutir pendant l'attente du verrou :
                // la réutiliser évite une tentative de plus, comptée par PRONOTE.
                sessions[key]?.let { active ->
                    return@withLock PronoteResult.Success(
                        PronoteAuthResult(
                            token = active.refreshToken,
                            expiresAt = Long.MAX_VALUE,
                            schoolName = establishmentName(active.session, schoolUrl),
                            payload = active.session.readSnapshot(),
                            deviceUuid = null,
                        ),
                    )
                }
                val session = PronoteSession.open(schoolUrl, AccountKind.STUDENT, tokenFlow = false)
                val login = session.loginWithCredentials(username, password, uuid)
                val payload = session.readSnapshot()
                sessions[key] = ActiveSession(login.refreshToken, session)
                guard.onLoginSucceeded()
                PronoteResult.Success(
                    PronoteAuthResult(
                        token = login.refreshToken,
                        expiresAt = Long.MAX_VALUE,
                        schoolName = establishmentName(session, schoolUrl),
                        payload = payload,
                        deviceUuid = uuid,
                    ),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                val mapped = mapError(error)
                guard.onLoginFailed(mapped)
                PronoteResult.Failure(mapped)
            }
        }
    }

    override suspend fun restoreSession(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
    ): PronoteResult<PronoteAuthResult> = withContext(Dispatchers.IO) {
        connectWithToken(token, schoolUrl, username, deviceUuid)
    }

    override suspend fun fetchAll(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
        periodId: String?,
    ): PronoteResult<PronoteRawPayload> = withContext(Dispatchers.IO) {
        val key = sessionKey(schoolUrl, username)
        val ready = ensureSession(key, token, schoolUrl, username, deviceUuid)
        if (ready is PronoteResult.Failure) return@withContext ready
        val session = sessions[key]?.session
            ?: return@withContext PronoteResult.Failure(PronoteError.SessionExpired)
        // La période mémorisée peut venir d'une autre année scolaire, ou avoir
        // été renommée : on lit alors la période par défaut. Renvoyer « session
        // expirée » pour ça laissait l'écran bloqué sur le trimestre précédent.
        val period = periodId?.let { id -> session.periods.firstOrNull { it.id == id } }
        try {
            val payload = session.readSnapshot(period)
            guard(key).onSessionRead()
            PronoteResult.Success(payload)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SessionExpiredError) {
            // La session Pronote est morte côté serveur (inactivité, ou
            // connexion ouverte depuis un autre appareil) : on la jète et on
            // retente une reconnexion silencieuse avec le jeton mobile.
            Logger.warn("Session Pronote expirée : reconnexion avec le jeton")
            sessions.remove(key)
            guard(key).onSessionLost()
            PronoteResult.Failure(mapError(error))
        } catch (error: Throwable) {
            PronoteResult.Failure(mapError(error))
        }
    }

    override suspend fun logout(token: String) {
        sessions.entries.removeAll { (_, session) -> session.refreshToken == token }
    }

    override suspend fun fetchTimetable(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
        weekStartIso: String,
    ): PronoteResult<List<PronoteLessonDto>> = withContext(Dispatchers.IO) {
        val key = sessionKey(schoolUrl, username)
        val ready = ensureSession(key, token, schoolUrl, username, deviceUuid)
        if (ready is PronoteResult.Failure) return@withContext ready
        val session = sessions[key]?.session
            ?: return@withContext PronoteResult.Failure(PronoteError.SessionExpired)
        try {
            val lessons = session.readTimetable(weekStartIso)
            guard(key).onSessionRead()
            PronoteResult.Success(lessons)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SessionExpiredError) {
            sessions.remove(key)
            guard(key).onSessionLost()
            PronoteResult.Failure(mapError(error))
        } catch (error: Throwable) {
            PronoteResult.Failure(mapError(error))
        }
    }

    override suspend fun fetchHomework(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
        fromIso: String,
        toIso: String,
    ): PronoteResult<List<PronoteHomeworkDto>> =
        withSession(token, schoolUrl, username, deviceUuid) { session ->
            session.readHomework(fromIso, toIso)
        }

    override suspend fun fetchAttendance(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
    ): PronoteResult<List<PronoteAttendanceDto>> =
        withSession(token, schoolUrl, username, deviceUuid) { session ->
            session.readAttendance()
        }

    /**
     * Exécute une lecture avec une session vivante, reconstruite une fois si
     * elle a expiré — même chaîne de repli que l'emploi du temps.
     */
    private suspend fun <T> withSession(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
        read: (PronoteSession) -> T,
    ): PronoteResult<T> = withContext(Dispatchers.IO) {
        val key = sessionKey(schoolUrl, username)
        val ready = ensureSession(key, token, schoolUrl, username, deviceUuid)
        if (ready is PronoteResult.Failure) return@withContext ready
        val session = sessions[key]?.session
            ?: return@withContext PronoteResult.Failure(PronoteError.SessionExpired)
        try {
            val value = read(session)
            guard(key).onSessionRead()
            PronoteResult.Success(value)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SessionExpiredError) {
            sessions.remove(key)
            guard(key).onSessionLost()
            PronoteResult.Failure(mapError(error))
        } catch (error: Throwable) {
            PronoteResult.Failure(mapError(error))
        }
    }

    /**
     * Récupère une session vivante : celle en mémoire, sinon une reconnexion
     * par jeton mobile. Un jeton vide n'est pas une session — inutile de le
     * présenter au serveur, qui répondrait « mauvais identifiants ».
     */
    private suspend fun ensureSession(
        key: String,
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
    ): PronoteResult<Unit> {
        if (sessions[key] != null) return PronoteResult.Success(Unit)
        if (token.isBlank()) return PronoteResult.Failure(PronoteError.SessionExpired)
        return when (val restored = connectWithToken(token, schoolUrl, username, deviceUuid)) {
            is PronoteResult.Failure -> restored
            is PronoteResult.Success -> PronoteResult.Success(Unit)
        }
    }

    /**
     * Reconnexion par jeton mobile, sérialisée et doublée d'une pause
     * anti-rafale.
     *
     * Deux garanties qui manquaient :
     *  - une seule connexion à la fois : un appelant qui attend le verrou
     *    réutilise la session ouverte entre-temps, au lieu d'en créer une
     *    deuxième (que PRONOTE compte comme une tentative) ;
     *  - le jeton renvoyé par PRONOTE est TOURNANT : on stocke le nouveau, sinon
     *    la reconnexion suivante part avec un jeton déjà consommé et retombe
     *    sur le mot de passe, encore et encore.
     */
    private suspend fun connectWithToken(
        token: String,
        schoolUrl: String,
        username: String,
        deviceUuid: String,
    ): PronoteResult<PronoteAuthResult> {
        val key = sessionKey(schoolUrl, username)
        val guard = guard(key)
        guard.blocked()?.let { return PronoteResult.Failure(it) }
        return withContext(Dispatchers.IO) {
            authLock(key).withLock {
                guard.blocked()?.let { return@withLock PronoteResult.Failure(it) }
                try {
                    val existing = sessions[key]
                    val session = existing?.session
                        ?: PronoteSession.open(schoolUrl, AccountKind.STUDENT, tokenFlow = true)
                    if (existing == null) {
                        val login = session.loginWithToken(username, token, deviceUuid)
                        val rotated = login.refreshToken.takeIf { it.isNotBlank() } ?: token
                        sessions[key] = ActiveSession(rotated, session)
                        guard.onLoginSucceeded()
                    }
                    val active = sessions[key]
                        ?: return@withLock PronoteResult.Failure(PronoteError.SessionExpired)
                    val payload = active.session.readSnapshot()
                    guard.onSessionRead()
                    PronoteResult.Success(
                        PronoteAuthResult(
                            token = active.refreshToken,
                            expiresAt = Long.MAX_VALUE,
                            schoolName = establishmentName(active.session, schoolUrl),
                            payload = payload,
                            deviceUuid = deviceUuid,
                        ),
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    val mapped = mapError(error)
                    sessions.remove(key)
                    if (error is SessionExpiredError) guard.onSessionLost() else guard.onLoginFailed(mapped)
                    PronoteResult.Failure(mapped)
                }
            }
        }
    }

    private fun sessionKey(schoolUrl: String, username: String) = "$schoolUrl|$username"

    /**
     * Nom de l'établissement, sans `!!` : un serveur qui répond sans ressource
     * utilisateur transformait une connexion réussie en « serveur injoignable ».
     * À défaut, on retombe sur l'hôte de l'adresse saisie.
     */
    private fun establishmentName(session: PronoteSession, schoolUrl: String): String =
        session.userResource?.establishmentName?.takeIf { it.isNotBlank() }
            ?: runCatching { java.net.URI(schoolUrl).host }.getOrNull()
            ?: schoolUrl

    private fun mapError(error: Throwable): PronoteError {
        Logger.error("Erreur du connecteur Pronote", error)
        return when (error) {
            is BadCredentialsError -> PronoteError.InvalidCredentials
            is SecurityRequiredError -> PronoteError.CaptchaRequired
            // « Adresse IP provisoirement suspendue » et « trop de tentatives »
            // ne sont pas une panne : c'est Pronote qui refuse nos connexions
            // pour un moment. Le dire évite de faire réessayer tout de suite.
            is SuspendedIPError, is RateLimitedError -> PronoteError.TooManyAttempts
            is BusyPageError -> PronoteError.PronoteUnavailable
            is AccessDeniedError, is AccountDisabledError -> PronoteError.InvalidCredentials
            is PageUnavailableError -> PronoteError.InvalidPronoteUrl
            is SessionExpiredError -> PronoteError.SessionExpired
            is ServerSideError -> PronoteError.ServerError
            is java.net.UnknownHostException,
            is java.net.ConnectException,
            is java.net.SocketTimeoutException,
            is javax.net.ssl.SSLException,
            is java.io.IOException -> PronoteError.NetworkUnavailable
            is ConnectorProtocolError -> PronoteError.ParsingError
            else -> PronoteError.UnknownError
        }
    }
}

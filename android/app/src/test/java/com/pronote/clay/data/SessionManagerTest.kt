package com.pronote.clay.data

import com.pronote.clay.core.PronoteError
import com.pronote.clay.core.PronoteResult
import com.pronote.clay.data.remote.PronoteAttendanceDto
import com.pronote.clay.data.remote.PronoteAuthResult
import com.pronote.clay.data.remote.PronoteCompatibilityLayer
import com.pronote.clay.data.remote.PronoteDataSource
import com.pronote.clay.data.remote.PronoteHomeworkDto
import com.pronote.clay.data.remote.PronoteLessonDto
import com.pronote.clay.data.remote.PronoteRawPayload
import com.pronote.clay.data.remote.PronoteStudentDto
import com.pronote.clay.data.security.SecureCredentialsManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Le câblage de la reconnexion, avec un coffre en mémoire et un connecteur
 * scripté : la règle jeton/uuid est testée à part ([SessionIdentityTest]), mais
 * c'est ici qu'on vérifie que SessionManager l'applique vraiment, qu'il
 * transmet l'identité du coffre au mot de passe et qu'il respecte l'anti-rafale.
 */
class SessionManagerTest {

    private class MemoryVault(
        var stored: SecureCredentialsManager.StoredCredentials?,
    ) : CredentialVault {
        override fun load(accountId: String): SecureCredentialsManager.StoredCredentials? = stored

        override fun save(
            accountId: String,
            credentials: SecureCredentialsManager.StoredCredentials,
        ) {
            stored = credentials
        }

        override fun clear(accountId: String) {
            stored = null
        }
    }

    private class ScriptedSource : PronoteDataSource {
        override val strategy = "test"

        var tokenResult: PronoteResult<PronoteAuthResult> =
            PronoteResult.Failure(PronoteError.SessionExpired)
        var passwordResult: PronoteResult<PronoteAuthResult> =
            PronoteResult.Failure(PronoteError.InvalidCredentials)

        /** Identité que le mot de passe a réellement reçue. */
        var lastDeviceUuid: String? = null
        var passwordCalls = 0

        override suspend fun authenticate(
            schoolUrl: String,
            username: String,
            password: String,
            deviceUuid: String?,
        ): PronoteResult<PronoteAuthResult> {
            passwordCalls++
            lastDeviceUuid = deviceUuid
            return passwordResult
        }

        override suspend fun restoreSession(
            token: String,
            schoolUrl: String,
            username: String,
            deviceUuid: String,
        ): PronoteResult<PronoteAuthResult> = tokenResult

        override suspend fun fetchAll(
            token: String,
            schoolUrl: String,
            username: String,
            deviceUuid: String,
            periodId: String?,
        ): PronoteResult<PronoteRawPayload> = PronoteResult.Failure(PronoteError.UnknownError)

        override suspend fun fetchTimetable(
            token: String,
            schoolUrl: String,
            username: String,
            deviceUuid: String,
            weekStartIso: String,
        ): PronoteResult<List<PronoteLessonDto>> =
            PronoteResult.Failure(PronoteError.UnknownError)

        override suspend fun fetchHomework(
            token: String,
            schoolUrl: String,
            username: String,
            deviceUuid: String,
            fromIso: String,
            toIso: String,
        ): PronoteResult<List<PronoteHomeworkDto>> =
            PronoteResult.Failure(PronoteError.UnknownError)

        override suspend fun fetchAttendance(
            token: String,
            schoolUrl: String,
            username: String,
            deviceUuid: String,
        ): PronoteResult<List<PronoteAttendanceDto>> =
            PronoteResult.Failure(PronoteError.UnknownError)

        override suspend fun logout(token: String) = Unit
    }

    private fun credentials(token: String?, uuid: String?) =
        SecureCredentialsManager.StoredCredentials(
            schoolUrl = "https://demo.index-education.net/pronote",
            schoolName = "Lycée Jean Moulin",
            username = "eleve",
            token = token,
            expiresAt = Long.MAX_VALUE,
            deviceUuid = uuid,
            password = "demo123",
        )

    private fun auth(token: String, uuid: String) = PronoteAuthResult(
        token = token,
        expiresAt = Long.MAX_VALUE,
        schoolName = "Lycée Jean Moulin",
        payload = PronoteRawPayload(
            student = PronoteStudentDto(),
            subjects = emptyList(),
            grades = emptyList(),
            subjectAverages = emptyList(),
        ),
        deviceUuid = uuid,
    )

    @Test
    fun `une reconnexion par jeton enregistre le jeton tournant`() = runBlocking {
        val vault = MemoryVault(credentials("jeton-ancien", "uuid-1"))
        val source = ScriptedSource().apply {
            tokenResult = PronoteResult.Success(auth("jeton-neuf", "uuid-1"))
        }
        val manager = SessionManager(PronoteCompatibilityLayer(source), vault) { 0L }

        val result = manager.restoreSession("acct")

        assertTrue(result is PronoteResult.Success)
        assertEquals("jeton-neuf", vault.stored?.token)
        assertEquals("uuid-1", vault.stored?.deviceUuid)
        assertEquals(0, source.passwordCalls)
    }

    @Test
    fun `le mot de passe reutilise l'identite du coffre`() = runBlocking {
        val vault = MemoryVault(credentials("jeton-ancien", "uuid-1"))
        val source = ScriptedSource().apply {
            passwordResult = PronoteResult.Success(auth("jeton-neuf", "uuid-1"))
        }
        val manager = SessionManager(PronoteCompatibilityLayer(source), vault) { 0L }

        manager.restoreSession("acct")

        // Un uuid neuf ici invalidait le jeton enregistré : plus de session
        // survivante, un login par mot de passe à chaque ouverture.
        assertEquals("uuid-1", source.lastDeviceUuid)
        assertEquals("jeton-neuf", vault.stored?.token)
    }

    @Test
    fun `un mot de passe refuse n'est pas rejoue dans la meme fenetre`() = runBlocking {
        val vault = MemoryVault(credentials("jeton-ancien", "uuid-1"))
        val source = ScriptedSource()
        var now = 0L
        val manager = SessionManager(PronoteCompatibilityLayer(source), vault) { now }

        manager.restoreSession("acct")
        now = 60_000L
        manager.restoreSession("acct")

        assertEquals(1, source.passwordCalls)
    }

    @Test
    fun `une reconnexion demandee ignore l'anti-rafale`() = runBlocking {
        val vault = MemoryVault(credentials("jeton-ancien", "uuid-1"))
        val source = ScriptedSource()
        var now = 0L
        val manager = SessionManager(PronoteCompatibilityLayer(source), vault) { now }

        manager.restoreSession("acct")
        now = 60_000L
        manager.restoreSession("acct", force = true)

        assertEquals(2, source.passwordCalls)
    }

    @Test
    fun `un compte bloque remonte la vraie cause sans rejouer le mot de passe`() = runBlocking {
        val vault = MemoryVault(credentials("jeton-ancien", "uuid-1"))
        val source = ScriptedSource().apply {
            tokenResult = PronoteResult.Failure(PronoteError.TooManyAttempts)
        }
        val manager = SessionManager(PronoteCompatibilityLayer(source), vault) { 0L }

        val result = manager.restoreSession("acct", force = true)

        assertTrue(result is PronoteResult.Failure)
        assertEquals(PronoteError.TooManyAttempts, (result as PronoteResult.Failure).error)
        assertEquals(0, source.passwordCalls)
    }

    @Test
    fun `un identifiant refuse remonte l'erreur d'identifiants`() = runBlocking {
        val vault = MemoryVault(credentials(null, "uuid-1"))
        val source = ScriptedSource()
        val manager = SessionManager(PronoteCompatibilityLayer(source), vault) { 0L }

        val result = manager.restoreSession("acct", force = true)

        assertEquals(
            PronoteError.InvalidCredentials,
            (result as PronoteResult.Failure).error,
        )
        assertNull(vault.stored?.token)
    }
}

package com.pronote.clay.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.data.local.LocalDataSource
import com.pronote.clay.data.remote.FakePronoteDataSource
import com.pronote.clay.data.remote.PronoteCompatibilityLayer
import com.pronote.clay.data.remote.PronoteGradeDto
import com.pronote.clay.data.remote.PronoteRawPayload
import com.pronote.clay.data.remote.PronoteStudentDto
import com.pronote.clay.data.remote.PronoteSubjectAverageDto
import com.pronote.clay.data.remote.PronoteSubjectDto
import com.pronote.clay.data.security.SecureCredentialsManager
import com.pronote.clay.domain.AverageSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Le moteur de moyenne, testé sur des réponses Pronote réelles : matières sans
 * note, matières sans moyenne officielle, coefficients absents.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PronoteRepositorySnapshotTest {

    private val repo: PronoteRepositoryImpl by lazy {
        val dataSource = FakePronoteDataSource()
        val connector = PronoteCompatibilityLayer(dataSource)
        val vault = object : CredentialVault {
            override fun load(accountId: String): SecureCredentialsManager.StoredCredentials? = null
            override fun save(accountId: String, credentials: SecureCredentialsManager.StoredCredentials) = Unit
            override fun clear(accountId: String) = Unit
        }
        PronoteRepositoryImpl(
            connector = connector,
            sessions = SessionManager(connector, vault),
            local = LocalDataSource(RuntimeEnvironment.getApplication()),
        )
    }

    private fun payload(
        subjects: List<PronoteSubjectDto>,
        grades: List<PronoteGradeDto>,
        averages: List<PronoteSubjectAverageDto> = emptyList(),
        generalAverage: Double? = null,
    ) = PronoteRawPayload(
        student = PronoteStudentDto(id = "s1", prenom = "Léa", nom = "Martin"),
        subjects = subjects,
        grades = grades,
        subjectAverages = averages,
        generalAverage = generalAverage,
        period = "T1",
        periodId = "p1",
    )

    private fun grade(id: String, subject: String, value: Double, coefficient: Double = 1.0) =
        PronoteGradeDto(
            id = id,
            matiere = subject,
            intitule = "Devoir",
            note = value,
            bareme = 20.0,
            coefficient = coefficient,
            date = "2026-10-02",
        )

    @Test
    fun `une matiere sans note ni moyenne n'est pas publiee a zero`() {
        val snapshot = repo.toSnapshot(
            payload(
                subjects = listOf(
                    PronoteSubjectDto(id = "maths", nom = "Maths", coefficient = 2.0),
                    PronoteSubjectDto(id = "latin", nom = "Latin", coefficient = 1.0),
                ),
                grades = listOf(grade("g1", "maths", 12.0)),
            ),
        )

        val maths = snapshot.subjectAverages.single()
        assertEquals("maths", maths.subjectId)
        assertEquals(12.0, maths.value, 0.001)
        assertEquals(AverageSource.CALCULATED, maths.source)
        assertTrue(snapshot.subjectAverages.none { it.subjectId == "latin" })
        assertEquals(12.0, snapshot.generalAverage!!.value, 0.001)
    }

    @Test
    fun `une moyenne figee tient compte d'une matiere sans moyenne officielle`() {
        val subjects = listOf(
            PronoteSubjectDto(id = "maths", nom = "Maths", coefficient = 4.0),
            PronoteSubjectDto(id = "anglais", nom = "Anglais", coefficient = 2.0),
        )
        val mathsOnly = payload(
            subjects = subjects,
            grades = listOf(grade("g1", "maths", 10.0)),
            averages = listOf(PronoteSubjectAverageDto(matiere = "maths", moyenne = 12.0, periode = "T1")),
            generalAverage = 12.0,
        )
        val previous = repo.toSnapshot(mathsOnly)
        assertEquals(AverageSource.OFFICIAL, previous.generalAverage!!.source)

        // Une note d'anglais arrive ; Pronote a déjà la moyenne de la matière
        // (16) mais renvoie encore l'ancienne moyenne générale (12).
        val afterGrade = mathsOnly.copy(
            grades = listOf(grade("g1", "maths", 10.0), grade("g2", "anglais", 16.0)),
            subjectAverages = listOf(
                PronoteSubjectAverageDto(matiere = "maths", moyenne = 12.0, periode = "T1"),
                PronoteSubjectAverageDto(matiere = "anglais", moyenne = 16.0, periode = "T1"),
            ),
        )
        val snapshot = repo.toSnapshot(afterGrade, previous)

        // (12 × 4 + 16 × 2) / 6 = 13,33 — et non 12,00 faute d'anglais.
        val english = snapshot.subjectAverages.find { it.subjectId == "anglais" }
        assertEquals(16.0, english!!.value, 0.001)
        val average = snapshot.generalAverage!!
        assertEquals(13.33, average.value, 0.011)
        assertEquals(AverageSource.CALCULATED, average.source)
        assertEquals(12.0, average.officialValue!!, 0.001)
    }

    @Test
    fun `un coefficient absent pese avec les coefficients des notes`() {
        val snapshot = repo.toSnapshot(
            payload(
                subjects = listOf(
                    PronoteSubjectDto(id = "maths", nom = "Maths", coefficient = null),
                    PronoteSubjectDto(id = "anglais", nom = "Anglais", coefficient = null),
                ),
                grades = listOf(
                    grade("g1", "maths", 10.0, coefficient = 2.0),
                    grade("g2", "maths", 14.0, coefficient = 1.0),
                    grade("g3", "anglais", 16.0, coefficient = 1.0),
                ),
                averages = listOf(
                    PronoteSubjectAverageDto(matiere = "maths", moyenne = 12.0, periode = "T1"),
                    PronoteSubjectAverageDto(matiere = "anglais", moyenne = 16.0, periode = "T1"),
                ),
            ),
        )

        assertEquals(3.0, snapshot.subjects.first { it.id == "maths" }.coefficient, 0.001)
        assertEquals(1.0, snapshot.subjects.first { it.id == "anglais" }.coefficient, 0.001)
        // (12 × 3 + 16 × 1) / 4 = 13,00 — une moyenne simple donnerait 14,00.
        assertEquals(13.0, snapshot.generalAverage!!.value, 0.001)
        assertEquals(AverageSource.CALCULATED, snapshot.generalAverage!!.source)
    }

    @Test
    fun `un devoir bonus et un devoir facultatif suivent les regles de Pronote`() {
        val snapshot = repo.toSnapshot(
            payload(
                subjects = listOf(
                    PronoteSubjectDto(id = "maths", nom = "Maths", coefficient = 2.0),
                    PronoteSubjectDto(id = "anglais", nom = "Anglais", coefficient = 1.0),
                ),
                grades = listOf(
                    grade("m1", "maths", 12.0),
                    grade("m2", "maths", 16.0),
                    grade("m3", "maths", 17.0).copy(estBonus = true),
                    grade("a1", "anglais", 16.0),
                    grade("a2", "anglais", 18.0),
                    grade("a3", "anglais", 20.0).copy(estFacultatif = true),
                    grade("a4", "anglais", 17.0).copy(estFacultatif = true),
                ),
            ),
        )

        // Maths : (12 + 16 + 7) / 2 = 17,5. Anglais : (16 + 18 + 20) / 3 = 18
        // (la facultative 17 ferait baisser, elle est ignorée).
        assertEquals(17.5, snapshot.subjectAverages.first { it.subjectId == "maths" }.value, 0.001)
        assertEquals(18.0, snapshot.subjectAverages.first { it.subjectId == "anglais" }.value, 0.001)
        assertTrue(snapshot.grades.first { it.id == "m3" }.isBonus)
        assertTrue(snapshot.grades.first { it.id == "a3" }.isOptional)
    }

    @Test
    fun `une matiere sans note ni moyenne garde une ligne sans moyenne`() {
        val snapshot = repo.toSnapshot(
            payload(
                subjects = listOf(PronoteSubjectDto(id = "latin", nom = "Latin", coefficient = 1.0)),
                grades = emptyList(),
            ),
        )

        assertTrue(snapshot.subjectAverages.isEmpty())
        assertNull(snapshot.generalAverage)
        assertEquals(1.0, snapshot.subjects.single().coefficient, 0.001)
    }
}

package com.pronote.clay.data.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Décodage des notes Pronote : une annotation n'est pas une note, et
 * l'absence injustifiée ou le travail non rendu comptent comme un 0.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PronotePayloadParserTest {

    @Test
    fun `une note simple est comptee`() {
        assertEquals(15.5, parsePronoteGrade("15,5")!!, 0.0)
    }

    @Test
    fun `un suffixe de type nul reste une note`() {
        assertEquals(12.0, parsePronoteGrade("12|0")!!, 0.0)
    }

    @Test
    fun `les annotations sans note sont ignorees`() {
        for (raw in listOf("", "   ", "|1", "|2", "|3", "|4", "|5", "|8", "abc")) {
            assertNull("« $raw » n'est pas une note", parsePronoteGrade(raw))
        }
    }

    @Test
    fun `les absences et travaux non rendus comptent zero`() {
        for (raw in listOf("|6", "|7")) {
            assertEquals("« $raw » doit compter comme un 0", 0.0, parsePronoteGrade(raw)!!, 0.0)
        }
    }

    @Test
    fun `une valeur Pronote enveloppee se lit comme un nombre`() {
        val wrapped = JSONObject().put("coefficient", JSONObject().put("V", "2,5"))

        assertEquals(2.5, pronoteDouble(wrapped, "coefficient")!!, 0.0)
        assertNull(pronoteDouble(wrapped, "absent"))
    }

    @Test
    fun `les dates Pronote acceptent tableau, francais et ISO`() {
        assertEquals("2026-10-02", parsePronoteDate(JSONArray().put(2026).put(10).put(2)))
        assertEquals("2026-10-02", parsePronoteDate(JSONObject().put("V", "02/10/2026")))
        assertEquals("2026-10-02", parsePronoteDate("2026-10-02T08:00:00"))
    }

    @Test
    fun `une reponse DernieresNotes realiste est decodee sans note fantome`() {
        val response = JSONObject()
            .put(
                "listeDevoirs",
                JSONObject().put(
                    "V",
                    JSONArray()
                        .put(
                            devoir(
                                id = "g1",
                                subject = service("maths", "MATHS"),
                                note = "15",
                                coefficient = 2,
                                date = JSONArray().put(2026).put(10).put(2),
                            ),
                        )
                        .put(
                            devoir(
                                id = "g2",
                                subject = service("maths", "MATHS"),
                                note = "|1",
                                date = JSONObject().put("V", "03/10/2026"),
                            ),
                        )
                        .put(
                            devoir(
                                id = "g3",
                                subject = service("maths", "MATHS"),
                                date = JSONObject().put("V", "04/10/2026"),
                            ),
                        )
                        .put(
                            devoir(
                                id = "g4",
                                subject = service("maths", "MATHS"),
                                note = "|6",
                                date = JSONObject().put("V", "05/10/2026"),
                            ),
                        )
                        .put(
                            devoir(
                                id = "g5",
                                subject = service("anglais", "ANGLAIS"),
                                note = "|3",
                                date = JSONObject().put("V", "06/10/2026"),
                            ),
                        )
                        .put(
                            devoir(
                                id = "g6",
                                subject = service("espagnol", "ESPAGNOL"),
                                note = "14,5",
                                date = JSONObject().put("V", "2026-10-07"),
                            ).put("estBonus", true).put("estFacultatif", true),
                        ),
                ),
            )
            .put(
                "listeServices",
                JSONObject().put(
                    "V",
                    JSONArray()
                        .put(service("maths", "MATHS").put("moyEleve", JSONObject().put("V", "14,2")))
                        .put(service("anglais", "ANGLAIS")),
                ),
            )
            .put("moyGenerale", JSONObject().put("V", "13,75"))

        val payload = parseSnapshotResponse(
            response = response,
            student = PronoteStudentDto(id = "s1", prenom = "Léa", nom = "Martin"),
            active = PronotePeriodDto(id = "p1", name = "T1"),
            periods = listOf(PronotePeriodDto(id = "p1", name = "T1")),
        )

        // Notes réelles uniquement : l'annotation |1, le devoir sans note et
        // l'annotation |3 sont écartés ; |6 compte 0 ; le bonus reste présent.
        assertEquals(listOf("15.0", "0.0", "14.5"), payload.grades.map { it.note.toString() })
        assertEquals(listOf("2026-10-02", "2026-10-05", "2026-10-07"), payload.grades.map { it.date })

        val zero = payload.grades.first { it.id == "g4" }
        assertEquals(false, zero.nonSignificatif)
        val bonus = payload.grades.first { it.id == "g6" }
        assertEquals(true, bonus.estBonus)
        assertEquals(true, bonus.estFacultatif)

        // La matière dont le seul devoir est une annotation reste listée.
        assertEquals(setOf("maths", "anglais", "espagnol"), payload.subjects.map { it.id }.toSet())
        assertEquals(14.2, payload.subjectAverages.single().moyenne, 0.0)
        assertEquals("maths", payload.subjectAverages.single().matiere)
        assertEquals(13.75, payload.generalAverage!!, 0.0)
        assertEquals("T1", payload.period)
        assertEquals("p1", payload.periodId)
        assertNotNull(payload.grades.first { it.id == "g1" }.coefficient)
    }

    private fun service(id: String, name: String) = JSONObject().put("N", id).put("L", name)

    private fun devoir(
        id: String,
        subject: JSONObject,
        note: String? = null,
        coefficient: Int? = null,
        date: Any? = null,
    ) = JSONObject().apply {
        put("N", id)
        put("service", JSONObject().put("V", subject))
        if (note != null) put("note", JSONObject().put("V", note))
        if (coefficient != null) put("coefficient", coefficient)
        if (date != null) put("date", JSONObject().put("V", date))
    }
}

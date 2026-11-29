package com.pronote.clay.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.data.remote.parseHomework
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Le cahier de textes ne doit plus se vider sur un détail d'emballage.
 *
 * En 1.6.15 la plage de semaines partait dans une chaîne littérale
 * (`"[$firstWeek..$lastWeek]"`) : Pronote ne comprenait pas la demande et
 * l'écran restait sur « Rien à faire » alors que des devoirs existaient. Ces
 * tests figent la forme documentée du protocole (`ListeTravauxAFaire.V`) et les
 * variantes que les serveurs renvoient réellement.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HomeworkParserTest {

    private fun homework(
        id: String,
        description: Any? = null,
        due: Any? = null,
        subject: String? = "Mathématiques",
        attachments: List<String> = emptyList(),
    ): JSONObject = JSONObject().apply {
        put("N", id)
        subject?.let { name ->
            put(
                "Matiere",
                JSONObject().put("_T", 24).put(
                    "V",
                    JSONObject().put("N", "mat-1").put("L", name),
                ),
            )
        }
        description?.let { put("descriptif", JSONObject().put("_T", 21).put("V", it)) }
        due?.let { put("PourLe", JSONObject().put("_T", 7).put("V", it)) }
        if (attachments.isNotEmpty()) {
            put(
                "ListePieceJointe",
                JSONObject().put("_T", 24).put(
                    "V",
                    JSONArray(attachments.map { JSONObject().put("L", it) }),
                ),
            )
        }
    }

    private fun wrap(key: String, vararg items: JSONObject): JSONObject =
        JSONObject().put(
            "data",
            JSONObject().put(key, JSONObject().put("_T", 24).put("V", JSONArray(items))),
        )

    @Test
    fun `lit la liste documentee du protocole`() {
        val response = wrap(
            "ListeTravauxAFaire",
            homework(
                id = "h1",
                description = "<p>Lire le chapitre 3</p>",
                due = "30/11/2026",
                attachments = listOf("chapitre-3.pdf"),
            ),
        )

        val parsed = parseHomework(response)

        assertEquals(1, parsed.size)
        assertEquals("Mathématiques", parsed[0].nomMatiere)
        assertEquals("Lire le chapitre 3", parsed[0].description.orEmpty())
        assertEquals("2026-11-30", parsed[0].pourLe)
        assertEquals(listOf("chapitre-3.pdf"), parsed[0].piecesJointes)
    }

    @Test
    fun `accepte une liste directe sous une cle en minuscules`() {
        val response = JSONObject().put(
            "data",
            JSONObject().put("listeTravauxAFaire", JSONArray(listOf(homework("h2", "Relire la leçon"))))
        )

        assertEquals(1, parseHomework(response).size)
    }

    @Test
    fun `descend dans un groupement par jour`() {
        val day = JSONObject().put(
            "listeTravaux",
            JSONObject().put("_T", 24).put("V", JSONArray(listOf(homework("h3", "Exercice 4 p. 112")))),
        )
        val response = JSONObject().put(
            "ListeTravauxAFaire",
            JSONObject().put("_T", 24).put("V", JSONArray(listOf(day))),
        )

        val parsed = parseHomework(response)

        assertEquals(1, parsed.size)
        assertEquals("Exercice 4 p. 112", parsed[0].description)
    }

    @Test
    fun `garde un devoir date sans consigne redigee`() {
        val response = wrap("ListeTravauxAFaire", homework(id = "h4", due = "01/12/2026"))

        val parsed = parseHomework(response)

        assertEquals(1, parsed.size)
        assertEquals("2026-12-01", parsed[0].pourLe)
        assertTrue(parsed[0].description.orEmpty().isBlank())
    }

    @Test
    fun `lit une consigne envoyee en fragments`() {
        val fragments = JSONArray(listOf("Lire les pages 12 à 18", "puis répondre aux questions"))
        val response = wrap(
            "ListeTravauxAFaire",
            homework(id = "h5", description = fragments, due = "02/12/2026"),
        )

        val description = parseHomework(response).single().description.orEmpty()

        assertTrue(description.contains("Lire les pages 12 à 18"))
        assertTrue(description.contains("répondre aux questions"))
    }

    @Test
    fun `lit une date en tableau`() {
        val date = JSONArray(listOf(2026, 12, 3, 8, 0))
        val response = wrap("ListeTravauxAFaire", homework(id = "h6", description = "TP", due = date))

        assertEquals("2026-12-03", parseHomework(response).single().pourLe)
    }

    @Test
    fun `ecarte une entree totalement vide`() {
        val empty = JSONObject().put("N", "h7")
        val response = wrap("ListeTravauxAFaire", empty)

        assertTrue(parseHomework(response).isEmpty())
    }
}

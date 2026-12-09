package com.pronote.clay.notifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.Grade
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Une note n'est annoncée qu'une fois, quelles que soient les synchros.
 *
 * Le symptôme rapporté était « une notification toutes les heures » : la
 * détection par instantanés reproposait la même note dès que sa référence
 * manquait, était périmée ou changeait d'identifiant. Cette mémoire retient le
 * contenu, pas l'identifiant, et survit au processus.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GradeAlertsTest {

    private fun alerts() = GradeAlerts(RuntimeEnvironment.getApplication())

    private fun grade(
        id: String = "g1",
        value: Double = 12.0,
        date: String = "2026-01-10",
        title: String = "Contrôle",
    ) = Grade(
        id = id,
        subjectId = "s1",
        title = title,
        value = value,
        maxValue = 20.0,
        coefficient = 1.0,
        date = date,
    )

    private fun GradeAlerts.take(account: String, grades: List<Grade>): Grade? =
        runBlocking { firstUnseen(account, grades) }

    @Test
    fun `une note n'est annoncée qu'une fois`() {
        val alerts = alerts()
        val note = grade()
        assertEquals("g1", alerts.take("compte-une-fois", listOf(note))?.id)
        assertNull(alerts.take("compte-une-fois", listOf(note)))
    }

    /** Le cas rapporté : dix passages horaires, une seule notification. */
    @Test
    fun `des synchros horaires répétées ne sonnent qu'une fois`() {
        val alerts = alerts()
        val note = grade()
        assertNotNull(alerts.take("compte-heure", listOf(note)))
        repeat(10) { assertNull(alerts.take("compte-heure", listOf(note))) }
    }

    /** La mémoire est écrite sur disque : une autre instance la relit. */
    @Test
    fun `la mémoire survit à une nouvelle instance`() {
        assertNotNull(alerts().take("compte-disque", listOf(grade())))
        assertNull(alerts().take("compte-disque", listOf(grade())))
    }

    /** Le serveur peut renuméroter une note : son contenu, lui, ne change pas. */
    @Test
    fun `une note renumérotée n'est pas réannoncée`() {
        val alerts = alerts()
        assertNotNull(alerts.take("compte-renumerote", listOf(grade("g1"))))
        assertNull(alerts.take("compte-renumerote", listOf(grade("g-42"))))
    }

    /** [unseen] ne retient rien : deux lectures voient la même note inédite. */
    @Test
    fun `unseen ne retient rien et ignore la renumérotation`() {
        val alerts = alerts()

        assertEquals(1, runBlocking { alerts.unseen("compte-unseen", listOf(grade("g-7"))) }.size)
        assertEquals(1, runBlocking { alerts.unseen("compte-unseen", listOf(grade("g-8"))) }.size)
        assertTrue(alerts.decisions("compte-unseen").isEmpty())
    }

    @Test
    fun `une vraie nouvelle note passe`() {
        val alerts = alerts()
        assertNotNull(alerts.take("compte-nouvelle", listOf(grade("g1", value = 12.0))))
        assertNotNull(
            alerts.take(
                "compte-nouvelle",
                listOf(grade("g2", value = 15.0, date = "2026-01-12", title = "DM")),
            ),
        )
    }

    /** Deux notes rendues ensemble : une seule alerte, les deux sont retenues. */
    @Test
    fun `deux notes reçues ensemble ne sonnent qu'une fois`() {
        val alerts = alerts()
        val first = grade("g1", value = 12.0)
        val second = grade("g2", value = 15.0, date = "2026-01-12", title = "DM")

        assertEquals("g1", alerts.take("compte-lot", listOf(first, second))?.id)
        assertNull(alerts.take("compte-lot", listOf(first)))
        assertNull(alerts.take("compte-lot", listOf(second)))
    }

    @Test
    fun `les comptes ne se contaminent pas`() {
        val alerts = alerts()
        assertNotNull(alerts.take("compte-a", listOf(grade())))
        assertNotNull(alerts.take("compte-b", listOf(grade())))
    }

    @Test
    fun `supprimer mes données oublie les notes annoncées`() {
        val alerts = alerts()
        assertNotNull(alerts.take("compte-efface", listOf(grade())))
        runBlocking { alerts.forget("compte-efface") }
        assertNotNull(alerts.take("compte-efface", listOf(grade())))
    }

    /** Le journal dit pourquoi une note a sonné, puis pourquoi elle se tait. */
    @Test
    fun `le journal explique une annonce puis un silence`() {
        val alerts = alerts()
        val note = grade()
        alerts.take("compte-journal", listOf(note))
        alerts.take("compte-journal", listOf(note))

        // La plus récente d'abord : le silence, puis l'annonce qui l'a précédé.
        val entries = alerts.decisions("compte-journal")
        assertEquals(2, entries.size)
        assertEquals(GradeAlerts.ALREADY, entries[0].outcome)
        assertEquals(0, entries[0].unseen)
        assertTrue(entries[1].posted)
        assertEquals(GradeAlerts.ANNOUNCED, entries[1].outcome)
        assertEquals(1, entries[1].received)
        assertEquals(1, entries[1].unseen)
        assertTrue(entries[1].note.contains("Contrôle"))
    }

    /** Un silence dû au réglage coupé se lit, sans consommer la note. */
    @Test
    fun `le journal note un réglage coupé sans retenir la note`() {
        val alerts = alerts()
        assertNull(
            runBlocking { alerts.firstUnseen("compte-coupe", listOf(grade()), notify = false) },
        )
        assertEquals(GradeAlerts.DISABLED, alerts.decisions("compte-coupe").first().outcome)
        assertNotNull(alerts.take("compte-coupe", listOf(grade())))
    }

    @Test
    fun `supprimer mes données efface aussi le journal`() {
        val alerts = alerts()
        assertNotNull(alerts.take("compte-journal-efface", listOf(grade())))
        assertTrue(alerts.decisions("compte-journal-efface").isNotEmpty())
        runBlocking { alerts.forget("compte-journal-efface") }
        assertTrue(alerts.decisions("compte-journal-efface").isEmpty())
    }
}

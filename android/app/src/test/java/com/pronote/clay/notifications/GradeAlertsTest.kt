package com.pronote.clay.notifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.Grade
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}

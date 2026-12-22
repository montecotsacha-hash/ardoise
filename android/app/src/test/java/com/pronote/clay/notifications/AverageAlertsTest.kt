package com.pronote.clay.notifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.Student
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
 * L'alerte de moyenne ne parle qu'une fois par vraie évolution.
 *
 * Le symptôme rapporté était une notification par heure alors que la moyenne
 * affichée n'avait pas bougé. Trois causes s'y prêtaient : l'aller-retour entre
 * l'officielle et notre estimation, une référence écrite en asynchrone (donc
 * perdue quand le worker meurt juste après sa synchro) et, enfin, un
 * déclencheur qui ne regardait pas si une note était réellement arrivée — deux
 * valeurs officielles alternantes, ou un ordre de renvoi différent, sonnaient
 * à chaque synchro.
 *
 * La règle exige désormais une valeur OFFICIELLE, du même trimestre, à 0,05 de
 * la dernière annoncée, ET une note nouvelle détectée dans cette synchro
 * (détection par ensembles d'identifiants, donc insensible à l'ordre).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AverageAlertsTest {

    private fun alerts() = AverageAlerts(RuntimeEnvironment.getApplication())

    private fun AverageAlerts.take(
        account: String,
        snapshot: SchoolSnapshot?,
        newGrades: List<Grade> = emptyList(),
    ): String? = runBlocking { takeAlert(account, snapshot, newGrades)?.body }

    /** Le chemin réel : l'alerte décidée part, puis elle est retenue. */
    private fun AverageAlerts.send(
        account: String,
        snapshot: SchoolSnapshot?,
        newGrades: List<Grade> = emptyList(),
    ): String? = runBlocking {
        val alert = takeAlert(account, snapshot, newGrades) ?: return@runBlocking null
        markAnnounced(alert)
        alert.body
    }

    private fun grade(id: String = "g1", value: Double = 12.0) = Grade(
        id = id,
        subjectId = "s1",
        title = "Contrôle",
        value = value,
        maxValue = 20.0,
        coefficient = 1.0,
        date = "2026-01-10",
    )

    private fun snapshot(
        value: Double,
        period: String = "T2",
        source: AverageSource = AverageSource.OFFICIAL,
        grades: List<Grade> = listOf(grade()),
    ) = SchoolSnapshot(
        student = Student("eleve-test", "Camille", "Leroy", "3e B", "Collège de test"),
        subjects = emptyList(),
        grades = grades,
        subjectAverages = emptyList(),
        generalAverage = GeneralAverage(
            value = value,
            period = period,
            source = source,
            updatedAt = 0L,
        ),
        history = emptyList(),
        fetchedAt = 0L,
    )

    @Test
    fun `la première moyenne officielle pose la référence sans sonner`() {
        assertNull(alerts().take("compte-reference", snapshot(12.0)))
    }

    @Test
    fun `l'oscillation estimation-officielle ne sonne jamais`() {
        val account = "compte-oscillation"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00)))
        assertNull(alerts.take(account, snapshot(12.10, source = AverageSource.CALCULATED)))
        assertNull(alerts.take(account, snapshot(12.00)))
        assertNull(alerts.take(account, snapshot(12.10, source = AverageSource.CALCULATED)))
        assertNull(alerts.take(account, snapshot(12.00)))
    }

    /**
     * Le cas rapporté : une synchro par heure, aucune note nouvelle, et
     * l'officielle qui alterne entre deux valeurs. Aucune ne doit sonner.
     */
    @Test
    fun `des synchros horaires sans note nouvelle ne sonnent jamais`() {
        val account = "compte-heure"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00)))
        repeat(8) { round ->
            val oscillating = if (round % 2 == 0) 12.10 else 12.00
            assertNull(alerts.take(account, snapshot(oscillating)))
        }
    }

    /**
     * Même scénario, mais le serveur renvoie les notes dans un ordre différent
     * à chaque passage : sans détection par ensembles d'identifiants, chaque
     * ordre aurait été pris pour une arrivée de notes.
     */
    @Test
    fun `un ordre de notes différent à chaque synchro ne sonne jamais`() {
        val account = "compte-ordre-horaire"
        val alerts = alerts()
        val a = grade("g1", 12.0)
        val b = grade("g2", 15.0)

        assertNull(alerts.take(account, snapshot(13.50, grades = listOf(a, b))))
        repeat(6) { round ->
            val grades = if (round % 2 == 0) listOf(b, a) else listOf(a, b)
            val value = if (round % 3 == 0) 13.55 else 13.50
            assertNull(alerts.take(account, snapshot(value, grades = grades)))
        }
    }

    @Test
    fun `une note nouvelle qui change la moyenne sonne une seule fois`() {
        val account = "compte-evolution"
        val alerts = alerts()
        val first = grade("g1", 12.0)
        val added = grade("g2", 16.0)
        val after = listOf(first, added)

        assertNull(alerts.take(account, snapshot(12.00, grades = listOf(first))))
        assertNotNull(alerts.take(account, snapshot(12.20, grades = after), listOf(added)))
        // La note est désormais connue : plus rien à annoncer, même des heures
        // plus tard et quel que soit l'ordre de renvoi.
        assertNull(alerts.take(account, snapshot(12.20, grades = after)))
        assertNull(alerts.take(account, snapshot(12.20, grades = listOf(added, first))))
    }

    @Test
    fun `une moyenne stable malgré une note nouvelle reste muette`() {
        val account = "compte-stable"
        val alerts = alerts()
        val added = grade("g2", 12.0)

        assertNull(alerts.take(account, snapshot(12.00)))
        assertNull(alerts.take(account, snapshot(12.00), listOf(added)))
    }

    @Test
    fun `une correction de note ne sonne pas comme une moyenne qui change`() {
        val account = "compte-correction"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00, grades = listOf(grade("g1", 12.0)))))
        // Correction du même identifiant : la moyenne bouge, mais aucune note
        // n'est arrivée — ce n'est pas une nouvelle, on se tait.
        assertNull(alerts.take(account, snapshot(14.00, grades = listOf(grade("g1", 14.0)))))
    }

    @Test
    fun `une valeur officielle qui bouge sans note nouvelle reste muette`() {
        val account = "compte-recalcul"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00)))
        assertNull(alerts.take(account, snapshot(12.40)))
        assertNull(alerts.take(account, snapshot(12.40)))
    }

    @Test
    fun `un écart sous le seuil reste muet`() {
        val account = "compte-seuil"
        val alerts = alerts()
        val grades = listOf(grade())
        val added = grade("g2", 12.04)

        assertNull(alerts.take(account, snapshot(12.00, grades = grades)))
        assertNull(alerts.take(account, snapshot(12.02, grades = grades + added), listOf(added)))
    }

    @Test
    fun `changer de trimestre n'est pas un changement de moyenne`() {
        val account = "compte-trimestre"
        val alerts = alerts()
        val added = grade("g9", 14.5)

        assertNull(alerts.take(account, snapshot(12.00, period = "T2")))
        assertNull(alerts.take(account, snapshot(14.00, period = "T1")))
        assertNotNull(
            alerts.take(
                account,
                snapshot(14.50, period = "T1", grades = listOf(added)),
                listOf(added),
            ),
        )
    }

    @Test
    fun `le journal dit pourquoi une alerte est partie ou non`() {
        val account = "compte-journal"
        val alerts = alerts()
        val added = grade("g2", 16.0)

        alerts.take(account, snapshot(12.00))
        alerts.take(account, snapshot(12.20), listOf(added))
        alerts.take(account, snapshot(12.20))
        alerts.take(account, snapshot(12.10, source = AverageSource.CALCULATED), listOf(added))

        val log = alerts.decisions(account)
        assertEquals(4, log.size)

        // Le journal se lit du plus récent au plus ancien.
        assertEquals("moyenne calculée, pas officielle", log[0].outcome)
        assertEquals("aucune note nouvelle", log[1].outcome)
        assertEquals("notifiée", log[2].outcome)
        assertTrue(log[2].posted)
        assertEquals(1, log[2].newGrades)
        assertEquals("12,20/20", log[2].average)
        assertEquals("officielle", log[2].source)
        assertEquals("T2", log[2].period)
        // La première synchro n'a aucune note nouvelle : c'est la raison qui
        // s'affiche, même si la référence manque aussi.
        assertEquals("aucune note nouvelle", log[3].outcome)
        assertEquals("aucune", log[3].baseline)
        assertEquals("12,00/20", log[3].average)
    }

    @Test
    fun `le journal cite la référence et l'écart trop faible`() {
        val account = "compte-journal-seuil"
        val alerts = alerts()
        val added = grade("g2", 12.04)

        alerts.take(account, snapshot(12.00))
        alerts.take(account, snapshot(12.02, grades = listOf(grade(), added)), listOf(added))

        val log = alerts.decisions(account)
        assertEquals("écart sous 0,05", log[0].outcome)
        assertEquals("12,00/20 (T2)", log[0].baseline)
        assertEquals(1, log[0].newGrades)
    }

    @Test
    fun `supprimer mes données efface la référence et le journal`() = runBlocking {
        val account = "compte-suppression"
        val alerts = alerts()

        alerts.take(account, snapshot(12.00))
        assertNotNull(alerts.baseline(account))
        assertTrue(alerts.decisions(account).isNotEmpty())

        alerts.forget(account)

        assertNull(alerts.baseline(account))
        assertTrue(alerts.decisions(account).isEmpty())
    }

    @Test
    fun `le journal garde les dernières décisions`() {
        val account = "compte-cap"
        repeat(AverageAlerts.MAX_DECISIONS + 5) { alerts().take(account, snapshot(12.00)) }

        assertEquals(AverageAlerts.MAX_DECISIONS, alerts().decisions(account).size)
    }

    @Test
    fun `le journal s'efface`() = runBlocking {
        val account = "compte-effacement"
        val alerts = alerts()

        alerts.take(account, snapshot(12.00))
        assertTrue(alerts.decisions(account).isNotEmpty())
        alerts.clearDecisions(account)
        assertTrue(alerts.decisions(account).isEmpty())
    }

    /**
     * Le cas horaire : la moyenne oscille entre deux valeurs officielles. Chaque
     * valeur ne sonne qu'une fois, l'aller-retour ensuite se tait.
     */
    @Test
    fun `une valeur déjà annoncée ne resonne pas`() {
        val account = "compte-oscillation"
        val note = grade()

        // La première valeur annoncée EST partie : sans envoi, elle ne compterait pas.
        assertNull(alerts().send(account, snapshot(15.60), listOf(note)))
        assertNotNull(alerts().send(account, snapshot(15.70), listOf(note)))
        assertNotNull(alerts().send(account, snapshot(15.60), listOf(note)))
        assertNull(alerts().send(account, snapshot(15.70), listOf(note)))
        assertNull(alerts().send(account, snapshot(15.60), listOf(note)))

        assertEquals(
            AverageAlerts.ALREADY_ANNOUNCED,
            alerts().decisions(account).first().outcome,
        )
    }

    /**
     * Une alerte décidée mais jamais envoyée — une note a pris sa place dans le
     * worker — ne doit pas enterrer cette valeur : quand la moyenne y revient
     * avec une vraie note, elle doit sonner.
     */
    @Test
    fun `une valeur décidée sans envoi peut encore sonner`() {
        val account = "compte-envoi-reel"
        val alerts = alerts()
        val base = grade("g1", 14.0)
        val second = grade("g2", 12.0)
        val third = grade("g3", 16.0)
        val fourth = grade("g4", 9.0)

        // Référence à 15,60, aucune note nouvelle : rien à annoncer.
        assertNull(alerts.take(account, snapshot(15.60, grades = listOf(base))))

        // Note neuve, moyenne à 15,00 : une alerte est décidée… mais c'est
        // l'alerte de note qui part. Aucun envoi, donc aucune mémoire.
        val decided = runBlocking {
            alerts.takeAlert(
                account,
                snapshot(15.00, grades = listOf(base, second)),
                listOf(second),
            )
        }
        assertNotNull(decided)

        // La moyenne remonte et une vraie note arrive : cette fois l'alerte part.
        assertNotNull(
            alerts.send(account, snapshot(15.60, grades = listOf(base, second, third)), listOf(third)),
        )

        // Retour à 15,00 avec une note neuve : la valeur n'a jamais été dite,
        // elle doit sonner au lieu d'être étouffée comme « déjà annoncée ».
        assertNotNull(
            alerts.take(
                account,
                snapshot(15.00, grades = listOf(base, second, third, fourth)),
                listOf(fourth),
            ),
        )
    }

    @Test
    fun `la référence est écrite de façon durable`() {
        val account = "compte-durable"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00)))
        val fresh = AverageAlerts(RuntimeEnvironment.getApplication())
        val reloaded = fresh.baseline(account)
        assertNotNull(reloaded)
        assertEquals(12.00, reloaded!!.value, 0.0001)
    }
}

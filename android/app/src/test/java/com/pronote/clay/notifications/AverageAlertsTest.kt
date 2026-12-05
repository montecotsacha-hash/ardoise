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
    ): String? = runBlocking { takeAlert(account, snapshot, newGrades) }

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
    fun `l'empreinte des notes ne dépend pas de leur ordre`() {
        val a = grade("g1", 12.0)
        val b = grade("g2", 15.0)

        assertEquals(
            AverageAlerts.fingerprint(snapshot(13.50, grades = listOf(a, b))),
            AverageAlerts.fingerprint(snapshot(13.50, grades = listOf(b, a))),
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

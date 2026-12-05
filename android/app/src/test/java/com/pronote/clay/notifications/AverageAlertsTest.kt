package com.pronote.clay.notifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.Student
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

/**
 * L'alerte de moyenne ne parle qu'une fois par vraie évolution.
 *
 * Le symptôme rapporté était une notification par heure alors que la moyenne
 * affichée n'avait pas bougé. Deux causes s'y prêtaient : la référence pouvait
 * se perdre (écriture asynchrone, worker tué juste après sa synchro) et rien
 * n'exigeait qu'une note soit arrivée — deux valeurs officielles qui alternent
 * suffisaient à sonner à chaque passage. La règle exige donc désormais que les
 * notes aient changé depuis la dernière synchro.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AverageAlertsTest {

    private fun alerts() = AverageAlerts(RuntimeEnvironment.getApplication())

    private fun AverageAlerts.take(account: String, snapshot: SchoolSnapshot?): String? =
        runBlocking { takeAlert(account, snapshot) }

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
        // PRONOTE n'a pas recalculé : l'écran affiche l'estimation locale.
        assertNull(alerts.take(account, snapshot(12.10, source = AverageSource.CALCULATED)))
        assertNull(alerts.take(account, snapshot(12.00)))
        assertNull(alerts.take(account, snapshot(12.10, source = AverageSource.CALCULATED)))
        assertNull(alerts.take(account, snapshot(12.00)))
    }

    /**
     * Le cas rapporté : une synchro par heure, aucune note nouvelle, et
     * l'officielle qui alterne entre deux valeurs (12,00 puis 12,10 puis
     * 12,00). Aucune de ces synchros ne doit sonner.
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

    @Test
    fun `une note nouvelle qui change la moyenne sonne une seule fois`() {
        val account = "compte-evolution"
        val alerts = alerts()
        val before = listOf(grade("g1", 12.0))

        assertNull(alerts.take(account, snapshot(12.00, grades = before)))
        // Une deuxième note arrive, l'officielle monte et les notes changent.
        val after = before + grade("g2", 16.0)
        assertNotNull(alerts.take(account, snapshot(12.20, grades = after)))
        // La même valeur ne sonne pas deux fois, même plusieurs heures après.
        assertNull(alerts.take(account, snapshot(12.20, grades = after)))
        assertNull(alerts.take(account, snapshot(12.20, grades = after)))
    }

    @Test
    fun `une correction de note fait sonner, même sans ajout`() {
        val account = "compte-correction"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00, grades = listOf(grade("g1", 12.0)))))
        assertNotNull(alerts.take(account, snapshot(14.00, grades = listOf(grade("g1", 14.0)))))
    }

    @Test
    fun `une valeur officielle qui bouge sans note nouvelle reste muette`() {
        val account = "compte-recalcul"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00)))
        // Recalcul serveur seul : rien n'est arrivé dans le bulletin, on se
        // tait au lieu de réveiller l'élève.
        assertNull(alerts.take(account, snapshot(12.40)))
        assertNull(alerts.take(account, snapshot(12.40)))
    }

    @Test
    fun `un écart sous le seuil reste muet`() {
        val account = "compte-seuil"
        val alerts = alerts()
        val grades = listOf(grade())

        assertNull(alerts.take(account, snapshot(12.00, grades = grades)))
        assertNull(alerts.take(account, snapshot(12.02, grades = grades + grade("g2", 12.04))))
    }

    @Test
    fun `changer de trimestre n'est pas un changement de moyenne`() {
        val account = "compte-trimestre"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00, period = "T2")))
        assertNull(alerts.take(account, snapshot(14.00, period = "T1")))
        // Le choix de trimestre est désormais la référence : une note
        // nouvelle dans ce trimestre sonne, elle.
        assertNotNull(
            alerts.take(
                account,
                snapshot(14.50, period = "T1", grades = listOf(grade("g9", 14.5))),
            ),
        )
    }

    /**
     * Le serveur ne renvoie pas les notes dans un ordre stable. Deux listes
     * identiques mais ordonnées différemment doivent donner la même empreinte,
     * sinon chaque synchro ressemble à une arrivée de notes.
     */
    @Test
    fun `l'ordre des notes ne change pas l'empreinte`() {
        val a = grade("g1", 12.0)
        val b = grade("g2", 15.0)
        val direct = snapshot(13.50, grades = listOf(a, b))
        val reversed = snapshot(13.50, grades = listOf(b, a))

        assertEquals(AverageAlerts.fingerprint(direct), AverageAlerts.fingerprint(reversed))

        val account = "compte-ordre"
        val alerts = alerts()
        assertNull(alerts.take(account, direct))
        // Même bulletin, autre ordre : la moyenne n'a pas bougé, on se tait.
        assertNull(alerts.take(account, reversed))
    }

    @Test
    fun `la référence est écrite de façon durable`() {
        val account = "compte-durable"
        val alerts = alerts()

        assertNull(alerts.take(account, snapshot(12.00)))
        // Un nouveau processus (donc une nouvelle instance) relit la référence :
        // sans écriture durable, un worker tué juste après sa synchro
        // repartirait de l'ancienne valeur, chaque heure.
        val fresh = AverageAlerts(RuntimeEnvironment.getApplication())
        val reloaded = fresh.baseline(account)
        assertNotNull(reloaded)
        assertEquals(12.00, reloaded!!.value, 0.0001)
        assertNotNull(reloaded.grades)
    }
}

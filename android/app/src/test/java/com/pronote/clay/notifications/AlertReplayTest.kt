package com.pronote.clay.notifications

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.Student
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Le scénario qui a fait revenir la notification : 24 synchros horaires, une
 * note que le serveur renumérote à chaque passage, et une moyenne officielle
 * qui oscille entre deux valeurs.
 *
 * Une seule notification doit partir : celle de la vraie note, à la première
 * heure. Le test passe par les trois étages réels — la mémoire de contenu des
 * notes, la décision de moyenne, puis l'envoi avec son refus de doublon — et
 * compte les notifications réellement postées dans le journal.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AlertReplayTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val account = "compte-rejeu"

    @Before
    fun grantNotifications() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun grade(
        id: String,
        value: Double,
        date: String,
        title: String,
    ) = Grade(
        id = id,
        subjectId = "s1",
        title = title,
        value = value,
        maxValue = 20.0,
        coefficient = 1.0,
        date = date,
    )

    private fun snapshot(value: Double, grades: List<Grade>) = SchoolSnapshot(
        student = Student("eleve-rejeu", "Camille", "Leroy", "3e B", "Collège de test"),
        subjects = emptyList(),
        grades = grades,
        subjectAverages = emptyList(),
        generalAverage = GeneralAverage(
            value = value,
            period = "T2",
            source = AverageSource.OFFICIAL,
            updatedAt = 0L,
        ),
        history = emptyList(),
        fetchedAt = 0L,
    )

    @Test
    fun `24 synchros horaires ne sonnent qu'une fois`() = runBlocking {
        val grades = GradeAlerts(app)
        val averages = AverageAlerts(app)
        val alreadyKnown = grade("base", 14.0, "2026-01-08", "Contrôle")

        // Historique : la note d'avant est déjà vue et la moyenne déjà connue.
        grades.firstUnseen(account, listOf(alreadyKnown))
        averages.takeAlert(account, snapshot(15.00, listOf(alreadyKnown)), emptyList())
        LocalNotifications.clearJournal(app)

        val freshNote = grade("note-neuve", 12.0, "2026-01-10", "DM")

        repeat(24) { hour ->
            val renumbered = freshNote.copy(id = "note-${hour + 1}")
            val received = listOf(alreadyKnown, renumbered)
            val value = if (hour % 2 == 0) 15.60 else 15.00

            // Le contenu inédit d'abord : la moyenne n'a le droit de parler que
            // si une vraie note est arrivée, pas si seule la numérotation change.
            val unseen = grades.unseen(account, received)
            val averageAlert = averages.takeAlert(account, snapshot(value, received), unseen)
            val unseenGrade = grades.firstUnseen(account, received)

            if (unseenGrade != null) {
                LocalNotifications.notify(
                    app,
                    "Nouvelle note",
                    LocalNotifications.newGradeNotification(unseenGrade, null),
                    event = LocalNotifications.gradeEvent(account, unseenGrade),
                )
            } else if (averageAlert != null) {
                val posted = LocalNotifications.notify(
                    app,
                    "Ta moyenne a changé",
                    averageAlert.body,
                    event = averageAlert.event,
                )
                if (posted) averages.markAnnounced(averageAlert)
            }
        }

        val entries = LocalNotifications.journal(app)
        val posted = entries.filter { it.posted }
        assertEquals(1, posted.size)
        assertTrue(posted.first().body.contains("12/20"))
        assertEquals(0, entries.count { !it.posted })
    }

    /**
     * Le pendant : une vraie moyenne qui change après une vraie note passe
     * toujours. Le refus de doublon ne doit pas rendre l'alerte muette.
     */
    @Test
    fun `une vraie évolution de moyenne sonne`() = runBlocking {
        val grades = GradeAlerts(app)
        val averages = AverageAlerts(app)
        val base = grade("base", 14.0, "2026-01-08", "Contrôle")

        grades.firstUnseen(account, listOf(base))
        averages.takeAlert(account, snapshot(15.00, listOf(base)), emptyList())

        val added = grade("g2", 16.0, "2026-01-10", "DM")
        val received = listOf(base, added)
        val unseen = grades.unseen(account, received)
        val alert = averages.takeAlert(account, snapshot(15.40, received), unseen)

        assertTrue(unseen.isNotEmpty())
        assertTrue(alert != null)
        val posted = LocalNotifications.notify(app, "Ta moyenne a changé", alert!!.body, alert.event)
        assertTrue(posted)
        averages.markAnnounced(alert)

        assertEquals(1, LocalNotifications.journal(app).count { it.posted })
    }
}

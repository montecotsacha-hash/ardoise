package com.pronote.clay.notifications

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.Grade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Le refus de doublon compare l'ÉVÉNEMENT, jamais le texte.
 *
 * Le premier correctif refusait un texte identique pendant sept jours : trop
 * large. Deux notes différentes de 12/20 en maths s'écrivent pareil, et la
 * seconde était étouffée. L'empreinte est maintenant le contenu de la note, ou
 * la valeur et le trimestre de la moyenne. Aucune fenêtre de temps n'entre en
 * jeu : un événement déjà annoncé reste muet, un autre passe.
 *
 * L'application n'utilise qu'un seul identifiant de notification : Android ne
 * garde donc qu'un emplacement. La preuve d'un envoi est le journal, qui note
 * « affichée » seulement après un `notify()` réellement exécuté.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LocalNotificationsTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun grantNotifications() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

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

    private fun journal() = LocalNotifications.journal(app)

    private fun posted() = journal().count { it.posted }

    @Test
    fun `le même événement ne sonne qu'une fois`() {
        val event = LocalNotifications.gradeEvent("compte", grade())
        val body = "Une nouvelle note de 12/20 en maths."
        LocalNotifications.notify(app, "Nouvelle note", body, event)
        LocalNotifications.notify(app, "Nouvelle note", body, event)

        assertEquals(1, posted())
        assertEquals(2, journal().size)
        assertFalse(journal()[0].posted)
        assertTrue(journal()[1].posted)
    }

    /** Le défaut du correctif précédent : même texte, événements distincts. */
    @Test
    fun `deux notes différentes au texte identique sonnent toutes les deux`() {
        val body = "Une nouvelle note de 12/20 en maths."
        val first = LocalNotifications.gradeEvent("compte", grade("g1", date = "2026-01-10"))
        val second = LocalNotifications.gradeEvent("compte", grade("g2", date = "2026-01-12"))

        LocalNotifications.notify(app, "Nouvelle note", body, first)
        LocalNotifications.notify(app, "Nouvelle note", body, second)

        assertEquals(2, posted())
    }

    /** Pronote renumérote ses notes : le contenu, lui, ne bouge pas. */
    @Test
    fun `un événement de note ignore la renumérotation`() {
        assertEquals(
            LocalNotifications.gradeEvent("compte", grade("g1")),
            LocalNotifications.gradeEvent("compte", grade("g-renumerote")),
        )
    }

    /** La moyenne, elle, compare la valeur et le trimestre. */
    @Test
    fun `la moyenne ne resonne pas, mais une autre valeur ou un autre trimestre passe`() {
        val body = "Ta moyenne générale est maintenant de 15,60/20."
        val t2 = LocalNotifications.averageEvent("compte", 15.60, "T2")
        val t1 = LocalNotifications.averageEvent("compte", 15.60, "T1")
        val higher = LocalNotifications.averageEvent("compte", 15.70, "T2")

        assertNotEquals(t2, t1)
        assertNotEquals(t2, higher)

        LocalNotifications.notify(app, "Ta moyenne a changé", body, t2)
        LocalNotifications.notify(app, "Ta moyenne a changé", body, t2)
        LocalNotifications.notify(app, "Ta moyenne a changé", body, t1)
        LocalNotifications.notify(app, "Ta moyenne a changé", body, higher)

        assertEquals(3, posted())
    }

    /** Le journal est la preuve : l'alerte revenue a bien été vue et refusée. */
    @Test
    fun `le journal montre l'événement déjà annoncé`() {
        val event = LocalNotifications.gradeEvent("compte", grade())
        val body = "Une nouvelle note de 12/20 en maths."
        LocalNotifications.notify(app, "Nouvelle note", body, event)
        LocalNotifications.notify(app, "Nouvelle note", body, event)

        val entries = journal()
        assertEquals(2, entries.size)
        assertFalse(entries[0].posted)
        assertTrue(entries[1].posted)
        assertEquals(body, entries[0].body)
    }

    @Test
    fun `le test manuel sonne même répété`() {
        LocalNotifications.notifyTest(app)
        LocalNotifications.notifyTest(app)

        assertEquals(2, posted())
    }
}

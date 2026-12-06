package com.pronote.clay.notifications

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Une alerte identique ne sonne jamais deux fois.
 *
 * Le symptôme rapporté était la même notification toutes les heures. Quelle que
 * soit la logique d'alerte qui la reposte, le chemin d'envoi la refuse : c'est
 * la garantie de dernier recours, et le journal dit qu'elle a été ignorée.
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

    private fun journal() = LocalNotifications.journal(app)

    private fun posted() = journal().count { it.posted }

    @Test
    fun `le même texte ne sonne qu'une fois`() {
        val title = "Nouvelle note"
        val body = "Une nouvelle note de 12/20 en maths."
        LocalNotifications.notify(app, title, body)
        LocalNotifications.notify(app, title, body)

        assertEquals(1, posted())
        assertEquals(2, journal().size)
        assertFalse(journal()[0].posted)
        assertTrue(journal()[1].posted)
    }

    @Test
    fun `un texte différent passe`() {
        LocalNotifications.notify(app, "Nouvelle note", "Une nouvelle note de 12/20 en maths.")
        LocalNotifications.notify(app, "Nouvelle note", "Une nouvelle note de 15/20 en français.")

        assertEquals(2, posted())
    }

    /** Le journal est la preuve : l'alerte revenue a bien été vue et refusée. */
    @Test
    fun `le journal montre le doublon ignoré`() {
        val title = "Ta moyenne a changé"
        val body = "Ta moyenne générale est maintenant de 15,60/20."
        LocalNotifications.notify(app, title, body)
        LocalNotifications.notify(app, title, body)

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

package com.pronote.clay.notifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * L'alerte de moyenne ne parle qu'une fois par vraie évolution.
 *
 * Le symptôme était une notification par heure : l'instantané mémorisé
 * contenait tantôt la moyenne officielle du serveur, tantôt l'estimation
 * calculée par l'app (quand PRONOTE n'a pas encore recalculé), et chaque
 * bascule dépassait le seuil de 0,05.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AverageAlertsTest {

    private fun alerts() = AverageAlerts(RuntimeEnvironment.getApplication())

    private fun average(
        value: Double,
        period: String = "T2",
        source: AverageSource = AverageSource.OFFICIAL,
    ) = GeneralAverage(value = value, period = period, source = source, updatedAt = 0L)

    @Test
    fun `la première moyenne officielle pose la référence sans sonner`() {
        assertNull(alerts().takeAlert("compte-reference", average(12.0)))
    }

    @Test
    fun `l'oscillation estimation-officielle ne sonne jamais`() {
        val account = "compte-oscillation"
        val alerts = alerts()

        assertNull(alerts.takeAlert(account, average(12.00)))
        // PRONOTE n'a pas recalculé : l'écran affiche l'estimation locale.
        assertNull(alerts.takeAlert(account, average(12.10, source = AverageSource.CALCULATED)))
        // L'officielle revient, identique à la référence : rien à dire.
        assertNull(alerts.takeAlert(account, average(12.00)))
        assertNull(alerts.takeAlert(account, average(12.00)))
        // Et l'heure suivante ne doit toujours rien dire.
        assertNull(alerts.takeAlert(account, average(12.10, source = AverageSource.CALCULATED)))
        assertNull(alerts.takeAlert(account, average(12.00)))
    }

    @Test
    fun `une vraie évolution officielle sonne une seule fois`() {
        val account = "compte-evolution"
        val alerts = alerts()

        assertNull(alerts.takeAlert(account, average(12.00)))
        assertNotNull(alerts.takeAlert(account, average(12.20)))
        // La même valeur ne sonne pas deux fois.
        assertNull(alerts.takeAlert(account, average(12.20)))
    }

    @Test
    fun `un écart sous le seuil reste muet`() {
        val account = "compte-seuil"
        val alerts = alerts()

        assertNull(alerts.takeAlert(account, average(12.00)))
        assertNull(alerts.takeAlert(account, average(12.02)))
    }

    @Test
    fun `changer de trimestre n'est pas un changement de moyenne`() {
        val account = "compte-trimestre"
        val alerts = alerts()

        assertNull(alerts.takeAlert(account, average(12.00, period = "T2")))
        assertNull(alerts.takeAlert(account, average(14.00, period = "T1")))
        // Le choix de trimestre est désormais la référence : une vraie hausse
        // dans ce trimestre sonne, elle.
        assertNotNull(alerts.takeAlert(account, average(14.50, period = "T1")))
    }
}

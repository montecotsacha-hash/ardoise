package com.pronote.clay.notifications

import android.content.Context
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage

/**
 * Référence de la dernière moyenne annoncée, et décision d'alerte.
 *
 * Le bug : l'alerte comparait la moyenne fraîche au dernier instantané, qui
 * pouvait être notre PROPRE estimation (« calculée ») alors que le serveur,
 * lui, renvoyait sa valeur officielle. Les deux se relayaient donc à chaque
 * synchro — officielle 12,00 puis estimation 12,10 puis officielle 12,00 — et
 * chaque bascule dépassait le seuil de 0,05 : une notification par heure,
 * sans qu'une seule note soit arrivée.
 *
 * D'où la règle, plus étroite mais honnête : on n'annonce qu'une valeur
 * OFFICIELLE, et seulement si elle s'écarte de la dernière valeur officielle
 * annoncée pour le même trimestre. Une estimation ne parle jamais — c'est
 * notre calcul, pas le bulletin — et une même valeur ne sonne jamais deux
 * fois.
 */
class AverageAlerts(private val context: Context) {

    data class Baseline(val value: Double, val period: String)

    /**
     * Corps de l'alerte à poster, ou null quand il n'y a rien de neuf à dire.
     *
     * La référence avance à chaque synchro réussie, même quand aucune alerte
     * ne part : sinon la comparaison suivante se ferait contre une valeur
     * vieille de plusieurs heures.
     */
    fun takeAlert(accountId: String, average: GeneralAverage?): String? {
        if (average == null) return null
        val official = average.source == AverageSource.OFFICIAL && !average.value.isNaN()
        val baseline = baseline(accountId)
        val worth = official && worthAnnouncing(average.value, average.period, baseline)
        if (official) remember(accountId, average.value, average.period)
        if (!worth) return null

        return LocalNotifications.averageChangeNotification(
            average.value,
            baseline?.value ?: return null,
        )
    }

    fun baseline(accountId: String): Baseline? {
        val raw = prefs().getString(key(accountId), null) ?: return null
        val parts = raw.split('|')
        if (parts.size != 2) return null
        val value = parts[0].toDoubleOrNull() ?: return null
        return Baseline(value, parts[1])
    }

    private fun remember(accountId: String, value: Double, period: String) {
        prefs().edit().putString(key(accountId), "$value|$period").apply()
    }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(accountId: String) = "lastAverage.$accountId"

    companion object {
        private const val PREFS = "pronote_average_alerts"

        /** Écart minimal entre deux moyennes pour valoir une alerte. */
        const val MIN_DELTA = 0.05

        /**
         * Vrai quand l'écart mérite une alerte : une référence existe, elle
         * porte sur le même trimestre (changer de trimestre n'est pas une
         * nouvelle) et l'écart atteint [MIN_DELTA].
         */
        fun worthAnnouncing(next: Double, period: String, baseline: Baseline?): Boolean {
            if (baseline == null) return false
            if (baseline.period != period) return false
            return kotlin.math.abs(next - baseline.value) >= MIN_DELTA
        }
    }
}

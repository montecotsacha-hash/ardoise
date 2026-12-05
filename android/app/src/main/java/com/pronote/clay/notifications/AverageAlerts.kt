package com.pronote.clay.notifications

import android.content.Context
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Référence de la dernière moyenne annoncée, et décision d'alerte.
 *
 * Deux travers se sont succédé ici :
 *  - l'alerte comparait la moyenne fraîche au dernier instantané, qui pouvait
 *    contenir notre PROPRE estimation au lieu de la valeur officielle ; les
 *    deux se relayaient à chaque synchro et chaque bascule passait le seuil ;
 *  - la référence était ensuite écrite en asynchrone, et rien n'exigeait que
 *    des notes soient réellement arrivées. Une référence perdue (ou deux
 *    valeurs officielles qui alternent) suffisait à sonner à chaque passage
 *    du worker horaire.
 *
 * La règle est maintenant vérifiable sans connaître la cause exacte : on
 * n'annonce qu'une valeur OFFICIELLE, du même trimestre, à au moins 0,05 de la
 * dernière valeur officielle annoncée, **et seulement si une note nouvelle a
 * été détectée dans cette synchro** (`newGrades`). Cette détection compare des
 * ensembles d'identifiants : l'ordre dans lequel le serveur renvoie les notes
 * ne peut ni la déclencher ni la fausser. Une moyenne stable dans les données
 * ne peut donc plus sonner, quel que soit le nombre de synchros. La référence
 * est écrite avec `commit()`, hors du fil principal : le worker peut mourir
 * juste après, elle survit.
 */
class AverageAlerts(private val context: Context) {

    /**
     * [grades] est l'empreinte des notes au moment de la référence ; null pour
     * une référence écrite par une version antérieure (sans empreinte).
     */
    data class Baseline(val value: Double, val period: String, val grades: String?)

    /**
     * Corps de l'alerte à poster, ou null quand il n'y a rien de neuf à dire.
     *
     * La référence avance à chaque synchro réussie, même quand aucune alerte
     * ne part : sinon la comparaison suivante se ferait contre une valeur
     * vieille de plusieurs heures.
     */
    suspend fun takeAlert(
        accountId: String,
        snapshot: SchoolSnapshot?,
        newGrades: List<Grade>,
    ): String? {
        val average = snapshot?.generalAverage ?: return null
        val official = average.source == AverageSource.OFFICIAL && !average.value.isNaN()
        val baseline = baseline(accountId)
        val grades = fingerprint(snapshot)

        // Sans note nouvelle, « la moyenne a changé » est faux : c'est le
        // calcul qui a bougé, pas le bulletin. C'était le dernier chemin qui
        // laissait sonner deux valeurs officielles alternantes à chaque synchro.
        val gradesMoved = baseline?.grades?.let { it != grades } ?: true
        val worth = official &&
            newGrades.isNotEmpty() &&
            gradesMoved &&
            worthAnnouncing(average.value, average.period, baseline)

        if (official) remember(accountId, average.value, average.period, grades)
        if (!worth) return null

        return LocalNotifications.averageChangeNotification(
            average.value,
            baseline?.value ?: return null,
        )
    }

    fun baseline(accountId: String): Baseline? {
        val raw = prefs().getString(key(accountId), null) ?: return null
        val parts = raw.split('|')
        val value = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        return Baseline(
            value = value,
            period = parts.getOrNull(1).orEmpty(),
            grades = parts.getOrNull(2),
        )
    }

    /**
     * Écriture durable, hors du fil principal.
     *
     * `apply()` rendait la main avant l'écriture disque : un worker tué juste
     * après sa synchro repartait de l'ancienne valeur, donc de la même alerte,
     * chaque heure. `commit()` garantit l'écriture, mais bloque l'appelant :
     * il part donc sur le dispatcher IO, l'accueil ne saccade pas quand la
     * synchro lancée depuis l'écran aboutit.
     */
    @Suppress("ApplySharedPref")
    private suspend fun remember(accountId: String, value: Double, period: String, grades: String) {
        withContext(Dispatchers.IO) {
            prefs().edit().putString(key(accountId), "$value|$period|$grades").commit()
        }
    }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(accountId: String) = "lastAverage.$accountId"

    companion object {
        private const val PREFS = "pronote_average_alerts"

        /** Écart minimal entre deux moyennes pour valoir une alerte. */
        const val MIN_DELTA = 0.05

        /**
         * Empreinte des notes : identifiant, valeur, barème et coefficient. Un
         * ajout, une correction ou une suppression la change ; rien d'autre.
         *
         * Triée par identifiant : le serveur ne renvoie pas toujours les notes
         * dans le même ordre, et deux listes identiques dans un ordre différent
         * produisaient deux empreintes — donc une alerte à chaque synchro.
         */
        fun fingerprint(snapshot: SchoolSnapshot): String {
            val joined = snapshot.grades.sortedBy { it.id }.joinToString(";") {
                "${it.id}|${it.value}|${it.maxValue}|${it.coefficient}|${it.countsTowardAverage}"
            }
            return "${snapshot.grades.size}:${joined.hashCode()}"
        }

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

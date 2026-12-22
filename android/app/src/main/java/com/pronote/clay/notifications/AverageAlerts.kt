package com.pronote.clay.notifications

import android.content.Context
import com.pronote.clay.core.AverageCalculator
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Référence de la dernière moyenne annoncée, décision d'alerte, et journal de
 * ces décisions.
 *
 * Trois travers se sont succédé ici :
 *  - l'alerte comparait la moyenne fraîche au dernier instantané, qui pouvait
 *    contenir notre PROPRE estimation au lieu de la valeur officielle ;
 *  - la référence était écrite en asynchrone, et rien n'exigeait que des notes
 *    soient réellement arrivées : deux valeurs officielles qui alternent
 *    sonnaient à chaque passage du worker horaire ;
 *  - l'empreinte des notes servait de garde, alors que la détection des notes
 *    nouvelles dit la même chose en mieux — elle compare des ensembles
 *    d'identifiants, donc l'ordre de renvoi du serveur ne la fausse pas. Cette
 *    garde redondante a été supprimée.
 *
 * La règle est maintenant vérifiable sans connaître la cause exacte : on
 * n'annonce qu'une valeur OFFICIELLE, du même trimestre, à au moins 0,05 de la
 * dernière valeur officielle annoncée, **et seulement si une note nouvelle a
 * été détectée dans cette synchro** (`newGrades`). La référence est écrite avec
 * `commit()`, hors du fil principal : le worker peut mourir juste après, elle
 * survit.
 *
 * Chaque appel laisse une [Decision] : quand une notification part alors qu'on
 * ne l'attendait pas, c'est là qu'on lit la valeur, la référence et la raison.
 */
class AverageAlerts(private val context: Context) {

    /**
     * Dernière moyenne officielle connue, et son trimestre. Sert de point de
     * comparaison ; ce n'est pas forcément la dernière valeur *annoncée*.
     */
    data class Baseline(val value: Double, val period: String)

    /**
     * Ce qu'a décidé l'application lors d'une synchro, en clair : ce qu'elle
     * avait sous les yeux (valeur, source, trimestre, référence, notes
     * nouvelles) et la conclusion.
     */
    data class Decision(
        val at: Long,
        val average: String,
        val source: String,
        val period: String,
        val baseline: String,
        val newGrades: Int,
        val outcome: String,
    ) {
        /** Vrai si cette décision a effectivement posté une notification. */
        val posted: Boolean get() = outcome == ANNOUNCED
    }

    /**
     * Alerte décidée : la valeur, son trimestre, le corps et l'événement.
     *
     * La valeur ne sert qu'à la mémoire des annonces, écrite quand l'envoi a
     * réellement eu lieu ([markAnnounced]) — jamais au moment de la décision.
     */
    data class AverageAlert(
        val accountId: String,
        val value: Double,
        val period: String,
        val body: String,
        val event: String,
    )

    /**
     * Corps de l'alerte à poster, ou null quand il n'y a rien de neuf à dire.
     *
     * La référence avance à chaque synchro réussie, même quand aucune alerte
     * ne part : sinon la comparaison suivante se ferait contre une valeur
     * vieille de plusieurs heures.
     *
     * [newGrades] doit être la liste des notes dont le CONTENU n'a jamais été
     * annoncé : une note renumérotée par le serveur n'est pas une arrivée.
     */
    suspend fun takeAlert(
        accountId: String,
        snapshot: SchoolSnapshot?,
        newGrades: List<Grade>,
    ): AverageAlert? {
        val average = snapshot?.generalAverage
        val baseline = baseline(accountId)
        val official = average != null &&
            average.source == AverageSource.OFFICIAL &&
            !average.value.isNaN()
        val officialValue = average?.takeIf { official }

        // Une seule liste de raisons, dans l'ordre où elles décident : le
        // journal dit exactement ce qui a manqué.
        val reason = when {
            average == null -> "aucune moyenne dans la synchro"
            !official -> "moyenne calculée, pas officielle"
            newGrades.isEmpty() -> "aucune note nouvelle"
            baseline == null -> "aucune référence"
            baseline.period != average.period -> "autre trimestre que la référence"
            abs(average.value - baseline.value) < MIN_DELTA -> "écart sous 0,05"
            else -> null
        }

        if (officialValue != null) remember(accountId, officialValue.value, officialValue.period)
        // Une valeur DÉJÀ annoncée qui revient ne resonne pas : une moyenne qui
        // oscille entre deux valeurs officielles sonnait à chaque passage du
        // worker horaire, sans jamais dire quoi que ce soit de neuf.
        val alreadyAnnounced = reason == null &&
            officialValue != null &&
            isAlreadyAnnounced(accountId, officialValue.value, officialValue.period)
        val conclusion = when {
            reason != null -> reason
            alreadyAnnounced -> ALREADY_ANNOUNCED
            else -> null
        }
        record(accountId, decision(average, baseline, newGrades.size, conclusion))
        if (conclusion != null || officialValue == null || baseline == null) return null

        return AverageAlert(
            accountId = accountId,
            value = officialValue.value,
            period = officialValue.period,
            body = LocalNotifications.averageChangeNotification(
                officialValue.value,
                baseline.value,
            ),
            event = LocalNotifications.averageEvent(
                accountId,
                officialValue.value,
                officialValue.period,
            ),
        )
    }

    /**
     * Retient la valeur comme annoncée. À appeler UNIQUEMENT quand l'envoi a
     * réellement eu lieu.
     *
     * Une valeur retenue sans envoi — parce qu'une alerte de note a pris sa
     * place, ou que les notifications sont coupées — passait ensuite pour
     * « déjà annoncée » : la vraie annonce de cette moyenne était étouffée.
     */
    suspend fun markAnnounced(alert: AverageAlert) {
        rememberAnnounced(alert.accountId, alert.value, alert.period)
    }

    fun baseline(accountId: String): Baseline? {
        val raw = prefs().getString(key(accountId), null) ?: return null
        val parts = raw.split('|')
        val value = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        return Baseline(value = value, period = parts.getOrNull(1).orEmpty())
    }

    /** Les dernières décisions, la plus récente d'abord. */
    fun decisions(accountId: String): List<Decision> {
        val raw = prefs().getString(decisionsKey(accountId), null) ?: return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val f = line.split(SEP)
            if (f.size != 7) return@mapNotNull null
            Decision(
                at = f[0].toLongOrNull() ?: return@mapNotNull null,
                average = f[1],
                source = f[2],
                period = f[3],
                baseline = f[4],
                newGrades = f[5].toIntOrNull() ?: 0,
                outcome = f[6],
            )
        }
    }

    /**
     * Efface la référence ET le journal : « supprimer mes données » les emporte.
     * Le journal cite des moyennes et des heures de synchro, il ne doit pas
     * survivre au compte.
     */
    suspend fun forget(accountId: String) {
        withContext(Dispatchers.IO) {
            prefs().edit()
                .remove(key(accountId))
                .remove(decisionsKey(accountId))
                .remove(announcedKey(accountId))
                .commit()
        }
    }

    suspend fun clearDecisions(accountId: String) {
        withContext(Dispatchers.IO) {
            prefs().edit().remove(decisionsKey(accountId)).commit()
        }
    }

    /**
     * Écriture durable, hors du fil principal.
     *
     * `apply()` rendait la main avant l'écriture disque : un worker tué juste
     * après sa synchro repartait de l'ancienne valeur. `commit()` garantit
     * l'écriture, mais bloque l'appelant : il part donc sur le dispatcher IO,
     * l'accueil ne saccade pas quand la synchro lancée depuis l'écran aboutit.
     */
    @Suppress("ApplySharedPref")
    private suspend fun remember(accountId: String, value: Double, period: String) {
        withContext(Dispatchers.IO) {
            prefs().edit().putString(key(accountId), "$value|$period").commit()
        }
    }

    @Suppress("ApplySharedPref")
    private suspend fun record(accountId: String, decision: Decision) {
        withContext(Dispatchers.IO) {
            val editor = prefs()
            val previous = editor.getString(decisionsKey(accountId), null)
            val line = listOf(
                decision.at.toString(),
                decision.average,
                decision.source,
                decision.period,
                decision.baseline,
                decision.newGrades.toString(),
                decision.outcome,
            ).joinToString(SEP.toString()) { it.replace(SEP, ' ').replace('\n', ' ') }
            val entries = (listOf(line) + previous.orEmpty().lines())
                .filter { it.isNotBlank() }
                .take(MAX_DECISIONS)
            editor.edit().putString(decisionsKey(accountId), entries.joinToString("\n")).commit()
        }
    }

    private fun decision(
        average: com.pronote.clay.domain.GeneralAverage?,
        baseline: Baseline?,
        newGrades: Int,
        reason: String?,
    ) = Decision(
        at = System.currentTimeMillis(),
        average = average?.let { "${AverageCalculator.formatAverage(it.value)}/20" } ?: "—",
        source = when {
            average == null -> "—"
            average.source == AverageSource.OFFICIAL -> "officielle"
            else -> "calculée"
        },
        period = average?.period?.takeIf { it.isNotBlank() } ?: "—",
        baseline = baseline?.let {
            "${AverageCalculator.formatAverage(it.value)}/20 (${it.period.ifBlank { "trimestre inconnu" }})"
        } ?: "aucune",
        newGrades = newGrades,
        outcome = reason ?: ANNOUNCED,
    )

    /** Vrai si cette valeur, dans ce trimestre, a déjà été annoncée. */
    private fun isAlreadyAnnounced(accountId: String, value: Double, period: String): Boolean =
        announcedValues(accountId).any {
            it.period == period && abs(it.value - value) < 0.005
        }

    private fun announcedValues(accountId: String): List<Baseline> {
        val raw = prefs().getString(announcedKey(accountId), null) ?: return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val parts = line.split('|')
            val value = parts.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
            Baseline(value, parts.getOrNull(1).orEmpty())
        }
    }

    /**
     * Mémoire durable des valeurs annoncées : sans elle, une moyenne qui revient
     * à une valeur déjà vue passait pour une évolution.
     */
    @Suppress("ApplySharedPref")
    private suspend fun rememberAnnounced(accountId: String, value: Double, period: String) {
        withContext(Dispatchers.IO) {
            val kept = (
                listOf("$value|$period") +
                    announcedValues(accountId).map { "${it.value}|${it.period}" }
                )
                .distinct()
                .take(MAX_ANNOUNCED)
            prefs().edit().putString(announcedKey(accountId), kept.joinToString("\n")).commit()
        }
    }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(accountId: String) = "lastAverage.$accountId"

    private fun decisionsKey(accountId: String) = "decisions.$accountId"

    private fun announcedKey(accountId: String) = "announcedAverage.$accountId"

    companion object {
        private const val PREFS = "pronote_average_alerts"

        /** Séparateur de champs : un caractère que ni un libellé ni un nom ne contient. */
        private const val SEP = '\u001f'

        /** Assez pour couvrir deux jours de worker horaire. */
        const val MAX_DECISIONS = 40

        /** Ce que porte une décision qui a réellement posté une notification. */
        const val ANNOUNCED = "notifiée"

        /** Valeur identique à une valeur déjà annoncée : rien de neuf à dire. */
        const val ALREADY_ANNOUNCED = "valeur déjà annoncée"

        /** Valeurs annoncées retenues : de quoi couvrir une oscillation. */
        const val MAX_ANNOUNCED = 20

        /** Écart minimal entre deux moyennes pour valoir une alerte. */
        const val MIN_DELTA = 0.05
    }
}

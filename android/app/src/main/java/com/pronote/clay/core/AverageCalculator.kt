package com.pronote.clay.core

import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.Subject
import com.pronote.clay.domain.SubjectAverage

/**
 * AverageCalculator — pure, dependency-free, unit tested.
 *
 * PRONOTE does not always use a simple mean: coefficients, "non significatif"
 * grades and per-subject coefficients all matter. When PRONOTE already provides
 * an official average we keep it as OFFICIAL and only compute locally as a
 * fallback.
 */
object AverageCalculator {

    fun normalizeGrade(grade: Grade): Double =
        if (grade.maxValue <= 0.0) 0.0 else (grade.value / grade.maxValue) * 20.0

    fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    fun significantGrades(grades: List<Grade>): List<Grade> =
        grades.filter { it.countsTowardAverage && it.maxValue > 0.0 }

    /** Weighted mean. Weight = coefficient, defaulting to 1. */
    fun weightedMean(rows: List<Pair<Double, Double>>): Double? {
        val usable = rows.filter { !it.first.isNaN() }
        if (usable.isEmpty()) return null
        val totalWeight = usable.sumOf { maxOf(it.second, 0.0001) }
        if (totalWeight <= 0.0) return null
        val weighted = usable.sumOf { it.first * maxOf(it.second, 0.0001) }
        return round2(weighted / totalWeight)
    }

    /**
     * Moyenne d'une matière, en suivant les règles de Pronote :
     * - les notes « non significatif » sont ignorées ;
     * - un devoir bonus n'entre pas au dénominateur : seuls ses points
     *   au-dessus de 10 s'ajoutent ;
     * - un devoir facultatif n'est pris en compte que s'il améliore la
     *   moyenne, les facultatives étant essayées de la meilleure à la moins
     *   bonne.
     */
    fun subjectAverage(subject: Subject, grades: List<Grade>): Double? =
        subjectAverageFor(subject.id, grades)

    private fun subjectAverageFor(subjectId: String, grades: List<Grade>): Double? {
        val scoped = significantGrades(grades).filter { it.subjectId == subjectId }
        if (scoped.isEmpty()) return null
        val bonus = scoped.filter { it.isBonus }
        val optional = scoped.filter { !it.isBonus && it.isOptional }
            .sortedByDescending { normalizeGrade(it) }
        val regular = scoped.filter { !it.isBonus && !it.isOptional }

        // Sans note ordinaire (uniquement des facultatives), celles-ci se
        // comptent normalement : il n'y a aucune moyenne à améliorer.
        if (regular.isEmpty()) {
            return weightedMean(optional.map { normalizeGrade(it) to it.coefficient })
        }

        var weight = regular.sumOf { maxOf(it.coefficient, 0.0001) }
        var total = regular.sumOf { normalizeGrade(it) * maxOf(it.coefficient, 0.0001) }
        // Bonus : points au-dessus de 10 seulement, sans poids au diviseur.
        bonus.forEach { grade ->
            val aboveTen = (normalizeGrade(grade) - 10.0).coerceAtLeast(0.0)
            total += aboveTen * maxOf(grade.coefficient, 0.0001)
        }
        var current = total / weight
        // Facultatives : la moyenne ne doit jamais baisser.
        for (grade in optional) {
            val c = maxOf(grade.coefficient, 0.0001)
            val candidate = (total + normalizeGrade(grade) * c) / (weight + c)
            if (candidate > current + 1e-9) {
                total += normalizeGrade(grade) * c
                weight += c
                current = candidate
            } else {
                break
            }
        }
        return round2(total / weight)
    }

    /** General average rebuilt from the subject averages, weighted by subject coefficient. */
    fun generalAverageFromSubjects(
        subjects: List<Subject>,
        averages: List<SubjectAverage>,
    ): Double? {
        val bySubject = averages.associateBy { it.subjectId }
        val rows = subjects.mapNotNull { subject ->
            val avg = bySubject[subject.id] ?: return@mapNotNull null
            avg.value to (if (subject.coefficient > 0.0) subject.coefficient else 1.0)
        }
        return weightedMean(rows)
    }

    /** Last-resort fallback: every significant grade. */
    fun generalAverageFromGrades(grades: List<Grade>): Double? =
        weightedMean(significantGrades(grades).map { normalizeGrade(it) to it.coefficient })

    /**
     * Moyenne des notes comptées avant la date de la dernière note (toutes
     * les notes de cette même date sont considérées comme la dernière
     * arrivée). Sert à la variation « depuis la dernière note » : l'ancien
     * calcul comparait la moyenne au premier point du mois, pas à la note.
     */
    fun averageBeforeLatestGrade(grades: List<Grade>): Double? {
        val dated = significantGrades(grades).filter { it.date.isNotBlank() }
        if (dated.isEmpty()) return null
        val latestDate = dated.maxOf { it.date }
        val before = dated.filter { it.date < latestDate }
        if (before.isEmpty()) return null
        return generalAverageFromGrades(before)
    }

    /**
     * Computes the general average.
     * @param official average already provided by Pronote, when available.
     */
    fun calculateGeneralAverage(
        official: Double?,
        subjects: List<Subject>,
        grades: List<Grade>,
        subjectAverages: List<SubjectAverage>,
    ): Pair<Double, Boolean>? =
        resolveGeneralAverage(official, subjects, grades, subjectAverages)

    /**
     * Même calcul, mais en le comparant à l'affichage de la synchro précédente.
     *
     * Pronote recalcule `moyGenerale` avec un temps de retard : une note
     * ajoutée après coup au 1er trimestre peut arriver avant que la moyenne
     * officielle ne suive, et l'app resterait alors figée sur l'ancienne valeur.
     * Le signal est précis : les notes ont changé, la moyenne officielle est
     * identique à la précédente, alors que la moyenne reconstruite à partir des
     * moyennes par matière (celles de Pronote) a bougé. Dans ce cas seulement,
     * la valeur recalculée est la seule à jour ; elle s'affiche en « calculée »
     * jusqu'à ce que le serveur rattrape.
     */
    fun resolveGeneralAverage(
        official: Double?,
        subjects: List<Subject>,
        grades: List<Grade>,
        subjectAverages: List<SubjectAverage>,
        previousOfficial: Double? = null,
        gradesChanged: Boolean = false,
        previousCalculated: Boolean = false,
    ): Pair<Double, Boolean>? {
        // 1. Une moyenne officielle a toujours la priorité, sauf si elle est
        //    restée figée alors que les notes, elles, ont changé.
        if (official != null && !official.isNaN()) {
            val rounded = round2(official)
            // L'estimation reste affichée tant que l'officielle n'a pas bougé :
            // sinon l'écran revenait à l'ancienne valeur dès que les notes
            // cessaient d'être « nouvelles », puis la soupçonnait de nouveau
            // figée — un aller-retour à chaque synchro.
            val frozen = previousOfficial != null &&
                round2(previousOfficial) == rounded &&
                (gradesChanged || previousCalculated)
            val recalculated = generalAverageFromSubjects(subjects, subjectAverages)
                ?: generalAverageFromGrades(grades)
            if (frozen && recalculated != null && recalculated != rounded) {
                return recalculated to true
            }
            return rounded to false
        }

        // 2. Rebuild from the subject averages.
        generalAverageFromSubjects(subjects, subjectAverages)?.let { return it to true }

        // 3. Last resort: every significant grade.
        generalAverageFromGrades(grades)?.let { return it to true }

        return null
    }

    /**
     * « Et si j'avais …/20 coefficient … ? »
     *
     * Moyenne estimée en ajoutant une note hypothétique au bulletin actuel,
     * pondérée par les coefficients comme `generalAverageFromGrades`. Rien
     * n'est enregistré : c'est une estimation locale, et elle vaut `null`
     * quand il n'y a rien à pondérer ou que la note est impossible.
     */
    fun simulatedAverage(
        current: Double,
        totalWeight: Double,
        value: Double,
        maxValue: Double = 20.0,
        coefficient: Double = 1.0,
    ): Double? {
        if (current.isNaN() || totalWeight <= 0.0 || maxValue <= 0.0) return null
        if (coefficient <= 0.0 || value < 0.0 || value > maxValue) return null
        val weighted = current * totalWeight + (value / maxValue) * 20.0 * coefficient
        return round2(weighted / (totalWeight + coefficient))
    }

    /**
     * Evolution of a subject: latest grade versus the running average before it.
     * Positive means improving.
     */
    fun subjectTrend(subject: Subject, grades: List<Grade>): Double? {
        val sorted = significantGrades(grades)
            .filter { it.subjectId == subject.id }
            .sortedByDescending { it.date }
        if (sorted.size < 2) return null

        val latest = sorted.first()
        val previous = weightedMean(
            sorted.drop(1).map { normalizeGrade(it) to it.coefficient },
        ) ?: return null

        return round2(normalizeGrade(latest) - previous)
    }

    /**
     * Moyenne générale : deux décimales, comme sur le bulletin
     * (« 15,42 » plutôt que « 15,4 ») — l'arrondi au dixième effaçait des
     * écarts réels entre deux moyennes très proches.
     */
    fun formatAverage(value: Double): String =
        String.format(java.util.Locale.FRANCE, "%.2f", value)

    fun formatDelta(delta: Double): String {
        val sign = when {
            delta > 0.001 -> "+"
            delta < -0.001 -> "−"
            else -> ""
        }
        return sign + String.format(java.util.Locale.FRANCE, "%.1f", Math.abs(delta))
    }

    fun formatGrade(value: Double, maxValue: Double): String {
        val decimals = if (value == Math.floor(value)) 0 else 1
        return String.format(java.util.Locale.FRANCE, "%.${decimals}f/%s", value, trim(maxValue))
    }

    /** Formats a coefficient like 2 or 1,5 (French decimal). */
    fun trim(value: Double): String =
        if (value == Math.floor(value)) value.toInt().toString()
        else String.format(java.util.Locale.FRANCE, "%.1f", value)
}

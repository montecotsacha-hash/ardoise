package com.pronote.clay.widgets

import com.pronote.clay.core.AverageCalculator
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.Subject

/**
 * Données des widgets, calculées exactement comme les écrans de l'app.
 *
 * Les widgets dessinent des bitmaps : ils doivent lire les mêmes listes que
 * l'accueil (même ordre des notes, mêmes moyennes de matières avec le repli
 * calculé) sous peine d'afficher une autre note ou une autre moyenne.
 */
object WidgetData {

    /** Une matière et sa moyenne, telle que la liste « Matières » de l'app. */
    data class SubjectLine(
        val subject: Subject,
        val average: Double,
        val display: String,
    )

    /**
     * Notes de la plus récente à la plus ancienne, comme la liste « Notes
     * récentes » de l'accueil. Les notes sans date passent en dernier.
     */
    fun gradesByDateDescending(snapshot: SchoolSnapshot?): List<Grade> =
        snapshot?.grades.orEmpty()
            .filter { it.value.isFinite() && it.maxValue > 0.0 }
            .sortedByDescending { it.date }

    /** La dernière note reçue, celle que l'accueil affiche en premier. */
    fun latestGrade(snapshot: SchoolSnapshot?): Grade? =
        gradesByDateDescending(snapshot).firstOrNull()

    /**
     * Moyennes par matière dans l'ordre de l'app : moyenne officielle Pronote
     * quand elle existe, sinon moyenne recalculée depuis les notes. Une
     * matière sans aucune moyenne n'apparaît pas.
     */
    fun subjectLines(snapshot: SchoolSnapshot?): List<SubjectLine> {
        if (snapshot == null) return emptyList()
        val official = snapshot.subjectAverages.associateBy { it.subjectId }
        return snapshot.subjects.mapNotNull { subject ->
            val remote = official[subject.id]?.value?.takeIf { it.isFinite() }
            val computed = AverageCalculator.subjectAverage(subject, snapshot.grades)
            val value = remote ?: computed ?: return@mapNotNull null
            SubjectLine(
                subject = subject,
                average = value,
                display = AverageCalculator.formatAverage(value),
            )
        }
    }

    /**
     * Note et barème prêts à peindre, au format exact de la liste de l'app
     * (« 15,5 » et « /20 »). Découper le texte de [AverageCalculator.formatGrade]
     * garantit que le widget et l'app ne peuvent pas diverger.
     */
    fun gradeTexts(grade: Grade): Pair<String, String> {
        val formatted = AverageCalculator.formatGrade(grade.value, grade.maxValue)
        val slash = formatted.indexOf('/')
        if (slash < 0) return formatted to ""
        return formatted.substring(0, slash) to formatted.substring(slash)
    }

    /** Titre lisible d'une note, ou null quand il répète juste la matière. */
    fun gradeTitle(grade: Grade, subject: Subject?): String? =
        grade.title
            .takeIf { it.isNotBlank() && it != "null" }
            ?.takeUnless { it.equals(subject?.name, ignoreCase = true) }
}

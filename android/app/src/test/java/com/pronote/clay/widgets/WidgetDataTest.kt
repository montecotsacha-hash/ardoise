package com.pronote.clay.widgets

import com.pronote.clay.core.AverageCalculator
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.Student
import com.pronote.clay.domain.Subject
import com.pronote.clay.domain.SubjectAverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Les widgets lisent exactement les mêmes notes et moyennes que l'app. */
class WidgetDataTest {

    private fun snapshot() = SchoolSnapshot(
        student = Student("s1", "eleve", "Martin", "1 G2", "Lycée"),
        subjects = listOf(
            Subject("m1", "Mathématiques", "MAT", "Mme X", 4.0, 0),
            Subject("m2", "Français", "FRA", "M. Y", 2.0, 1),
            Subject("m3", "Latin", "LAT", "", 1.0, 2),
        ),
        grades = listOf(
            Grade("g1", "m1", "DS n°4", 15.5, 20.0, 1.0, "2026-12-04"),
            Grade("g2", "m2", "Dissertation", 12.0, 20.0, 1.0, "2026-12-02"),
            Grade("g3", "m1", "Interro", 18.0, 20.0, 1.0, "2026-11-20"),
            Grade("g4", "m2", "Sans date", 11.0, 20.0, 1.0, ""),
        ),
        subjectAverages = listOf(
            SubjectAverage("m1", 16.33, "T2", AverageSource.OFFICIAL),
        ),
        generalAverage = GeneralAverage(15.0, "T2", AverageSource.OFFICIAL, 0L),
        history = emptyList(),
        fetchedAt = 0L,
    )

    @Test
    fun `la derniere note est la plus recente et les dates vides passent en dernier`() {
        val snapshot = snapshot()

        val latest = WidgetData.latestGrade(snapshot)
        val ordered = WidgetData.gradesByDateDescending(snapshot)

        assertEquals("g1", latest!!.id)
        assertEquals(listOf("g1", "g2", "g3", "g4"), ordered.map { it.id })
        // Même tête de liste que l'écran d'accueil.
        val home = snapshot.grades.sortedByDescending { it.date }.first()
        assertEquals(home.id, latest.id)
        assertEquals(home.value, latest.value, 0.0)
    }

    @Test
    fun `la derniere note ignore les valeurs invalides`() {
        val broken = snapshot().copy(
            grades = listOf(Grade("bad", "m1", "?", Double.NaN, 20.0, 1.0, "2026-12-05")),
        )
        assertNull(WidgetData.latestGrade(broken))
    }

    @Test
    fun `les moyennes par matiere reprennent l'ordre et le repli calcule de l'app`() {
        val lines = WidgetData.subjectLines(snapshot())

        // Maths : moyenne officielle. Français : recalculée depuis ses notes.
        // Latin : aucune note, aucune moyenne → absent.
        assertEquals(listOf("Mathématiques", "Français"), lines.map { it.subject.name })
        assertEquals(16.33, lines[0].average, 0.001)
        // (12 + 11) / 2 = 11,5
        assertEquals(11.5, lines[1].average, 0.001)
        assertEquals("11,50", lines[1].display)
    }

    @Test
    fun `le texte de la note est celui de l'app`() {
        val grade = Grade("g", "m1", "DS", 15.5, 20.0, 1.0, "2026-12-04")

        val (value, unit) = WidgetData.gradeTexts(grade)

        assertEquals(AverageCalculator.formatGrade(grade.value, grade.maxValue), value + unit)
        assertEquals("15,5", value)
        assertEquals("/20", unit)
    }

    @Test
    fun `le titre qui repete la matiere n'est pas affiche deux fois`() {
        val maths = snapshot().subjects.first()
        val grade = Grade("g", "m1", "Mathématiques", 15.5, 20.0, 1.0, "2026-12-04")

        assertNull(WidgetData.gradeTitle(grade, maths))
        assertEquals("DS n°4", WidgetData.gradeTitle(grade.copy(title = "DS n°4"), maths))
    }
}

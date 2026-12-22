package com.pronote.clay.core

import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.Subject
import com.pronote.clay.domain.SubjectAverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the pure calculation layer the home screen renders.
 */
class AverageCalculatorTest {

    private val maths = Subject(
        id = "maths",
        name = "Mathématiques",
        shortName = "MAT",
        teacher = "Mme Dubois",
        coefficient = 6.0,
        colorIndex = 0,
    )

    private fun grade(
        id: String,
        value: Double,
        max: Double = 20.0,
        coef: Double = 1.0,
        counts: Boolean = true,
        date: String = "2026-01-10",
        bonus: Boolean = false,
        optional: Boolean = false,
    ) = Grade(
        id = id,
        subjectId = "maths",
        title = "Devoir",
        value = value,
        maxValue = max,
        coefficient = coef,
        date = date,
        countsTowardAverage = counts,
        isBonus = bonus,
        isOptional = optional,
    )

    @Test
    fun `normalises a grade onto the 20 scale`() {
        assertEquals(16.0, AverageCalculator.normalizeGrade(grade("a", 8.0, max = 10.0)), 0.001)
    }

    @Test
    fun `excludes grades marked non significant`() {
        val grades = listOf(grade("a", 12.0), grade("b", 20.0, counts = false))
        assertEquals(12.0, AverageCalculator.subjectAverage(maths, grades)!!, 0.001)
    }

    @Test
    fun `weights the subject mean by coefficient`() {
        val grades = listOf(grade("a", 10.0, coef = 1.0), grade("b", 20.0, coef = 3.0))
        assertEquals(17.5, AverageCalculator.subjectAverage(maths, grades)!!, 0.001)
    }

    @Test
    fun `un devoir bonus n'ajoute que les points au-dessus de 10`() {
        // (12 + 16 + 7) / 2 = 17,5 : les 7 points au-dessus de 10 de la note
        // bonus 17 s'ajoutent sans compter au diviseur.
        val grades = listOf(
            grade("a", 12.0),
            grade("b", 16.0),
            grade("bonus", 17.0, bonus = true),
        )
        assertEquals(17.5, AverageCalculator.subjectAverage(maths, grades)!!, 0.001)
    }

    @Test
    fun `un devoir bonus sous 10 ne change rien`() {
        val grades = listOf(
            grade("a", 12.0),
            grade("b", 16.0),
            grade("bonus", 8.0, bonus = true),
        )
        assertEquals(14.0, AverageCalculator.subjectAverage(maths, grades)!!, 0.001)
    }

    @Test
    fun `les devoirs facultatifs ne comptent que s'ils ameliorent la moyenne`() {
        // Base (16 + 18) / 2 = 17. La meilleure facultative (20) fait monter
        // à 18 ; la suivante (17) ferait baisser à 17,75 : elle est ignorée.
        val grades = listOf(
            grade("a", 16.0),
            grade("b", 18.0),
            grade("f1", 20.0, optional = true),
            grade("f2", 17.0, optional = true),
        )
        assertEquals(18.0, AverageCalculator.subjectAverage(maths, grades)!!, 0.001)

        // Une facultative plus basse que la moyenne ne compte pas.
        val lower = listOf(
            grade("a", 12.0),
            grade("b", 14.0),
            grade("f", 10.0, optional = true),
        )
        assertEquals(13.0, AverageCalculator.subjectAverage(maths, lower)!!, 0.001)
    }

    @Test
    fun `une matiere avec uniquement des facultatives les compte normalement`() {
        val grades = listOf(
            grade("f1", 15.0, optional = true),
            grade("f2", 11.0, optional = true),
        )
        assertEquals(13.0, AverageCalculator.subjectAverage(maths, grades)!!, 0.001)
    }

    @Test
    fun `returns null when every grade is excluded`() {
        val grades = listOf(grade("a", 10.0, counts = false))
        assertNull(AverageCalculator.subjectAverage(maths, grades))
    }

    @Test
    fun `simule une note sur la moyenne pondérée`() {
        // 12,00 de moyenne sur 10 de coefficients, une note de 18 coefficient 2 :
        // (12 × 10 + 18 × 2) / 12 = 13,00.
        assertEquals(
            13.00,
            AverageCalculator.simulatedAverage(12.0, 10.0, 18.0, coefficient = 2.0)!!,
            0.001,
        )
        // À coefficient égal au total, la note compte pour moitié.
        assertEquals(
            15.00,
            AverageCalculator.simulatedAverage(12.0, 2.0, 18.0, coefficient = 2.0)!!,
            0.001,
        )
    }

    @Test
    fun `refuse une simulation impossible`() {
        assertNull(AverageCalculator.simulatedAverage(12.0, 0.0, 18.0))
        assertNull(AverageCalculator.simulatedAverage(12.0, 10.0, 18.0, coefficient = 0.0))
        assertNull(AverageCalculator.simulatedAverage(12.0, 10.0, 25.0))
        assertNull(AverageCalculator.simulatedAverage(12.0, 10.0, -1.0))
    }

    @Test
    fun `la moyenne avant la derniere note ignore les notes de sa date`() {
        val grades = listOf(
            grade("a", 10.0, date = "2026-01-10"),
            grade("b", 20.0, date = "2026-02-10"),
            grade("c", 20.0, date = "2026-02-10"),
        )
        // Les deux notes du 10 février sont la dernière arrivée : avant elles,
        // la moyenne valait 10.
        assertEquals(10.0, AverageCalculator.averageBeforeLatestGrade(grades)!!, 0.001)
        assertNull(AverageCalculator.averageBeforeLatestGrade(listOf(grade("a", 10.0))))
    }

    @Test
    fun `keeps the official average when Pronote provides one`() {
        val result = AverageCalculator.calculateGeneralAverage(
            official = 15.77,
            subjects = listOf(maths),
            grades = emptyList(),
            subjectAverages = emptyList(),
        )
        assertEquals(15.77, result!!.first, 0.001)
        assertEquals(false, result.second)
    }

    @Test
    fun `recalcule une moyenne officielle figee apres une nouvelle note`() {
        // Pronote renvoie encore l'ancienne moyenne alors qu'une note du T1
        // vient d'arriver : la moyenne reconstruite est la seule a jour.
        val result = AverageCalculator.resolveGeneralAverage(
            official = 15.77,
            subjects = listOf(maths),
            grades = listOf(grade("a", 16.0)),
            subjectAverages = listOf(SubjectAverage("maths", 16.0, "T1", AverageSource.OFFICIAL)),
            previousOfficial = 15.77,
            gradesChanged = true,
        )
        assertEquals(16.0, result!!.first, 0.001)
        assertTrue(result.second)
    }

    @Test
    fun `garde la moyenne officielle quand elle a bouge`() {
        val result = AverageCalculator.resolveGeneralAverage(
            official = 15.77,
            subjects = listOf(maths),
            grades = listOf(grade("a", 16.0)),
            subjectAverages = listOf(SubjectAverage("maths", 16.0, "T1", AverageSource.OFFICIAL)),
            previousOfficial = 15.2,
            gradesChanged = true,
        )
        assertEquals(15.77, result!!.first, 0.001)
        assertEquals(false, result.second)
    }

    @Test
    fun `garde la moyenne officielle quand aucune note n'a change`() {
        val result = AverageCalculator.resolveGeneralAverage(
            official = 15.77,
            subjects = listOf(maths),
            grades = listOf(grade("a", 16.0)),
            subjectAverages = listOf(SubjectAverage("maths", 16.0, "T1", AverageSource.OFFICIAL)),
            previousOfficial = 15.77,
            gradesChanged = false,
        )
        assertEquals(15.77, result!!.first, 0.001)
        assertEquals(false, result.second)
    }

    @Test
    fun `recalculates a hidden average from the subject averages`() {
        val averages = listOf(
            SubjectAverage("maths", 16.0, "T2", AverageSource.OFFICIAL),
        )
        val result = AverageCalculator.calculateGeneralAverage(
            official = null,
            subjects = listOf(maths),
            grades = emptyList(),
            subjectAverages = averages,
        )
        assertEquals(16.0, result!!.first, 0.001)
        assertTrue(result.second)
    }

    @Test
    fun `formats averages deltas and grades with french decimals`() {
        assertEquals("15,75", AverageCalculator.formatAverage(15.75))
        assertEquals("+0,5", AverageCalculator.formatDelta(0.5))
        assertEquals("−1,0", AverageCalculator.formatDelta(-1.0))
        assertEquals("0,0", AverageCalculator.formatDelta(0.0))
        assertEquals("8/10", AverageCalculator.formatGrade(8.0, 10.0))
        assertEquals("15,5/20", AverageCalculator.formatGrade(15.5, 20.0))
    }

    @Test
    fun `trims coefficients for the UI`() {
        assertEquals("2", AverageCalculator.trim(2.0))
        assertEquals("1,5", AverageCalculator.trim(1.5))
    }

    @Test
    fun `reports an improving subject trend`() {
        val grades = listOf(
            grade("recent", 18.0, date = "2026-02-01"),
            grade("older", 10.0, date = "2026-01-01"),
        )
        assertEquals(8.0, AverageCalculator.subjectTrend(maths, grades)!!, 0.001)
    }
}
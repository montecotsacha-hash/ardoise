package com.pronote.clay.core

import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.GeneralAverage
import com.pronote.clay.domain.Subject
import com.pronote.clay.domain.SubjectAverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La moyenne affichée ne fait plus l'aller-retour officielle / estimation.
 *
 * Le calcul comparait l'officielle à la valeur du dernier instantané, qui
 * pouvait être notre propre estimation : dès que les notes cessaient d'être
 * « nouvelles », l'écran revenait à l'ancienne moyenne, puis la soupçonnait de
 * nouveau figée au passage suivant. Une valeur stable ne doit plus bouger.
 */
class AverageStabilityTest {

    private val maths = Subject(
        id = "maths",
        name = "Mathématiques",
        shortName = "MAT",
        teacher = "Mme Dubois",
        coefficient = 6.0,
        colorIndex = 0,
    )

    private fun resolve(
        official: Double?,
        previousOfficial: Double?,
        gradesChanged: Boolean,
        previousCalculated: Boolean,
    ) = AverageCalculator.resolveGeneralAverage(
        official = official,
        subjects = listOf(maths),
        grades = emptyList(),
        // Le bulletin par matière, lui, a bougé : 12,10, alors que la moyenne
        // générale officielle annonce encore 12,00.
        subjectAverages = listOf(SubjectAverage("maths", 12.1, "T2", AverageSource.OFFICIAL)),
        previousOfficial = previousOfficial,
        gradesChanged = gradesChanged,
        previousCalculated = previousCalculated,
    )

    @Test
    fun `une note ajoutée sur une officielle figée affiche l'estimation`() {
        val result = resolve(12.0, 12.0, gradesChanged = true, previousCalculated = false)

        assertEquals(12.1, result!!.first, 0.001)
        assertTrue(result.second)
    }

    @Test
    fun `l'estimation tient tant que l'officielle n'a pas bougé`() {
        // Synchro suivante : plus aucune note nouvelle, l'officielle est
        // toujours à 12,00. L'écran doit garder 12,10, pas revenir à 12,00.
        val second = resolve(12.0, 12.0, gradesChanged = false, previousCalculated = true)
        assertEquals(12.1, second!!.first, 0.001)
        assertTrue(second.second)

        // Et la suivante, encore.
        val third = resolve(12.0, 12.0, gradesChanged = false, previousCalculated = true)
        assertEquals(12.1, third!!.first, 0.001)
    }

    @Test
    fun `quand Pronote rattrape, l'officielle reprend la main`() {
        val caughtUp = resolve(12.1, 12.0, gradesChanged = false, previousCalculated = true)

        assertEquals(12.1, caughtUp!!.first, 0.001)
        assertFalse("l'officielle doit reprendre la main", caughtUp.second)
    }

    @Test
    fun `la référence officielle ignore nos propres estimations`() {
        val estimated = GeneralAverage(
            value = 12.1,
            period = "T2",
            source = AverageSource.CALCULATED,
            updatedAt = 0L,
            officialValue = 12.0,
        )
        assertEquals(12.0, estimated.officialBaseline()!!, 0.001)

        val official = GeneralAverage(12.0, "T2", AverageSource.OFFICIAL, 0L)
        assertEquals(12.0, official.officialBaseline()!!, 0.001)

        // Ancien cache, sans valeur officielle connue : aucune référence.
        assertNull(
            GeneralAverage(12.1, "T2", AverageSource.CALCULATED, 0L).officialBaseline(),
        )
    }
}

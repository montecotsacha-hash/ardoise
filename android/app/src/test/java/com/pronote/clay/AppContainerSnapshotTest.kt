package com.pronote.clay

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.data.local.LocalDataSource
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.Student
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Les widgets lisent l'instantané par [AppContainer.currentSnapshot] : il doit
 * être le même que celui de l'écran, trimestre compris.
 *
 * Le lire sans période renvoyait le cache général — donc un autre trimestre —
 * et l'écran d'accueil comme le widget affichaient deux moyennes différentes
 * pour le même compte.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppContainerSnapshotTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val store get() = LocalDataSource(context)

    /** L'écriture de l'instantané est suspendue (durable, hors fil principal). */
    private fun LocalDataSource.save(
        accountId: String,
        snapshot: SchoolSnapshot,
        periodId: String? = null,
    ) = runBlocking { saveSnapshot(accountId, snapshot, periodId) }

    private fun snapshot(gradeId: String, value: Double) = SchoolSnapshot(
        student = Student("s1", "eleve", "M", "1 G2", "Lycée"),
        subjects = emptyList(),
        grades = listOf(Grade(gradeId, "m1", "DS", value, 20.0, 1.0, "2026-10-01")),
        subjectAverages = emptyList(),
        generalAverage = null,
        history = emptyList(),
        fetchedAt = 0L,
    )

    @Test
    fun `l instantane des widgets est celui du trimestre choisi`() {
        store.save("acct-w", snapshot("g1", 8.0), "T1")
        store.save("acct-w", snapshot("g2", 16.0), "T2")
        store.saveSelectedPeriod("acct-w", "T2")

        val shown = AppContainer(context).currentSnapshot("acct-w")

        assertEquals(listOf("g2"), shown!!.grades.map { it.id })
    }

    @Test
    fun `sans cache de ce trimestre l instantane general prend le relais`() {
        store.save("acct-x", snapshot("g0", 11.0))
        store.saveSelectedPeriod("acct-x", "T3")

        val shown = AppContainer(context).currentSnapshot("acct-x")

        assertEquals(listOf("g0"), shown!!.grades.map { it.id })
    }
}

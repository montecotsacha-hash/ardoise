package com.pronote.clay.domain

import com.pronote.clay.core.AverageCalculator
import com.pronote.clay.core.PronoteResult
import com.pronote.clay.data.PronoteRepository

/**
 * Use cases — the only business entry point for ViewModels.
 * ViewModels must never talk to the connector, the vault or the local cache.
 */

class LoginUseCase(private val repository: PronoteRepository) {
    suspend fun execute(
        accountId: String,
        schoolUrl: String,
        username: String,
        password: String,
    ): PronoteResult<PronoteSession> =
        repository.login(accountId, schoolUrl, username, password)
}

class LogoutUseCase(private val repository: PronoteRepository) {
    suspend fun execute(accountId: String) = repository.logout(accountId)
}

class GetCachedDataUseCase(private val repository: PronoteRepository) {
    /**
     * [periodId] restreint la lecture au cache de ce trimestre : c'est ce qui
     * empêche un changement de trimestre hors ligne d'afficher la moyenne du
     * trimestre précédent.
     */
    fun execute(accountId: String, periodId: String? = null): SchoolSnapshot? =
        repository.getCachedSnapshot(accountId, periodId)
}

class SyncPronoteUseCase(private val repository: PronoteRepository) {
    suspend fun execute(accountId: String, periodId: String? = null) =
        repository.sync(accountId, periodId)
}

/** Périodes (trimestres) proposées par l'établissement. */
class GetPeriodsUseCase(private val repository: PronoteRepository) {
    fun execute(accountId: String): List<PeriodOption> = repository.availablePeriods(accountId)
}

/** Trimestre actuellement affiché. */
class GetSelectedPeriodUseCase(private val repository: PronoteRepository) {
    fun execute(accountId: String): String? = repository.selectedPeriodId(accountId)
}

/**
 * Retient le trimestre choisi, sans réseau : le choix survit à un échec de
 * chargement et au redémarrage.
 */
class RememberPeriodUseCase(private val repository: PronoteRepository) {
    fun execute(accountId: String, periodId: String) =
        repository.rememberPeriod(accountId, periodId)
}

/** Charge les notes d'un trimestre précis (sélecteur de période). */
class LoadPeriodUseCase(private val repository: PronoteRepository) {
    suspend fun execute(accountId: String, periodId: String) =
        repository.sync(accountId, periodId)
}

/** Historique fusionné de tous les trimestres connus (courbe « Année »). */
class GetHistoryUseCase(private val repository: PronoteRepository) {
    fun execute(accountId: String, days: Long): List<HistoryPoint> =
        repository.getHistory(accountId, days)
}

/** Timetable of one week, network-backed with a short repository cache. */
class GetTimetableUseCase(private val repository: PronoteRepository) {
    suspend fun execute(
        accountId: String,
        weekStartIso: String,
    ): PronoteResult<List<TimetableLesson>> =
        repository.getTimetable(accountId, weekStartIso)
}

/** Absences et retards, avec le même fonctionnement cache puis réseau. */
class GetAttendanceUseCase(private val repository: PronoteRepository) {
    fun cached(accountId: String): List<AttendanceEntry> = repository.cachedAttendance(accountId)

    suspend fun execute(accountId: String): PronoteResult<List<AttendanceEntry>> =
        repository.getAttendance(accountId)
}

/** Dernière semaine d'emploi du temps mémorisée (widget du jour). */
class GetCachedWeekUseCase(private val repository: PronoteRepository) {
    fun execute(accountId: String): List<TimetableLesson> = repository.cachedWeek(accountId)
}

class RefreshSessionUseCase(private val repository: PronoteRepository) {
    /**
     * [force] vient d'un geste de l'utilisateur : il court-circuite l'anti-rafale.
     * La cause de l'échec remonte telle quelle (elle est affichée).
     */
    suspend fun execute(accountId: String, force: Boolean = false) =
        repository.refreshSession(accountId, force)
}

/**
 * « Supprimer mes données » : instantané, session, secrets — et le journal des
 * décisions d'alerte, qui cite des moyennes, des trimestres et des heures.
 * Il vit dans ses propres préférences, donc ce cas d'usage doit l'effacer
 * explicitement : sans ça, le journal survivait à la suppression du compte.
 */
class DeleteLocalDataUseCase(
    private val repository: PronoteRepository,
    private val averageAlerts: com.pronote.clay.notifications.AverageAlerts? = null,
    private val gradeAlerts: com.pronote.clay.notifications.GradeAlerts? = null,
) {
    suspend fun execute(accountId: String) {
        averageAlerts?.forget(accountId)
        gradeAlerts?.forget(accountId)
        repository.deleteLocalData(accountId)
    }
}

class GetStudentUseCase {
    fun execute(snapshot: SchoolSnapshot?): Student? = snapshot?.student
}

class GetSubjectsUseCase {
    fun execute(snapshot: SchoolSnapshot?): List<Subject> = snapshot?.subjects.orEmpty()
}

class GetGradesUseCase {
    fun execute(snapshot: SchoolSnapshot?, subjectId: String? = null): List<Grade> {
        val grades = snapshot?.grades ?: return emptyList()
        val scoped = if (subjectId != null) grades.filter { it.subjectId == subjectId } else grades
        return scoped.sortedByDescending { it.date }
    }
}

class GetAveragesUseCase {
    fun execute(snapshot: SchoolSnapshot?): List<SubjectAverage> = snapshot?.subjectAverages.orEmpty()
}

/** UI-facing summary of the general average. */
data class AverageSummary(
    val value: Double,
    val source: AverageSource,
    val display: String,
    val delta: Double?,
    val deltaDisplay: String?,
    /** Somme des coefficients des notes comptées : sert au simulateur. */
    val totalWeight: Double = 0.0,
)

class CalculateGeneralAverageUseCase {
    fun execute(snapshot: SchoolSnapshot?): AverageSummary? {
        val average = snapshot?.generalAverage ?: return null
        val history = snapshot.history
        val counted = AverageCalculator.significantGrades(snapshot.grades)
        // « Depuis la dernière note » : on compare à la moyenne d'avant les
        // notes de la date la plus récente. Le point précédent de l'historique
        // est le premier devoir du mois, pas la dernière note.
        val delta = if (counted.isNotEmpty()) {
            AverageCalculator.averageBeforeLatestGrade(counted)?.let {
                AverageCalculator.round2(average.value - it)
            }
        } else if (history.size > 1) {
            AverageCalculator.round2(average.value - history[history.size - 2].value)
        } else null

        return AverageSummary(
            value = average.value,
            source = average.source,
            display = AverageCalculator.formatAverage(average.value),
            delta = delta,
            deltaDisplay = delta?.let { AverageCalculator.formatDelta(it) },
            totalWeight = AverageCalculator.significantGrades(snapshot?.grades.orEmpty())
                .sumOf { maxOf(it.coefficient, 0.0001) },
        )
    }
}

/** One row of the subjects list. */
data class SubjectRow(
    val subject: Subject,
    val average: Double?,
    val display: String,
    val delta: Double?,
    val deltaDisplay: String?,
    val gradeCount: Int,
    val source: AverageSource,
)

class GetSubjectRowsUseCase {
    fun execute(snapshot: SchoolSnapshot?): List<SubjectRow> {
        if (snapshot == null) return emptyList()
        val bySubject = snapshot.subjectAverages.associateBy { it.subjectId }

        return snapshot.subjects.map { subject ->
            val remote = bySubject[subject.id]
            val computed = AverageCalculator.subjectAverage(subject, snapshot.grades)
            val average = remote?.value ?: computed
            val delta = AverageCalculator.subjectTrend(subject, snapshot.grades)

            SubjectRow(
                subject = subject,
                average = average,
                display = average?.let { AverageCalculator.formatAverage(it) } ?: "—",
                delta = delta,
                deltaDisplay = delta?.let { AverageCalculator.formatDelta(it) },
                gradeCount = snapshot.grades.count { it.subjectId == subject.id },
                source = remote?.source ?: AverageSource.CALCULATED,
            )
        }
    }
}

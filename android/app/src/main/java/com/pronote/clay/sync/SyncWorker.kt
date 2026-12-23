package com.pronote.clay.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.pronote.clay.PronoteApp
import com.pronote.clay.core.Logger
import com.pronote.clay.core.PronoteError
import com.pronote.clay.notifications.LocalNotifications

/**
 * SyncWorker — periodic background synchronisation.
 *
 * Registered as unique work under [SyncManager.PERIODIC_SYNC_WORK_NAME] so the
 * system can never run two syncs at once. It exits early when offline.
 */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        val container = (applicationContext as PronoteApp).container
        if (!container.preferences.load().autoSync) {
            Logger.info("Sync skipped: automatic sync disabled")
            return androidx.work.ListenableWorker.Result.success()
        }

        val accountId = container.activeAccountId()
            ?: return androidx.work.ListenableWorker.Result.success()

        if (!container.networkMonitor.isOnline()) {
            Logger.info("Sync skipped: offline")
            return androidx.work.ListenableWorker.Result.success()
        }

        // Pas de reconnexion préalable : SyncManager ne se reconnecte que si la
        // synchro échoue vraiment, et une seule fois. Restaurer la session ici
        // relisait tout l'instantané puis le synchro le relisait encore, et
        // chaque essai comptait comme une connexion de plus pour Pronote.
        val result = container.syncManager.sync(accountId)
        if (result.ok) {
            val preferences = container.preferences.load()
            val snapshot = result.snapshot
            // La référence de moyenne avance à CHAQUE synchro réussie, même
            // quand c'est une note qui est annoncée : sinon l'alerte suivante
            // comparerait à une valeur vieille de plusieurs heures.
            // Seul le CONTENU jamais vu compte comme une arrivée : une note
            // renumérotée par le serveur ne doit pas faire parler la moyenne.
            val unseenGrades = container.gradeAlerts.unseen(accountId, result.newGrades)
            val averageAlert = container.averageAlerts.takeAlert(
                accountId,
                snapshot,
                unseenGrades,
            )
            // Une note déjà annoncée ne l'est plus jamais : la détection par
            // instantanés peut la redécouvrir (référence périmée, identifiants
            // renumérotés), la mémoire du contenu, non.
            // Le journal doit aussi expliquer un silence : la mémoire décide
            // même quand le réglage est coupé, elle ne retient simplement rien.
            val unseenGrade = if (snapshot != null) {
                container.gradeAlerts.firstUnseen(
                    accountId,
                    result.newGrades,
                    notify = preferences.notifyNewGrades,
                )
            } else {
                null
            }
            if (unseenGrade != null && snapshot != null) {
                val grade = unseenGrade
                val subject = snapshot.subjects.find { it.id == grade.subjectId }
                LocalNotifications.notify(
                    applicationContext,
                    "Nouvelle note",
                    LocalNotifications.newGradeNotification(grade, subject),
                    event = LocalNotifications.gradeEvent(accountId, grade),
                )
            } else if (preferences.notifyAverageChange && averageAlert != null) {
                // La valeur n'entre dans la mémoire des annonces qu'après un
                // envoi réel : une note qui prend la place laissait sinon une
                // moyenne jamais dite passer pour déjà dite.
                val posted = LocalNotifications.notify(
                    applicationContext,
                    "Ta moyenne a changé",
                    averageAlert.body,
                    event = averageAlert.event,
                )
                if (posted) container.averageAlerts.markAnnounced(averageAlert)
            }
        }

        val permanent = result.errorType is PronoteError.InvalidCredentials ||
            result.errorType is PronoteError.CaptchaRequired ||
            result.errorType is PronoteError.InvalidPronoteUrl ||
            result.errorType is PronoteError.TooManyAttempts
        return if (result.ok || result.skipped != null || permanent) {
            androidx.work.ListenableWorker.Result.success()
        } else {
            androidx.work.ListenableWorker.Result.retry()
        }
    }
}

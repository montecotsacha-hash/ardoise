package com.pronote.clay.notifications

import android.content.Context
import com.pronote.clay.domain.Grade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Mémoire durable des notes déjà annoncées.
 *
 * La détection des notes nouvelles compare deux instantanés : elle ignore ce
 * que l'utilisateur a déjà vu si l'instantané de référence manque, s'il est
 * périmé (worker arrêté avant l'écriture disque) ou si le serveur renumérote
 * ses notes. La même note repassait alors pour nouvelle à chaque synchro
 * horaire, d'où une notification identique toutes les heures.
 *
 * Cette mémoire-ci ne dépend ni du cache d'instantané ni des identifiants du
 * serveur : elle retient une empreinte du CONTENU de chaque note annoncée et
 * l'écrit avec `commit()`, pour survivre à un worker tué juste après coup.
 */
class GradeAlerts(private val context: Context) {

    /**
     * La première note de [grades] jamais annoncée, ou null si toutes le sont
     * déjà.
     *
     * Toutes les notes reçues sont retenues, pas seulement celle qu'on annonce :
     * elles ont été vues par cette synchro, et l'alerte ne parle que d'une note.
     */
    suspend fun firstUnseen(accountId: String, grades: List<Grade>): Grade? {
        if (grades.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            val remembered = remembered(accountId).toMutableSet()
            val unseen = grades.filter { signature(it) !in remembered }
            if (unseen.isEmpty()) return@withContext null
            remembered += grades.map { signature(it) }
            remember(accountId, remembered)
            unseen.first()
        }
    }

    /** « Supprimer mes données » emporte cette mémoire comme le reste. */
    suspend fun forget(accountId: String) {
        withContext(Dispatchers.IO) {
            prefs().edit().remove(key(accountId)).commit()
        }
    }

    private fun remembered(accountId: String): List<String> =
        prefs().getString(key(accountId), null)
            ?.split(SEP)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    /**
     * Écriture durable, hors du fil principal : un worker arrêté juste après sa
     * synchro ne doit pas repartir en oubliant ce qu'il vient d'annoncer.
     */
    @Suppress("ApplySharedPref")
    private fun remember(accountId: String, signatures: Set<String>) {
        val kept = signatures.toList().takeLast(MAX_REMEMBERED)
        prefs().edit().putString(key(accountId), kept.joinToString(SEP.toString())).commit()
    }

    /**
     * Empreinte du contenu : l'identifiant du serveur peut changer d'une
     * synchro à l'autre, ou manquer — le contenu d'une note, non. Deux notes
     * réellement distinctes diffèrent par au moins une de ces valeurs.
     */
    private fun signature(grade: Grade): String = listOf(
        grade.subjectId,
        grade.date,
        grade.title,
        format(grade.value),
        format(grade.maxValue),
        format(grade.coefficient),
    ).joinToString("|") { it.replace('|', ' ').replace(SEP, ' ') }

    private fun format(value: Double): String = String.format(Locale.US, "%.3f", value)

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(accountId: String) = "announced.$accountId"

    companion object {
        private const val PREFS = "pronote_grade_alerts"

        /** Séparateur de signatures : un caractère qu'aucun libellé ne contient. */
        private const val SEP = '\u001f'

        /** Assez large pour couvrir une année scolaire sans écrire à l'infini. */
        const val MAX_REMEMBERED = 400
    }
}

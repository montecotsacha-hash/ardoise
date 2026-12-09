package com.pronote.clay.notifications

import android.content.Context
import com.pronote.clay.domain.Grade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Mémoire durable des notes déjà annoncées, et journal de ses décisions.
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
 *
 * Chaque passage laisse une [Decision] : combien de notes sont arrivées,
 * combien étaient inédites, laquelle a sonné et pourquoi. C'est là qu'on lit la
 * cause d'une notification qui revient.
 */
class GradeAlerts(private val context: Context) {

    /**
     * Ce qu'a décidé l'application lors d'une synchro, en clair : ce qu'elle
     * avait sous les yeux (notes reçues, notes inédites, note concernée) et la
     * conclusion.
     */
    data class Decision(
        val at: Long,
        val received: Int,
        val unseen: Int,
        val note: String,
        val outcome: String,
    ) {
        /** Vrai si cette décision a effectivement posté une notification. */
        val posted: Boolean get() = outcome == ANNOUNCED
    }

    /**
     * Les notes dont le CONTENU n'a jamais été annoncé. Ne retient rien et
     * n'écrit aucune décision : [firstUnseen] s'en charge. Sert à savoir si une
     * alerte de moyenne repose sur une vraie arrivée, et non sur une note
     * renumérotée par le serveur.
     */
    suspend fun unseen(accountId: String, grades: List<Grade>): List<Grade> =
        withContext(Dispatchers.IO) {
            val remembered = remembered(accountId).toSet()
            grades.filter { signature(it) !in remembered }
        }

    /**
     * La première note de [grades] jamais annoncée, ou null si toutes le sont
     * déjà.
     *
     * Toutes les notes reçues sont retenues, pas seulement celle qu'on annonce :
     * elles ont été vues par cette synchro, et l'alerte ne parle que d'une note.
     *
     * [notify] faux (réglage « Nouvelles notes » coupé) ne retient rien — le
     * rallumer ne doit pas déverser les notes de la semaine — mais inscrit la
     * décision au journal : un silence doit avoir une raison lisible.
     */
    suspend fun firstUnseen(
        accountId: String,
        grades: List<Grade>,
        notify: Boolean = true,
    ): Grade? = withContext(Dispatchers.IO) {
        when {
            !notify -> {
                record(accountId, Decision(now(), grades.size, 0, "—", DISABLED))
                null
            }

            grades.isEmpty() -> {
                record(accountId, Decision(now(), 0, 0, "—", NO_GRADE))
                null
            }

            else -> {
                val remembered = remembered(accountId).toMutableSet()
                val unseen = grades.filter { signature(it) !in remembered }
                if (unseen.isEmpty()) {
                    record(
                        accountId,
                        Decision(now(), grades.size, 0, describe(grades.first()), ALREADY),
                    )
                    null
                } else {
                    remembered += grades.map { signature(it) }
                    remember(accountId, remembered)
                    val announced = unseen.first()
                    record(
                        accountId,
                        Decision(now(), grades.size, unseen.size, describe(announced), ANNOUNCED),
                    )
                    announced
                }
            }
        }
    }

    /** Les dernières décisions, la plus récente d'abord. */
    fun decisions(accountId: String): List<Decision> {
        val raw = prefs().getString(decisionsKey(accountId), null) ?: return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val fields = line.split(SEP)
            if (fields.size != 5) return@mapNotNull null
            Decision(
                at = fields[0].toLongOrNull() ?: return@mapNotNull null,
                received = fields[1].toIntOrNull() ?: 0,
                unseen = fields[2].toIntOrNull() ?: 0,
                note = fields[3],
                outcome = fields[4],
            )
        }
    }

    /**
     * « Supprimer mes données » emporte cette mémoire ET son journal : il cite
     * des notes, des dates et des heures de synchro.
     */
    suspend fun forget(accountId: String) {
        withContext(Dispatchers.IO) {
            prefs().edit().remove(key(accountId)).remove(decisionsKey(accountId)).commit()
        }
    }

    suspend fun clearDecisions(accountId: String) {
        withContext(Dispatchers.IO) {
            prefs().edit().remove(decisionsKey(accountId)).commit()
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

    @Suppress("ApplySharedPref")
    private fun record(accountId: String, decision: Decision) {
        val line = listOf(
            decision.at.toString(),
            decision.received.toString(),
            decision.unseen.toString(),
            decision.note,
            decision.outcome,
        ).joinToString(SEP.toString()) { it.replace(SEP, ' ').replace('\n', ' ') }
        val previous = prefs().getString(decisionsKey(accountId), null)
        val entries = (listOf(line) + previous.orEmpty().lines())
            .filter { it.isNotBlank() }
            .take(MAX_DECISIONS)
        prefs().edit().putString(decisionsKey(accountId), entries.joinToString("\n")).commit()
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

    /** La note telle qu'elle se lit dans le journal. */
    private fun describe(grade: Grade): String =
        "${grade.title} · ${number(grade.value)}/${number(grade.maxValue)} · ${grade.date}"

    private fun format(value: Double): String = String.format(Locale.US, "%.3f", value)

    private fun number(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString()
        else String.format(Locale.US, "%.2f", value)

    private fun now(): Long = System.currentTimeMillis()

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(accountId: String) = "announced.$accountId"

    private fun decisionsKey(accountId: String) = "decisions.$accountId"

    companion object {
        private const val PREFS = "pronote_grade_alerts"

        /** Séparateur de signatures : un caractère qu'aucun libellé ne contient. */
        private const val SEP = '\u001f'

        /** Assez large pour couvrir une année scolaire sans écrire à l'infini. */
        const val MAX_REMEMBERED = 400

        /** Assez pour couvrir deux jours de worker horaire. */
        const val MAX_DECISIONS = 40

        /** Ce que porte une décision qui a réellement posté une notification. */
        const val ANNOUNCED = "notifiée"

        /** La note reçue était déjà connue : c'est ici qu'on voit un retour. */
        const val ALREADY = "déjà annoncée (contenu identique)"

        const val NO_GRADE = "aucune note reçue"

        const val DISABLED = "alertes de notes désactivées"
    }
}

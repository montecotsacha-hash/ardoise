package com.pronote.clay.data.remote

import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------- vie scolaire
//
// Les deux réponses arrivent sous la même forme que l'emploi du temps : des
// listes tantôt directes, tantôt enveloppées dans `V`, des dates tantôt en
// tableau `[année, mois, jour, h, min]`, tantôt en chaîne `dd/MM/yyyy`. Rien
// ici ne suppose une seule forme : un serveur qui change d'emballage ne doit
// pas vider l'écran.


/**
 * Analyse le `listeAbsences` d'une réponse `PagePresence` (onglet 19).
 *
 * `G` 13 = absence, `G` 14 = retard ; le même tableau porte aussi les
 * punitions (`G` 41), volontairement ignorées. Une absence a un début et une
 * fin (`dateDebut`, `dateFin`) ; un retard a une date et une durée en minutes
 * (`date`, `duree`).
 */
internal fun parseAttendance(response: JSONObject): List<PronoteAttendanceDto> =
    pronoteList(response, "listeAbsences").mapNotNull { item ->
        when (item.optInt("G", -1)) {
            13 -> {
                val start = parsePronoteDateTime(item.opt("dateDebut"))
                val end = parsePronoteDateTime(item.opt("dateFin"))
                val minutes = if (start != null && end != null) {
                    minutesBetween(start, end)
                } else {
                    parseHours(pronoteText(item, "NbrHeures"))
                }
                PronoteAttendanceDto(
                    id = item.optString("N").takeIf { it.isNotBlank() },
                    kind = "absence",
                    debut = start,
                    fin = end,
                    minutes = minutes,
                    justifie = item.optBoolean("justifie", false),
                    motif = pronoteReasons(item),
                )
            }

            14 -> PronoteAttendanceDto(
                id = item.optString("N").takeIf { it.isNotBlank() },
                kind = "delay",
                debut = parsePronoteDateTime(item.opt("date")),
                fin = null,
                minutes = item.optInt("duree", 0),
                justifie = item.optBoolean("justifie", false),
                motif = pronoteText(item, "justification")?.takeIf { it.isNotBlank() }
                    ?: pronoteReasons(item),
            )

            else -> null
        }
    }

// ------------------------------------------------ lecture tolérante

/** Liste Pronote : tableau direct ou objet `{ "V": [ … ] }`. */
internal fun pronoteList(parent: JSONObject, key: String): List<JSONObject> {
    val array = parent.optJSONArray(key)
        ?: parent.optJSONObject(key)?.optJSONArray("V")
        ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

/** Valeur d'une clé Pronote, `V` retiré quand il emballe la valeur. */
internal fun pronoteValue(parent: JSONObject, key: String): Any? =
    unwrapPronote(parent.opt(key))

/** Nombre d'une clé Pronote : nombre nu, chaîne « 15,5 » ou objet `{ "V": … }`. */
internal fun pronoteDouble(parent: JSONObject, key: String): Double? =
    when (val value = unwrapPronote(parent.opt(key))) {
        is Number -> value.toDouble().takeIf { it.isFinite() }
        is String -> value.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        else -> null
    }

/**
 * Décode `note.V` d'un devoir Pronote.
 *
 * Le format est `"15,5"` pour une note, `"15,5|0"` avec un suffixe de type,
 * ou `"|1"`…`"|8"` pour une annotation (absent, dispensé, non noté, inapte,
 * non rendu, absent compté 0, non rendu compté 0, félicitations).
 *
 * Rend `null` pour une annotation qui n'est pas une note : l'inscrire comme
 * un 0/20 faisait apparaître une fausse « dernière note » et pesait dans les
 * moyennes recalculées. Les annotations 6 et 7 (absence injustifiée, travail
 * non rendu) comptent comme un 0 dans la moyenne, exactement comme dans
 * Pronote ; les autres annotations ne comptent pas.
 */
internal fun parsePronoteGrade(raw: String): Double? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val points = text.substringBefore('|').trim().replace(',', '.').toDoubleOrNull()
    val kind = if (text.contains('|')) {
        text.substringAfter('|').substringBefore('|').trim().toIntOrNull() ?: 0
    } else {
        0
    }
    return when {
        kind == 6 || kind == 7 -> 0.0
        kind != 0 -> null
        // Une valeur non finie (« NaN », « Infinity ») ferait échouer
        // l'écriture du cache : ce n'est pas une note.
        else -> points?.takeIf { it.isFinite() }
    }
}

private fun unwrapPronote(value: Any?): Any? = when (value) {
    is JSONObject -> if (value.has("V")) unwrapPronote(value.opt("V")) else value
    is JSONArray -> value
    else -> value
}

/** Texte d'une clé Pronote (`{ "V": "…" }` ou `{ "V": { "L": "…" } }`). */
internal fun pronoteText(parent: JSONObject, key: String): String? =
    when (val value = unwrapPronote(parent.opt(key))) {
        is String -> value.trim().takeIf { it.isNotEmpty() }
        is JSONObject -> value.optString("L").trim().takeIf { it.isNotEmpty() }
        is Number -> value.toString()
        else -> null
    }

/** Objet d'une clé Pronote, `V` retiré. */
internal fun pronoteObject(parent: JSONObject, key: String): JSONObject? =
    unwrapPronote(parent.opt(key)) as? JSONObject

/** Motifs d'une absence ou d'un retard, dédoublonnés. */
private fun pronoteReasons(item: JSONObject): String? =
    pronoteList(item, "listeMotifs")
        .mapNotNull { motif -> motif.optString("L").takeIf { it.isNotBlank() } }
        .distinct()
        .joinToString(", ")
        .takeIf { it.isNotBlank() }

/**
 * Date Pronote -> ISO « yyyy-MM-dd ». Accepte le tableau `[y, m, d, …]`
 * (mois 1 à 12, la forme des réponses), `dd/MM/yyyy`, `yyyy-MM-dd` et un
 * date-heure dont on garde le jour.
 */
internal fun parsePronoteDate(value: Any?): String? = when (val raw = unwrapPronote(value)) {
    is JSONArray -> {
        val year = raw.optInt(0, 0)
        val month = raw.optInt(1, 0)
        val day = raw.optInt(2, 0)
        runCatching { java.time.LocalDate.of(year, month, day).toString() }.getOrNull()
    }

    is String -> {
        val text = raw.trim()
        val french = Regex("^(\\d{2})/(\\d{2})/(\\d{4})").find(text)
        when {
            french != null -> runCatching {
                java.time.LocalDate.of(
                    french.groupValues[3].toInt(),
                    french.groupValues[2].toInt(),
                    french.groupValues[1].toInt(),
                ).toString()
            }.getOrNull()

            text.length >= 10 -> runCatching {
                java.time.LocalDate.parse(text.take(10)).toString()
            }.getOrNull()

            else -> null
        }
    }

    else -> null
}

/**
 * Date-heure Pronote -> ISO « yyyy-MM-ddTHH:mm ». Même tolérance que
 * [parsePronoteDate], avec `dd/MM/yyyy HH:mm[:ss]` et l'ISO.
 */
internal fun parsePronoteDateTime(value: Any?): String? = when (val raw = unwrapPronote(value)) {
    is JSONArray -> {
        if (raw.length() < 3) {
            null
        } else {
            runCatching {
                java.time.LocalDateTime.of(
                    raw.optInt(0), raw.optInt(1), raw.optInt(2),
                    raw.optInt(3, 0), raw.optInt(4, 0),
                ).withSecond(0).toString()
            }.getOrNull()
        }
    }

    is String -> {
        val text = raw.trim()
        runCatching {
            java.time.LocalDateTime.parse(text.replace(' ', 'T').take(19)).withSecond(0).toString()
        }.getOrNull() ?: runCatching {
            java.time.LocalDateTime.parse(
                text,
                java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm[:ss]"),
            ).withSecond(0).toString()
        }.getOrNull()
    }

    else -> null
}

/** Durée en minutes entre deux dates ISO déjà normalisées. */
private fun minutesBetween(startIso: String, endIso: String): Int = runCatching {
    val start = java.time.LocalDateTime.parse(startIso)
    val end = java.time.LocalDateTime.parse(endIso)
    java.time.Duration.between(start, end).toMinutes().toInt().coerceAtLeast(0)
}.getOrDefault(0)

/** « 3h », « 3h30 », « 1,5 » (heures décimales) -> minutes. */
private fun parseHours(raw: String?): Int {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return 0
    val match = Regex("^(\\d+)\\s*[hH]\\s*(\\d{1,2})?").find(text)
    if (match != null) {
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val minutes = match.groupValues[2].toIntOrNull() ?: 0
        return hours * 60 + minutes
    }
    val decimal = text.replace(',', '.').toDoubleOrNull() ?: return 0
    return (decimal * 60).toInt()
}

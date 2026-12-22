package com.pronote.clay.notifications

/**
 * A notification produced by a sync, handed to the Activity which owns the
 * Context required to actually post it.
 *
 * [event] dit ce qui est annoncé (contenu d'une note, valeur et trimestre
 * d'une moyenne) : c'est lui que le refus de doublon compare, jamais le texte.
 *
 * [average] porte l'alerte de moyenne : sa valeur n'entre dans la mémoire des
 * annonces qu'après un envoi réel.
 */
data class PendingNotification(
    val title: String,
    val body: String,
    val event: String? = null,
    val average: AverageAlerts.AverageAlert? = null,
)

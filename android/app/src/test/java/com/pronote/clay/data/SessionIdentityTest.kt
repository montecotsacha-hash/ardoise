package com.pronote.clay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * La règle jeton/uuid, celle qui décidait si une session PRONOTE survivait à la
 * fermeture de l'application.
 *
 * Le défaut d'origine : après une connexion par mot de passe, le coffre gardait
 * l'ancien jeton tout en adoptant une identité d'appareil neuve. PRONOTE refuse
 * ce couple, donc chaque relance retombait sur un mot de passe — et les
 * tentatives s'empilaient jusqu'au blocage du compte.
 */
class SessionIdentityTest {

    /** Ce que le coffre contenait avant la reconnexion. */
    private val stored = SessionIdentity.stored("jeton-ancien", "uuid-1")

    @Test
    fun `un jeton tournant remplace l'ancien avec la meme identite`() {
        val next = stored.rotated("jeton-nouveau", "uuid-1")

        assertEquals("jeton-nouveau", next.token)
        assertEquals("uuid-1", next.deviceUuid)
    }

    @Test
    fun `un uuid neuf avec un jeton neuf adopte les deux`() {
        val next = stored.rotated("jeton-nouveau", "uuid-2")

        assertEquals("jeton-nouveau", next.token)
        assertEquals("uuid-2", next.deviceUuid)
    }

    @Test
    fun `un uuid neuf sans jeton ne garde pas l'ancien jeton`() {
        // Le cœur du correctif : ce couple-là était refusé à chaque relance.
        val next = stored.rotated(null, "uuid-2")

        assertNull(next.token)
        assertEquals("uuid-2", next.deviceUuid)
    }

    @Test
    fun `un jeton vide compte comme absent`() {
        val next = stored.rotated("   ", "uuid-2")

        assertNull(next.token)
        assertEquals("uuid-2", next.deviceUuid)
    }

    @Test
    fun `une connexion sans identite garde jeton et uuid`() {
        // Un connecteur qui n'annonce rien ne doit rien effacer.
        val next = stored.rotated(null, null)

        assertEquals("jeton-ancien", next.token)
        assertEquals("uuid-1", next.deviceUuid)
    }

    @Test
    fun `un jeton tournant sans identite garde le couple coherent`() {
        val next = stored.rotated("jeton-nouveau", null)

        assertEquals("jeton-nouveau", next.token)
        assertEquals("uuid-1", next.deviceUuid)
    }

    @Test
    fun `un coffre vide reste vide au lieu d'inventer une identite`() {
        val next = SessionIdentity.stored(null, null).rotated(null, null)

        assertNull(next.token)
        assertNull(next.deviceUuid)
    }

    @Test
    fun `une chaine blanche dans le coffre n'est pas une identite`() {
        val next = SessionIdentity.stored("  ", "").rotated(null, null)

        assertNull(next.token)
        assertNull(next.deviceUuid)
    }

    @Test
    fun `deux reconnexions de suite gardent le jeton frais`() {
        val first = stored.rotated("jeton-1", "uuid-1")
        val second = first.rotated("jeton-2", "uuid-1")

        assertEquals("jeton-2", second.token)
        assertEquals("uuid-1", second.deviceUuid)
    }
}

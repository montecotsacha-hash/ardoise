package com.pronote.clay.ui

import android.os.Looper
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.AppContainer
import com.pronote.clay.MainActivity
import com.pronote.clay.data.remote.FakePronoteDataSource
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Le choix du trimestre a quitté le haut de l'accueil.
 *
 * Les capsules prenaient une ligne entière au-dessus des blocs ; elles vivent
 * maintenant dans un menu ouvert par un appui sur la moyenne. Ce test suit le
 * geste réel : appuyer sur la carte, voir les périodes, en choisir une, et
 * vérifier que la moyenne affiche la période retenue.
 *
 * Même banc que les autres tests d'interface : Robolectric monte l'activité,
 * le connecteur de démonstration fournit trois trimestres et l'horloge est
 * pilotée à la main.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomePeriodMenuTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun takeManualControlOfTheClock() {
        composeRule.mainClock.autoAdvance = false
        advance(800)
    }

    /** Laisse le temps virtuel s'écouler (frames Compose + coroutines). */
    private fun advance(millis: Long = 1_800) {
        val step = millis / 12
        repeat(12) {
            composeRule.mainClock.advanceTimeBy(step)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
        }
        // L'instantané est écrit hors du fil principal (`commit()` sur le
        // dispatcher IO) : le temps simulé ne fait pas avancer ce thread-là.
        // On lui laisse donc un instant réel, en vidant la file principale à
        // chaque tour, avant de conclure quoi que ce soit.
        repeat(30) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        // Ce résultat arrive APRÈS le temps simulé : sans un dernier tour
        // d'horloge, l'écran resterait sur l'état précédent.
        repeat(12) {
            composeRule.mainClock.advanceTimeBy(step)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
        }
        composeRule.waitForIdle()
    }

    /** Se connecte avec le connecteur de démonstration. */
    private fun login() {
        advance()
        composeRule.onNodeWithText("Choisir mon établissement").performClick()
        advance()
        composeRule.onNodeWithText("Adresse Pronote")
            .performTextInput("https://demo.index-education.net/pronote/")
        composeRule.onNodeWithText("Fermer").performClick()
        advance()
        composeRule.onNodeWithText("Identifiant").performTextInput("eleve")
        composeRule.onNodeWithText("Mot de passe").performTextInput("demo123")
        composeRule.onNodeWithText("Se connecter").performClick()
        advance()
    }

    @Test
    fun `le selecteur de la courbe se choisit comme un onglet`() {
        login()

        composeRule.onNodeWithText("3 mois").performScrollTo().performClick()
        advance()

        composeRule.onNodeWithText("3 mois").assertIsSelected()
        composeRule.onNodeWithText("7 jours").assertIsNotSelected()
    }

    @Test
    fun `un appui sur la moyenne ouvre le menu et change la periode`() {
        login()

        // Les capsules ont disparu de l'accueil : la seule entrée est la carte.
        composeRule.onNodeWithContentDescription("Changer de période").performClick()
        advance()

        // Le menu liste les trimestres de l'établissement.
        composeRule.onNodeWithText("Trimestre").assertExists()
        composeRule.onNodeWithText("1er trimestre").assertExists()

        composeRule.onNodeWithText("2e trimestre").performClick()
        advance()

        // La moyenne porte la période choisie : l'appui a bien traversé le
        // ViewModel, et le menu s'est refermé.
        composeRule.onNodeWithText("2E TRIMESTRE").assertExists()
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun useDemoConnector() {
            AppContainer.debugConnector = FakePronoteDataSource()
        }
    }
}

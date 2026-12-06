package com.pronote.clay.ui

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.AppContainer
import com.pronote.clay.MainActivity
import com.pronote.clay.core.PronoteResult
import com.pronote.clay.data.remote.FakePronoteDataSource
import com.pronote.clay.data.remote.PronoteRawPayload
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
 * Un trimestre sans note ne doit pas emporter le sélecteur de période.
 *
 * La carte de moyenne disparaît quand il n'y a rien à afficher — elle était
 * aussi le seul bouton qui ouvrait le menu des périodes. L'utilisateur restait
 * donc prisonnier de son trimestre vide, sans autre issue que réinstaller.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeEmptyPeriodTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun takeManualControlOfTheClock() {
        composeRule.mainClock.autoAdvance = false
        advance(800)
    }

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
    fun `un trimestre vide garde l'acces au menu des periodes`() {
        login()

        composeRule.onNodeWithContentDescription("Changer de période").performClick()
        advance()
        composeRule.onNodeWithText("3e trimestre").performClick()
        advance()

        composeRule.onNodeWithText("Aucune note dans ce trimestre").assertExists()
        // Le seul chemin vers un autre trimestre survit à l'état vide.
        composeRule.onNodeWithContentDescription("Changer de période").performClick()
        advance()
        composeRule.onNodeWithText("1er trimestre").assertExists()
    }

    /** Connecteur de démonstration dont le 3e trimestre n'a encore aucune note. */
    private class EmptyLastPeriodConnector : FakePronoteDataSource() {
        override suspend fun fetchAll(
            token: String,
            schoolUrl: String,
            username: String,
            deviceUuid: String,
            periodId: String?,
        ): PronoteResult<PronoteRawPayload> {
            val result = super.fetchAll(token, schoolUrl, username, deviceUuid, periodId)
            if (periodId != "t3" || result !is PronoteResult.Success) return result
            return PronoteResult.Success(
                result.value.copy(
                    grades = emptyList(),
                    subjectAverages = emptyList(),
                    generalAverage = null,
                ),
            )
        }
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun useEmptyLastPeriodConnector() {
            AppContainer.debugConnector = EmptyLastPeriodConnector()
        }
    }
}

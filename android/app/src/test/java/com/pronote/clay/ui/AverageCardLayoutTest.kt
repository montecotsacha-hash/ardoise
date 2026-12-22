package com.pronote.clay.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.AverageSummary
import com.pronote.clay.ui.screens.AverageCard
import com.pronote.clay.ui.theme.AppTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * La carte de moyenne sur un écran étroit, avec la police système agrandie.
 *
 * Deux décimales ont allongé le grand nombre de deux caractères : sur 360 dp de
 * large, le chiffre à 56 sp débordait de la carte dès que la police passait à
 * 1,5×, et se dessinait par-dessus « /20 ». Ces tests rendent la vraie carte à
 * la largeur réelle (360 dp moins les marges, soit 320 dp), à 1×, 1,5× et 2×,
 * mesurent le nombre affiché et écrivent un PNG de chaque cas.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AverageCardLayoutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val outputDir: File
        get() = File(System.getProperty("user.dir"), "build/screenshots")

    private val summary = AverageSummary(
        value = 15.42,
        source = AverageSource.OFFICIAL,
        display = "15,42",
        delta = 0.12,
        deltaDisplay = "+0,12",
    )

    /** La carte telle qu'elle est posée : 360 dp d'écran moins 20 dp de marge. */
    private fun render(fontScale: Float) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AppTheme {
                val base = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(base.density, fontScale = fontScale),
                ) {
                    Box(
                        Modifier
                            .background(Color.White)
                            .width(360.dp)
                            .padding(horizontal = 20.dp),
                    ) {
                        AverageCard(
                            average = summary,
                            periodLabel = "2e trimestre",
                            onPeriodClick = {},
                        )
                    }
                }
            }
        }
        // Le compteur monte de 0 à 15,42 en 760 ms : sans cette avance, la
        // mesure porterait sur « 0,00 ».
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.waitForIdle()
    }

    @Test
    fun `le nombre affiche exactement la moyenne une fois l'animation finie`() {
        // 13,615 arrondit à 13,62 en Double ; passé par un Float, il donnerait
        // 13,61. La carte doit afficher la valeur exacte du modèle, pas le
        // résultat du compteur.
        val precise = AverageSummary(
            value = 13.615,
            source = AverageSource.OFFICIAL,
            display = com.pronote.clay.core.AverageCalculator.formatAverage(13.615),
            delta = null,
            deltaDisplay = null,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AppTheme {
                Box(Modifier.width(360.dp).padding(horizontal = 20.dp)) {
                    AverageCard(average = precise)
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("13,62", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("13,61", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `la carte n'affiche plus les capsules de source ni le simulateur`() {
        // Une moyenne calculée affichait auparavant « Moyenne calculée » et
        // « Et si… » : les deux capsules ont quitté la carte.
        val computed = summary.copy(
            source = AverageSource.CALCULATED,
            display = "15,42",
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AppTheme {
                Box(Modifier.width(360.dp).padding(horizontal = 20.dp)) {
                    AverageCard(average = computed)
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Moyenne calculée").assertDoesNotExist()
        composeRule.onNodeWithText("Moyenne officielle").assertDoesNotExist()
        composeRule.onNodeWithText("Et si…").assertDoesNotExist()
        composeRule.onNodeWithText("Note /20").assertDoesNotExist()
    }

    @Test
    fun `deux décimales tiennent à 1x sur 360 dp`() {
        render(fontScale = 1f)
        assertFits()
        capture("average-card-360dp-font100.png")
    }

    @Test
    fun `deux décimales tiennent à 1,5x sur 360 dp`() {
        render(fontScale = 1.5f)
        assertFits()
        capture("average-card-360dp-font150.png")
    }

    @Test
    fun `deux décimales tiennent à 2x sur 360 dp`() {
        render(fontScale = 2f)
        assertFits()
        capture("average-card-360dp-font200.png")
    }

    /**
     * Le nombre doit rester à l'intérieur de la carte (320 dp) et ne jamais
     * empiéter sur « /20 » : sa largeur est comparée à l'espace laissé par
     * l'unité et la pastille de variation.
     */
    private fun assertFits() {
        val number = composeRule.onNodeWithText("15,42", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val unit = composeRule.onAllNodesWithText("/20", substring = true, useUnmergedTree = true)
            .onFirst()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "le nombre (${number.left} → ${number.right}) sort de sa place",
            number.left.value >= 0f && number.right.value <= 320f,
        )
        assertTrue(
            "le nombre (${number.right}) recouvre l'unité (${unit.left})",
            number.right.value <= unit.left.value + 0.5f,
        )
        assertTrue(
            "le nombre dépasse la hauteur de la carte",
            (number.bottom.value - number.top.value) <= 130f,
        )
    }

    /**
     * Rend la carte et l'écrit sur disque : c'est la preuve visuelle qu'aucun
     * chiffre ne se superpose. `captureToImage()` passe par PixelCopy, absent
     * hors d'un vrai écran ; on dessine donc la vue dans un Bitmap.
     */
    private fun capture(name: String) {
        outputDir.mkdirs()
        composeRule.runOnUiThread {
            val root = composeRule.activity.window.decorView
            val width = root.width.takeIf { it > 0 } ?: 1_008
            val height = root.height.takeIf { it > 0 } ?: 2_520
            if (root.width == 0) {
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, width, height)
            }
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            FileOutputStream(File(outputDir, name)).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}

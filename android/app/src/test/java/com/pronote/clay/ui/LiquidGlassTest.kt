package com.pronote.clay.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.ui.components.LiquidGlassBackdrop
import com.pronote.clay.ui.theme.AppTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La barre « Liquid Glass » doit se composer et se dessiner sans planter,
 * y compris sur la JVM de test où le shader GPU n'existe pas (le repli flou ou
 * le voile teinté prend alors le relais).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiquidGlassTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Composable
    private fun GlassOverContent() {
        AppTheme {
            Box(Modifier.fillMaxSize().background(Color(0xFFF2ECFC))) {
                var origin by remember { mutableStateOf(Offset.Zero) }
                val backdrop = rememberGraphicsLayer()
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            backdrop.record { this@drawWithContent.drawContent() }
                            drawLayer(backdrop)
                        },
                ) {
                    Column(Modifier.fillMaxSize().padding(top = 80.dp)) {
                        repeat(12) { index ->
                            Text(
                                "Contenu qui passe derrière la barre $index",
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                fontSize = 24.sp,
                            )
                        }
                    }
                }
                LiquidGlassBackdrop(
                    backdrop = backdrop,
                    originInRoot = origin,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 32.dp)
                        .size(320.dp, 64.dp)
                        .onGloballyPositioned { origin = it.positionInRoot() },
                )
            }
        }
    }

    @Test
    fun `se compose et se dessine au-dessus du contenu`() {
        composeRule.setContent { GlassOverContent() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Contenu qui passe derrière la barre 0").assertExists()
    }
}

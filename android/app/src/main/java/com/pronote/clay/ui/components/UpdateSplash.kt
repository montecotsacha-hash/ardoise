package com.pronote.clay.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pronote.clay.ui.theme.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlin.math.PI
import kotlin.math.sin

/**
 * Logo d'Ardoise : la tuile violette de l'icône de l'application, avec son
 * halo clair et son escalier blanc. La couleur et les coins sont fixes (et
 * non pris dans le thème dynamique) pour rester identiques à l'icône.
 */
@Composable
fun ArdoiseLogo(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    depth: Dp = 14.dp,
    iconSize: Dp = 30.dp,
) {
    // Même rayon que `public/icon.svg` : 26 sur une planche de 108.
    val shape = RoundedCornerShape(size * 0.24f)
    Box(
        modifier = modifier
            .size(size)
            .clay(depth = depth, shape = shape, tint = Color(0xFF9B7BE0)),
        contentAlignment = Alignment.Center,
    ) {
        // Dessin exact de `public/icon.svg` et de l'icône Android : halo clair
        // et escalier plein de trois barres qui se touchent (33,5→74,5 en x,
        // 32→78 en y sur une planche de 108).
        Canvas(Modifier.matchParentSize()) {
            val s = this.size.width
            val u = s / 108f
            drawCircle(
                color = Color.White.copy(alpha = 0.18f),
                radius = 28f * u,
                center = Offset(s / 2f, s / 2f),
            )
            val originX = 33.5f * u
            val originY = 32f * u
            // (décalage x, haut y) de chaque barre, même largeur et même bas.
            val bars = listOf(
                Triple(0f, 28f, 18f),
                Triple(11.5f, 14f, 18f),
                Triple(23f, 0f, 18f),
            )
            bars.forEach { (dx, top, width) ->
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(originX + dx * u, originY + top * u),
                    size = Size(width * u, (46f - top) * u),
                    cornerRadius = CornerRadius(4.5f * u),
                )
            }
        }
    }
}

/**
 * Écran d'accueil affiché une seule fois, au premier lancement après une mise
 * à jour : le logo pousse, se redresse et respire, un reflet le traverse,
 * pendant que l'application recharge ses données derrière. Un toucher passe
 * l'animation ; « Réduire les animations » l'écourte et la fige.
 */
@Composable
fun UpdateSplashOverlay(
    versionLabel: String?,
    statusMessage: String = "Ardoise actualise tes données…",
    onFinished: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val entrance = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val fade = remember { Animatable(1f) }
    var finished by remember { mutableStateOf(false) }
    val finish = {
        if (!finished) {
            finished = true
            onFinished()
        }
    }

    LaunchedEffect(Unit) {
        if (reduceMotion) {
            delay(650)
            finish()
            return@LaunchedEffect
        }
        // Pousse avec un léger rebond, puis laisse le logo vivre un instant
        // avant de rendre la main à l'application actualisée.
        entrance.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = 340f),
        )
        delay(1450)
        fade.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        )
        finish()
    }

    val wave = rememberInfiniteTransition(label = "logo-maj")
    val phase by wave.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
    val sweep by wave.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "reflet",
    )
    val angle = phase * 2f * PI.toFloat()
    val shape = RoundedCornerShape(96.dp * 0.24f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                scope.launch { fade.snapTo(0f) }
                finish()
            }
            .graphicsLayer { alpha = fade.value },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                // Halo doux qui respire derrière le logo.
                Box(
                    Modifier
                        .size(136.dp)
                        .graphicsLayer {
                            val e = entrance.value
                            val pulse = if (reduceMotion) 1f else 0.90f + 0.10f * sin(angle)
                            scaleX = e * pulse
                            scaleY = e * pulse
                            alpha = (0.16f * e).coerceIn(0f, 1f)
                        }
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
                // La couche animée déborde de la tuile pour que son ombre
                // d'argile ne soit pas coupée par la transformation.
                Box(
                    Modifier
                        .size(140.dp)
                        .graphicsLayer {
                            val e = entrance.value
                            scaleX = 0.55f + 0.45f * e
                            scaleY = 0.55f + 0.45f * e
                            rotationZ = (1f - e) * -14f +
                                if (reduceMotion) 0f else sin(angle) * 2.5f
                            translationY =
                                if (reduceMotion) 0f else sin(angle + 0.7f) * 4.dp.toPx()
                            alpha = e.coerceIn(0f, 1f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ArdoiseLogo(
                        size = 96.dp,
                        depth = 18.dp,
                        iconSize = 46.dp,
                    )
                    // Reflet qui balaie la tuile, borné à sa forme.
                    if (!reduceMotion) {
                        Box(
                            Modifier
                                .size(96.dp)
                                .clip(shape),
                        ) {
                            Canvas(Modifier.matchParentSize()) {
                                val w = size.width
                                val cx = -w * 0.8f + sweep * (w * 2.6f)
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0f),
                                            Color.White.copy(alpha = 0.34f),
                                            Color.White.copy(alpha = 0f),
                                        ),
                                        start = Offset(cx - w * 0.35f, 0f),
                                        end = Offset(cx + w * 0.35f, size.height),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(26.dp))
            Text(
                "Ardoise",
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (versionLabel.isNullOrBlank()) {
                    "Mise à jour installée"
                } else {
                    "Version $versionLabel installée"
                },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Introduction de lancement : le logo apparaît en fondu, puis sort par le bas
 * de l'écran avec un ressort souple. [onReveal] est appelé au moment où la
 * descente commence : l'accueil se monte derrière et ses blocs (moyenne,
 * courbe, notes) se déploient pendant que le logo s'éloigne.
 */
@Composable
fun LaunchIntroOverlay(
    onReveal: () -> Unit,
    onFinished: () -> Unit,
) {
    val fade = remember { Animatable(0f) }
    val scale = remember { Animatable(0.78f) }
    val drop = remember { Animatable(0f) }
    val screenH = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }

    LaunchedEffect(Unit) {
        coroutineScope {
            launch {
                fade.animateTo(1f, tween(durationMillis = 190, easing = FastOutSlowInEasing))
            }
            scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 420f))
        }
        // Laisse le logo bien se voir, puis le fait descendre lentement hors
        // de l'écran : les widgets de l'accueil se déploient derrière lui.
        delay(220)
        onReveal()
        drop.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.66f, stiffness = 105f),
        )
        onFinished()
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val d = drop.value
                    // Reste opaque pendant presque toute la descente ; ne
                    // s'estompe qu'une fois arrivé au bord bas de l'écran.
                    val fadeOut = 1f - ((d - 0.76f) / 0.16f).coerceIn(0f, 1f)
                    alpha = (fade.value * fadeOut).coerceIn(0f, 1f)
                    val s = scale.value * (1f + 0.05f * d)
                    scaleX = s
                    scaleY = s
                    translationY = d * (screenH / 2f + 130.dp.toPx())
                },
        ) {
            ArdoiseLogo(size = 104.dp, depth = 18.dp, iconSize = 50.dp)
        }
    }
}

package com.pronote.clay.ui.components

import android.graphics.RenderEffect as PlatformRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pronote.clay.ui.theme.luminanceIsDark
import kotlin.math.ceil

/**
 * Shader AGSL de la barre « Liquid Glass ».
 *
 * Reprend le modèle mesuré du verre d'iOS 26 :
 *  - le corps est un verre dépoli à deux échelles (flou fin qui garde la forme
 *    du contenu, plus un flou large qui n'en garde que la couleur) ;
 *  - la lentille ne travaille que dans une bande au bord (0,6 du rayon de la
 *    pilule) : l'échantillon est tiré vers l'intérieur, fort au bord puis
 *    décroissant jusqu'à zéro — le centre reste plat et net ;
 *  - la teinte suit des courbes de tons inspirées des mesures d'iOS : en clair
 *    le verre éclaircit (≈ 132 + 0,476 × niveau), en sombre il relève le noir
 *    et comprime le blanc (≈ 32 + 0,6 × niveau), en gardant la couleur du fond,
 *    avec une plage légèrement resserrée pour garder les libellés lisibles ;
 *  - le bord est éclairé par une arête additive qui s'éteint en quelques
 *    pixels (deux lobes à +45° et −135°), sans contour blanc dur ni
 *    dispersion arc-en-ciel.
 */
internal const val LiquidGlassAgsL = """
uniform shader content;
uniform float2 size;
uniform float2 offset;
uniform float3 tint;
uniform float tintAmount;
uniform float dark;
uniform float refraction;

// La couche est plus grande que la pilule de [offset] pixels de chaque côté :
// les flous peuvent ainsi échantillonner hors de la pilule sans lire le vide.
float4 sampleAt(float2 p) {
    return float4(content.eval(p + offset));
}

// Noyau de flou à 9 points (centre, croix, diagonales), pondéré par l'appelant.
float4 blur9(float2 p, float radius, float center, float axis, float diag) {
    float d = radius * 0.7071;
    float4 acc = sampleAt(p) * center;
    acc += (sampleAt(p + float2(radius, 0.0)) + sampleAt(p - float2(radius, 0.0)) +
            sampleAt(p + float2(0.0, radius)) + sampleAt(p - float2(0.0, radius))) * axis;
    acc += (sampleAt(p + float2(d, d)) + sampleAt(p + float2(-d, d)) +
            sampleAt(p + float2(d, -d)) + sampleAt(p + float2(-d, -d))) * diag;
    return acc;
}

half4 main(float2 coord) {
    float2 local = coord - offset;
    float h = size.y;
    float r = h * 0.5;
    float cx = clamp(local.x, r, max(r, size.x - r));
    float2 nearest = float2(cx, r);
    float2 delta = local - nearest;
    float dist = length(delta);
    float2 normal = dist > 0.0001 ? delta / dist : float2(0.0);
    float depth = max(r - dist, 0.0);

    // Bande de lentille : 0,6 du rayon de courbure, plafonnée à mi-hauteur.
    float band = min(r * 0.60, h * 0.30);
    float u = 1.0 - clamp(depth / band, 0.0, 1.0);
    float fall = u * u;
    // Décalage vers l'intérieur de la pilule : maximum au bord, nul au centre.
    float dip = band * refraction * fall;
    float2 base = local - normal * dip;

    // Verre dépoli : flou fin (forme) + flou large (couleur), mélangés.
    float4 fine = blur9(base, h * 0.085, 0.24, 0.12, 0.07);
    float4 wide = blur9(base, h * 0.22, 0.20, 0.11, 0.09);
    float3 col = mix(fine.rgb, wide.rgb, 0.52);

    // La couleur du fond est conservée, un peu ravivée en sombre.
    float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
    float sat = mix(1.04, 1.16, dark);
    col = float3(luma) + (col - float3(luma)) * sat;

    // Légère teinte du thème.
    col = mix(col, tint, tintAmount);

    // Courbes de tons inspirées des mesures d'iOS (clair 132 + 0,476 × niveau,
    // sombre 32 + 0,6 × niveau), resserrées pour garder les libellés lisibles.
    float3 lightTone = 0.54 + 0.44 * col;
    float3 darkTone = 0.125 + 0.50 * col;
    float3 toned = mix(lightTone, darkTone, dark);

    // Arête de verre additive : deux lobes (haut-gauche, bas-droite) qui
    // s'éteignent dans les premiers pixels du bord et s'effacent sur un fond
    // déjà clair, comme le verre clair d'iOS.
    float rimFall = exp(-depth / (h * 0.055));
    float face1 = max(dot(normal, normalize(float2(-0.62, -0.78))), 0.0);
    float face2 = max(dot(normal, normalize(float2(0.62, 0.78))), 0.0);
    float rim = rimFall * (pow(face1, 4.0) + pow(face2, 4.0) * 0.45);
    float bodyLuma = dot(toned, float3(0.2126, 0.7152, 0.0722));
    float rimAmount = rim * (1.0 - 0.55 * bodyLuma) * mix(0.42, 0.85, dark);
    toned += float3(rimAmount);

    // Reflet spéculaire doux sur le haut du galbe uniquement.
    float3 normal3 = normalize(float3(normal.x * 0.6, normal.y * 0.6, 0.8));
    float spec = pow(max(dot(normal3, normalize(float3(-0.35, -0.55, 0.76))), 0.0), 24.0);
    toned += float3(spec * rimFall * mix(0.08, 0.18, dark));

    return half4(clamp(toned, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0)), 1.0);
}
"""

/** Effet GPU prêt à poser, avec la marge de pixels autour de la pilule. */
private class LiquidGlassEffect(val effect: RenderEffect, val padding: Int)

/**
 * Effet de réfraction pour une pilule de [size] pixels, ou null si Android
 * n'expose pas les shaders GPU (avant Android 13) ou si le shader échoue.
 *
 * La couche de rendu déborde de [LiquidGlassEffect.padding] pixels : le flou
 * large lit ainsi le vrai contenu au-delà du bord de la pilule (le bord de
 * l'écran reste la seule limite), sans bande sombre sur le pourtour.
 */
private fun liquidGlassEffect(size: IntSize, tint: Color, dark: Boolean): LiquidGlassEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    if (size.width <= 0 || size.height <= 0) return null
    val padding = ceil(size.height * 0.26f).toInt().coerceAtLeast(1)
    return runCatching {
        val shader = RuntimeShader(LiquidGlassAgsL)
        shader.setFloatUniform("size", size.width.toFloat(), size.height.toFloat())
        shader.setFloatUniform("offset", padding.toFloat(), padding.toFloat())
        shader.setFloatUniform("tint", tint.red, tint.green, tint.blue)
        shader.setFloatUniform("tintAmount", if (dark) 0.14f else 0.10f)
        shader.setFloatUniform("dark", if (dark) 1f else 0f)
        shader.setFloatUniform("refraction", 0.40f)
        val effect = PlatformRenderEffect.createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
        LiquidGlassEffect(effect, padding)
    }.getOrNull()
}

private fun blurFallback(radiusPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return runCatching {
        PlatformRenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
    }.getOrNull()
}

/**
 * Fond « Liquid Glass » d'une pilule : redessine le contenu enregistré dans
 * [backdrop] à travers une lentille déformante, avec repli en flou (Android 12)
 * ou voile translucide (avant Android 12) quand la réfraction n'existe pas.
 *
 * [originInRoot] est la position de la pilule dans la racine Compose, donc
 * l'endroit exact où découper [backdrop] pour que le verre montre ce qui est
 * réellement dessous lui, y compris pendant le défilement.
 */
@Composable
internal fun LiquidGlassBackdrop(
    backdrop: GraphicsLayer,
    originInRoot: Offset,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminanceIsDark()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val tint = scheme.surfaceContainerHigh
    val effect = remember(size, tint, dark) {
        liquidGlassEffect(size, tint, dark)
    }
    val density = LocalDensity.current
    val fallback = remember(density) {
        blurFallback(with(density) { 16.dp.toPx() })
    }
    val activeEffect = effect?.effect ?: fallback

    Box(
        modifier = modifier
            .onSizeChanged { size = it }
            .clip(CircleShape),
    ) {
        if (effect != null) {
            // La couche déborde de `padding` pixels autour de la pilule : son
            // contenu est le morceau de [backdrop] qui se trouve derrière elle,
            // plus la marge nécessaire aux flous et à la lentille. Le
            // RenderEffect (shader AGSL) déforme ensuite ce contenu, et le
            // clip de la pilule masque le débordement.
            val pad = effect.padding
            Box(
                Modifier
                    .matchParentSize()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(
                            Constraints.fixed(
                                constraints.maxWidth + pad * 2,
                                constraints.maxHeight + pad * 2,
                            ),
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(-pad, -pad)
                        }
                    }
                    .graphicsLayer {
                        clip = true
                        renderEffect = effect.effect
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    translate(
                        left = pad - originInRoot.x,
                        top = pad - originInRoot.y,
                    ) {
                        drawLayer(backdrop)
                    }
                }
            }
        }

        if (effect == null) {
            // Sans réfraction (Android 12 et avant, ou shader indisponible) :
            // un voile teinté garde la barre lisible.
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        tint.copy(
                            alpha = when {
                                activeEffect == null -> 0.90f
                                dark -> 0.55f
                                else -> 0.58f
                            },
                        ),
                    ),
            )
        }

    }
}

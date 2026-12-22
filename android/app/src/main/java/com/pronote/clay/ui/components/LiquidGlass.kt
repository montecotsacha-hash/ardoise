package com.pronote.clay.ui.components

import android.graphics.RenderEffect as PlatformRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pronote.clay.ui.theme.luminanceIsDark

/**
 * Shader AGSL de la barre « Liquid Glass ».
 *
 * Ce n'est pas un simple flou : chaque pixel de la pilule échantillonne le
 * contenu situé derrière elle, décalé vers l'intérieur de la lentille. Le
 * décalage est fort sur presque toute la pilule (bord arrondi et extrémités)
 * et s'annule au centre : le contenu paraît fortement grossi et plié à travers
 * une épaisse lentille bombée. Trois échantillons flous décalés (rouge, vert, bleu)
 * ajoutent une légère dispersion chromatique, comme sur du vrai verre, et un
 * reflet spéculaire directionnel donne le relief 3D.
 */
internal const val LiquidGlassAgsL = """
uniform shader content;
uniform float2 size;
uniform float3 tint;
uniform float tintAmount;
uniform float refraction;
uniform float dispersion;

half4 blurred(float2 p, float radius) {
    // Croix à 5 points : assez doux pour le verre, deux fois moins coûteux
    // qu'un noyau 9 points répété sur les trois canaux.
    half4 acc = content.eval(p) * 0.40;
    acc += content.eval(p + float2(radius, 0.0)) * 0.15;
    acc += content.eval(p - float2(radius, 0.0)) * 0.15;
    acc += content.eval(p + float2(0.0, radius)) * 0.15;
    acc += content.eval(p - float2(0.0, radius)) * 0.15;
    return acc;
}

half4 main(float2 coord) {
    float h = size.y;
    float w = size.x;
    float r = h * 0.5;
    float cx = clamp(coord.x, r, w - r);
    float2 nearest = float2(cx, r);
    float2 delta = coord - nearest;
    float dist = length(delta);
    float2 normal = dist > 0.0001 ? delta / dist : float2(0.0);
    float depth = max(r - dist, 0.0);
    float t = 1.0 - clamp(depth / (r * 0.98), 0.0, 1.0);
    // Courbe large : presque toute la pilule déforme, pas seulement le bord.
    float lens = pow(t, 1.35);

    // Lentille : décale l'échantillon vers le centre, fort sur les bords et
    // les extrémités ; le pli est borné pour ne pas inverser l'image.
    float dip = min(h * refraction * lens, dist * 0.95);
    float2 base = coord - normal * dip;
    float blurRadius = h * 0.022;
    float spread = dip * dispersion;
    half4 mid = blurred(base, blurRadius);
    half4 red = blurred(base + normal * spread, blurRadius);
    half4 blue = blurred(base - normal * spread, blurRadius);
    half3 col = half3(red.r, mid.g, blue.b);

    // Le verre ravive légèrement ce qu'il couvre.
    half luma = dot(col, half3(0.2126, 0.7152, 0.0722));
    col = mix(half3(luma, luma, luma), col, 1.22);

    // Teinte du thème : les libellés restent lisibles sur tout contenu.
    col = mix(col, half3(tint.r, tint.g, tint.b), half(tintAmount));

    // Relief 3D : normale de la lentille, reflet en haut à gauche, ombre en bas.
    float slope = lens * 2.4;
    float3 normal3 = normalize(float3(normal.x * slope, normal.y * slope, 1.0));
    float3 lightDir = normalize(float3(-0.42, -0.62, 0.66));
    float diffuse = max(dot(normal3, lightDir), 0.0);
    float specular = pow(diffuse, 24.0) * lens;
    float shade = lens * max(dot(normal, float2(0.42, 0.62)), 0.0);
    col += half3(specular * 0.65, specular * 0.65, specular * 0.65);
    col *= half(1.0 - 0.14 * shade);
    float rim = t * t * t * max(dot(normal, float2(-0.42, -0.62)), 0.0);
    col += half3(rim * 0.24, rim * 0.24, rim * 0.24);

    return half4(clamp(col, half3(0.0, 0.0, 0.0), half3(1.0, 1.0, 1.0)), 1.0);
}
"""

/**
 * Effet de réfraction pour une pilule de [size] pixels, ou null si Android
 * n'expose pas les shaders GPU (avant Android 13) ou si le shader échoue.
 */
private fun liquidGlassEffect(size: IntSize, tint: Color, dark: Boolean): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    if (size.width <= 0 || size.height <= 0) return null
    return runCatching {
        val shader = RuntimeShader(LiquidGlassAgsL)
        shader.setFloatUniform("size", size.width.toFloat(), size.height.toFloat())
        shader.setFloatUniform("tint", tint.red, tint.green, tint.blue)
        shader.setFloatUniform("tintAmount", if (dark) 0.24f else 0.18f)
        shader.setFloatUniform("refraction", 0.62f)
        shader.setFloatUniform("dispersion", 0.18f)
        PlatformRenderEffect.createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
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
    shape: Shape = CircleShape,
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
        blurFallback(with(density) { 10.dp.toPx() })
    }
    val activeEffect = effect ?: fallback

    Box(modifier = modifier.onSizeChanged { size = it }) {
        if (activeEffect != null) {
            // La couche est de la taille de la pilule ; son contenu est le
            // morceau de [backdrop] qui se trouve juste derrière elle. Le
            // RenderEffect (shader AGSL) déforme ensuite ce contenu.
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        clip = true
                        renderEffect = activeEffect
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    translate(left = -originInRoot.x, top = -originInRoot.y) {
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
                                dark -> 0.45f
                                else -> 0.40f
                            },
                        ),
                    ),
            )
        }

        // Arête de verre : liseré clair en haut, plus discret en bas.
        Box(
            Modifier
                .matchParentSize()
                .clip(shape)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (dark) 0.38f else 0.85f),
                        0.45f to Color.White.copy(alpha = 0.08f),
                        1f to Color.White.copy(alpha = if (dark) 0.16f else 0.28f),
                    ),
                    shape = shape,
                ),
        )
    }
}

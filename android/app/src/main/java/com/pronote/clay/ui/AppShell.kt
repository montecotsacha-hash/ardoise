package com.pronote.clay.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pronote.clay.data.remote.UpdateStatus
import com.pronote.clay.ui.components.LiquidGlassBackdrop
import com.pronote.clay.ui.components.UpdateAvailableDialog
import com.pronote.clay.ui.screens.HomeScreen
import com.pronote.clay.ui.screens.SettingsScreen
import com.pronote.clay.ui.screens.TimetableScreen
import com.pronote.clay.ui.theme.AmbientBackdrop
import com.pronote.clay.ui.theme.LocalReduceMotion
import com.pronote.clay.ui.viewmodel.HomeViewModel
import com.pronote.clay.ui.viewmodel.TimetableViewModel
import kotlinx.coroutines.delay

/**
 * Les trois sections de l'app.
 *
 * Les libellés sont courts à dessein : trois onglets doivent tenir sur une
 * barre de 360 dp sans tronquer « Emploi du temps ». L'écran, lui, garde son
 * titre complet.
 *
 * Navigation is a single floating bottom bar, like the system's own: one plane
 * of glass over the content, no drawer, nothing hidden behind a hamburger.
 */
enum class AppSection(val label: String, val icon: ImageVector) {
    Dashboard("Accueil", Icons.Rounded.Home),
    Timetable("Cours", Icons.Rounded.CalendarMonth),
    Settings("Réglages", Icons.Rounded.Settings),
}

/**
 * AppShell — the authenticated surface: the current section and the floating
 * navigation bar. It owns the only navigation state of the app, so a screen can
 * never be drawn under another one.
 */
@Composable
fun AppShell(viewModel: HomeViewModel) {
    val reduceMotion = LocalReduceMotion.current
    val preferences by viewModel.preferences.collectAsState()
    // Le flou et la réfraction demandent Android 12 (RenderEffect) ; le réglage
    // n'est de toute façon proposé qu'à partir de cette version.
    val liquidGlass = preferences.liquidGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var section by rememberSaveable { mutableStateOf(AppSection.Dashboard) }

    // Retour système : depuis une autre section, il ramène à l'accueil au lieu
    // de quitter l'application.
    BackHandler(enabled = section != AppSection.Dashboard) {
        section = AppSection.Dashboard
    }

    // Le contenu est enregistré dans une couche pour que la barre de navigation
    // puisse le relire à travers son verre. Sans le réglage, aucune couche
    // n'est créée ni redessinée.
    val backdrop = rememberGraphicsLayer()
    val captureBackdrop = liquidGlass

    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (captureBackdrop) {
                        Modifier.drawWithContent {
                            backdrop.record {
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(backdrop)
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            // Le verre a besoin d'un fond opaque pour réfracter quelque chose
            // même sous une zone vide de l'écran.
            if (captureBackdrop) AmbientBackdrop()
            AnimatedContent(
            targetState = section,
            transitionSpec = {
                // Accessibilité : un changement de section devient instantané.
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val forward = targetState.ordinal >= initialState.ordinal
                    (
                        slideInHorizontally(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        ) { if (forward) it / 10 else -it / 10 } +
                            fadeIn(spring(stiffness = Spring.StiffnessMediumLow))
                        ) togetherWith (
                        slideOutHorizontally(tween(180)) { if (forward) -it / 14 else it / 14 } +
                            fadeOut(tween(140))
                        )
                }
            },
            label = "section",
            modifier = Modifier.fillMaxSize(),
        ) { target ->
            when (target) {
                AppSection.Dashboard -> HomeScreen(viewModel = viewModel)

                AppSection.Timetable -> {
                    // Activity-scoped on purpose: swiping between days and weeks
                    // never refetches after the first load. Fully qualified
                    // because the `viewModel` parameter shadows the factory.
                    val timetableViewModel: TimetableViewModel =
                        androidx.lifecycle.viewmodel.compose.viewModel {
                            TimetableViewModel(viewModel.container)
                        }
                    TimetableScreen(
                        viewModel = timetableViewModel,
                        onBack = { section = AppSection.Dashboard },
                    )
                }

                AppSection.Settings -> SettingsScreen(
                    viewModel = viewModel,
                    onBack = { section = AppSection.Dashboard },
                )
            }
            }
        }

        FloatingNavBar(
            section = section,
            onSelect = { section = it },
            liquidGlass = liquidGlass,
            backdrop = if (captureBackdrop) backdrop else null,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // La proposition de mise à jour, au-dessus de la section courante : elle
        // ne disparaît pas en changeant d'écran. Le téléchargement se fait dans
        // l'app, puis l'installateur Android s'ouvre sur l'APK.
        val updateStatus by viewModel.updateStatus.collectAsState()
        val currentUpdate = updateStatus
        if (currentUpdate is UpdateStatus.Available && currentUpdate.promptVisible) {
            UpdateAvailableDialog(
                info = currentUpdate.info,
                onDismiss = { viewModel.dismissUpdate() },
            )
        }
    }
}

/** Hauteur intérieure de la barre, partagée par la pastille et les onglets. */
private val NavBarHeight = 52.dp

/**
 * Barre de navigation flottante : une seule pilule sur le contenu.
 *
 * La pastille de sélection **glisse** d'un onglet à l'autre (ressort), l'icône
 * choisie rebondit légèrement et son libellé s'ouvre en largeur au lieu
 * d'apparaître d'un coup. C'est le mouvement qui guide l'œil, pas la couleur.
 */
@Composable
private fun FloatingNavBar(
    section: AppSection,
    onSelect: (AppSection) -> Unit,
    liquidGlass: Boolean,
    backdrop: GraphicsLayer?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val tabs = AppSection.entries
    var pillOrigin by remember { mutableStateOf(Offset.Zero) }

    // À l'ouverture de l'application, la barre monte du bas de l'écran et se
    // pose à sa place avec un ressort qui rebondit.
    val navEnter = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            delay(240)
            navEnter.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 125f))
        }
    }

    // Position animée de la pastille, en unités d'onglet.
    val selection by animateFloatAsState(
        targetValue = section.ordinal.toFloat(),
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "nav-selection",
    )
    // La barre se compresse d'un cheveu pendant le déplacement, puis revient.
    val barScale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
        label = "nav-bar-scale",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .graphicsLayer {
                val e = navEnter.value
                translationY = (1f - e) * 180.dp.toPx()
                alpha = e.coerceIn(0f, 1f)
            },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                // 52 dp d'onglets + 6 dp de marge intérieure en haut et en bas.
                .height(NavBarHeight + 12.dp)
                .graphicsLayer {
                    scaleX = barScale
                    scaleY = barScale
                }
                .onGloballyPositioned { pillOrigin = it.positionInRoot() }
                // Ombre douce et discrète, comme le verre d'iOS : le verre
                // se détache par sa lumière (arête, teinte), pas par un halo.
                .shadow(
                    elevation = 10.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.18f),
                )
                .clip(CircleShape),
        ) {
            if (liquidGlass && backdrop != null) {
                // Verre liquide : le contenu enregistré sous la barre est relu
                // à travers la lentille AGSL (ou flouté sur Android 12).
                LiquidGlassBackdrop(
                    backdrop = backdrop,
                    originInRoot = pillOrigin,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Box(Modifier.matchParentSize().background(scheme.surfaceContainerHigh))
            }

            val tabWidth = (maxWidth - 12.dp) / tabs.size
            Box(Modifier.fillMaxSize().padding(6.dp)) {
                // Pastille unique, peinte SOUS les onglets : elle glisse latéralement.
                Box(
                    Modifier
                        .offset(x = tabWidth * selection)
                        .width(tabWidth)
                        .height(NavBarHeight)
                        .clip(CircleShape)
                        .background(scheme.primary),
                )

                Row(
                    Modifier.fillMaxWidth().height(NavBarHeight),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { item ->
                        NavTab(
                            item = item,
                            selected = item == section,
                            onClick = { onSelect(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun NavTab(
    item: AppSection,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val content by animateColorAsState(
        targetValue = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
        animationSpec = tween(220),
        label = "nav-content",
    )
    // Rebond de l'icône : un peu plus marqué que la pastille, pour la vie.
    val iconScale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.86f
            selected -> 1.1f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "nav-icon-scale",
    )
    val iconLift by animateFloatAsState(
        targetValue = if (selected) -1.5f else 0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
        label = "nav-icon-lift",
    )

    Row(
        modifier = modifier
            .height(NavBarHeight)
            .clip(CircleShape)
            // `selectable` porte l'état « onglet actif » que TalkBack annonce.
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            item.icon,
            // Le libellé visible porte déjà le nom de l'onglet sélectionné.
            contentDescription = if (selected) null else item.label,
            modifier = Modifier
                .size(21.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                    translationY = iconLift
                },
            tint = content,
        )
        // Le libellé reste : une icône seule rend la navigation devinette. Il
        // s'ouvre en largeur (et non en fondu seul) pour accompagner la pastille.
        // Les quatre libellés courts tiennent sur une seule ligne.
        AnimatedVisibility(
            visible = selected,
            enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(180, delayMillis = 40)) +
                expandHorizontally(
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
                    expandFrom = Alignment.Start,
                ),
            exit = if (reduceMotion) {
                ExitTransition.None
            } else {
                fadeOut(tween(90)) + shrinkHorizontally(tween(120), shrinkTowards = Alignment.Start)
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(8.dp))
                Text(
                    item.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
                    maxLines = 1,
                )
            }
        }
    }
}

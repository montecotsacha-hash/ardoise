package com.pronote.clay.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pronote.clay.notifications.LocalNotifications
import com.pronote.clay.ui.components.ArdoiseLogo
import com.pronote.clay.ui.components.LaunchIntroOverlay
import com.pronote.clay.ui.components.UpdateSplashOverlay
import com.pronote.clay.ui.screens.LoginScreen
import com.pronote.clay.ui.theme.AmbientBackdrop
import com.pronote.clay.ui.theme.AppTheme
import com.pronote.clay.ui.theme.systemAnimationsDisabled
import com.pronote.clay.ui.viewmodel.HomeEvent
import com.pronote.clay.ui.viewmodel.HomeUiState
import com.pronote.clay.ui.viewmodel.HomeViewModel

/**
 * AppRoot — the top of the Compose tree.
 *
 * Collects the ViewModel state, posts local notifications produced by syncs and
 * routes between Loading / Login / Home. The theme follows the user
 * preferences (dark theme + Material You opt-in).
 */
@Composable
fun AppRoot(viewModel: HomeViewModel) {
    val state by viewModel.state.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val event by viewModel.events.collectAsState()
    val context = LocalContext.current
    val animationsOff = preferences.reduceMotion || systemAnimationsDisabled(context)

    // Premier lancement d'une version qui vient d'être installée : le logo
    // s'anime pendant que l'application se recharge. On mémorise aussitôt la
    // version vue pour ne le montrer qu'une fois (et jamais sur une première
    // installation, où il n'y a pas de « nouvelle » version à fêter).
    // `rememberSaveable` garde l'écran affiché si l'appareil tourne pendant
    // l'animation.
    var updateSplash by rememberSaveable { mutableStateOf(false) }
    var splashChecked by rememberSaveable { mutableStateOf(false) }
    // Introduction de lancement : logo en fondu puis sortie par le bas ;
    // l'accueil ne se monte qu'au début de la descente pour que ses blocs
    // (moyenne, courbe, notes) s'animent pendant que le logo s'éloigne.
    var introDone by rememberSaveable { mutableStateOf(false) }
    var introRevealReady by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val store = viewModel.container.preferences
        val current = viewModel.container.installedVersionCode
        val lastSeen = store.lastSeenVersionCode()
        if (lastSeen > 0 && current > lastSeen) updateSplash = true
        store.markVersionSeen(current)
        splashChecked = true
    }
    val showIntro = splashChecked && !updateSplash && !introDone && !animationsOff
    val introGated = showIntro && !introRevealReady
    val hasContent = state is HomeUiState.Success ||
        state is HomeUiState.Offline ||
        state is HomeUiState.SyncIssue ||
        (state as? HomeUiState.Error)?.snapshot != null
    val splashMessage = if (hasContent) {
        "Ardoise actualise tes données…"
    } else {
        "Ardoise démarre…"
    }

    LaunchedEffect(event) {
        when (val current = event) {
            is HomeEvent.Notify -> {
                val posted = LocalNotifications.notify(
                    context,
                    current.notification.title,
                    current.notification.body,
                    event = current.notification.event,
                )
                // La valeur d'une moyenne n'est retenue qu'après un envoi vrai.
                if (posted) current.notification.average?.let { viewModel.confirmAverageAlert(it) }
                viewModel.consumeEvent()
            }
            is HomeEvent.Message -> {
                Toast.makeText(context, current.text, Toast.LENGTH_LONG).show()
                viewModel.consumeEvent()
            }
            null -> Unit
        }
    }

    AppTheme(
        darkTheme = preferences.darkTheme,
        dynamicColor = preferences.dynamicColor,
        // Le choix de l'app suffit, mais couper les animations dans Android
        // doit aussi les couper ici : c'est le même besoin d'accessibilité.
        reduceMotion = animationsOff,
    ) {
        // The ambient field is the canvas of the whole design system: every
        // screen draws its translucent chrome on top of it.
        Box(modifier = Modifier.fillMaxSize()) {
            AmbientBackdrop()
            // Le fond ambient remplace le Surface opaque, mais c'est lui qui
            // fournissait la couleur de texte par défaut : sans ce Surface
            // transparent, les titres non coloriés passaient en noir en thème
            // sombre.
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = androidx.compose.ui.graphics.Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) {
            when (val current = state) {
                HomeUiState.Loading -> FullScreenLoader()
                HomeUiState.Unauthenticated ->
                    LoginScreen(viewModel = viewModel)
                is HomeUiState.Error ->
                    if (current.snapshot == null) {
                        // A failed login has no local data to show: back to the form.
                        LoginScreen(viewModel = viewModel)
                    } else if (!introGated) {
                        AppShell(viewModel)
                    }
                is HomeUiState.Success -> if (!introGated) AppShell(viewModel)
                is HomeUiState.Offline -> if (!introGated) AppShell(viewModel)
                is HomeUiState.SyncIssue -> if (!introGated) AppShell(viewModel)
            }
            }
            if (updateSplash) {
                UpdateSplashOverlay(
                    versionLabel = viewModel.container.installedVersionName,
                    statusMessage = splashMessage,
                    onFinished = { updateSplash = false },
                )
            }
            if (showIntro) {
                LaunchIntroOverlay(
                    onReveal = { introRevealReady = true },
                    onFinished = { introDone = true },
                )
            }
        }
    }
}

@Composable
private fun FullScreenLoader() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ArdoiseLogo(size = 46.dp, depth = 12.dp, iconSize = 22.dp)
            Column(Modifier.padding(top = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "Connexion à Pronote…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
        }
    }
}

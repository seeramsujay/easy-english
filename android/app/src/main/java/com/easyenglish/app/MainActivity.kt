package com.easyenglish.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.Progress
import com.easyenglish.app.feature.call.CallLobbyScreen
import com.easyenglish.app.feature.call.CallMode
import com.easyenglish.app.feature.call.CallScreen
import com.easyenglish.app.feature.coach.CoachRoute
import com.easyenglish.app.feature.coach.CoachScreen
import com.easyenglish.app.feature.coach.resolveRoute
import com.easyenglish.app.feature.home.HomeScreen
import com.easyenglish.app.feature.onboarding.OnboardingScreen
import com.easyenglish.app.feature.settings.SettingsScreen
import com.easyenglish.app.ui.components.LocalSnackbar
import com.easyenglish.app.ui.theme.EasyEnglishTheme
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { EasyEnglishRoot() }
    }
}

// ----- Routes (type-safe) ---------------------------------------------------------------------

@Serializable data object OnboardingRoute
@Serializable data object HomeRoute
@Serializable data object CoachScreenRoute
@Serializable data object LobbyRoute
@Serializable data class CallRoute(val mode: String, val code: String? = null)
@Serializable data class SettingsRoute(val tab: Int = 0)

// ----- App-wide state -------------------------------------------------------------------------

data class Readiness(val coach: Boolean, val calls: Boolean, val callsViaPublicRelay: Boolean = false)

class AppViewModel(private val c: AppContainer) : ViewModel() {
    /** Null until DataStore has answered (a few ms); the window background shows meanwhile. */
    val settings: StateFlow<AppSettings?> =
        c.settings.settings.map<AppSettings, AppSettings?> { it }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val progress: StateFlow<Progress> = c.settings.progress.stateIn(viewModelScope, SharingStarted.Eagerly, Progress())
    val readiness: StateFlow<Readiness> = combine(c.settings.settings, c.secrets.keyHint) { s, hint ->
        Readiness(
            coach = resolveRoute(s, hint?.let { "set" }, c.buildCoachServerUrl) != CoachRoute.NotConfigured,
            calls = c.callsAvailable(s),
            callsViaPublicRelay = c.usingNtfy(s),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, Readiness(coach = false, calls = false))

    fun finishOnboarding(name: String, accent: com.easyenglish.app.core.settings.Accent) = viewModelScope.launch {
        c.settings.update { it.copy(onboarded = true, displayName = name, accent = accent) }
    }
}

// ----- Navigation -----------------------------------------------------------------------------

private const val NAV_MS = 300

/** Ignores taps on a screen that is already leaving, so a double-tap never opens two screens. */
private fun NavController.go(from: NavBackStackEntry, route: Any) {
    if (from.lifecycle.currentState == Lifecycle.State.RESUMED) navigate(route) { launchSingleTop = true }
}

private fun NavController.back(from: NavBackStackEntry) {
    if (from.lifecycle.currentState == Lifecycle.State.RESUMED) popBackStack()
}

fun CallMode.toRoute() = when (this) {
    CallMode.CreateRoom -> CallRoute("create")
    is CallMode.JoinRoom -> CallRoute("join", code)
    CallMode.Random -> CallRoute("random")
}

private fun CallRoute.toMode(): CallMode = when (mode) {
    "join" -> CallMode.JoinRoom(code.orEmpty())
    "random" -> CallMode.Random
    else -> CallMode.CreateRoom
}

@Composable
fun EasyEnglishRoot() {
    val app: AppViewModel = viewModel { AppViewModel(container) }
    val settings by app.settings.collectAsStateWithLifecycle()
    val loaded = settings ?: return // first frame: window background (same colour) — no flash

    EasyEnglishTheme(themeMode = loaded.theme, dynamicColor = loaded.dynamicColor, haptics = loaded.haptics) {
        val progress by app.progress.collectAsStateWithLifecycle()
        val ready by app.readiness.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        val start: Any = remember { if (loaded.onboarded) HomeRoute else OnboardingRoute }
        val nav = rememberNavController()
        val fade = tween<Float>(NAV_MS, easing = FastOutSlowInEasing)
        val slide = tween<IntOffset>(NAV_MS, easing = FastOutSlowInEasing)

        CompositionLocalProvider(LocalSnackbar provides snackbar) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                NavHost(
                    navController = nav,
                    startDestination = start,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = { slideIntoContainer(SlideDirection.Start, slide) { it / 5 } + fadeIn(fade) },
                    exitTransition = { slideOutOfContainer(SlideDirection.Start, slide) { it / 12 } + fadeOut(fade) },
                    popEnterTransition = { slideIntoContainer(SlideDirection.End, slide) { it / 12 } + fadeIn(fade) },
                    popExitTransition = { slideOutOfContainer(SlideDirection.End, slide) { it / 5 } + fadeOut(fade) },
                ) {
                    composable<OnboardingRoute> { entry ->
                        OnboardingScreen(
                            initialName = loaded.displayName,
                            initialAccent = loaded.accent,
                            onDone = { name, accent ->
                                app.finishOnboarding(name, accent)
                                if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                    nav.navigate(HomeRoute) { popUpTo<OnboardingRoute> { inclusive = true } }
                                }
                            },
                        )
                    }
                    composable<HomeRoute> { entry ->
                        HomeScreen(
                            name = loaded.firstName,
                            progress = progress,
                            coachReady = ready.coach,
                            onOpenCoach = { nav.go(entry, CoachScreenRoute) },
                            onOpenCalls = { nav.go(entry, LobbyRoute) },
                            onOpenSettings = { nav.go(entry, SettingsRoute()) },
                        )
                    }
                    composable<CoachScreenRoute> { entry ->
                        CoachScreen(
                            onBack = { nav.back(entry) },
                            onOpenAdvanced = { nav.go(entry, SettingsRoute(tab = 1)) },
                        )
                    }
                    composable<LobbyRoute> { entry ->
                        CallLobbyScreen(
                            callsReady = ready.calls,
                            viaPublicRelay = ready.callsViaPublicRelay,
                            onBack = { nav.back(entry) },
                            onStart = { mode -> nav.go(entry, mode.toRoute()) },
                            onOpenAdvanced = { nav.go(entry, SettingsRoute(tab = 1)) },
                        )
                    }
                    composable<CallRoute>(
                        enterTransition = { slideInVertically(slide) { it / 4 } + fadeIn(fade) },
                        popExitTransition = { slideOutVertically(slide) { it / 4 } + fadeOut(fade) },
                    ) { entry ->
                        CallScreen(mode = entry.toRoute<CallRoute>().toMode(), onClose = { nav.back(entry) })
                    }
                    composable<SettingsRoute> { entry ->
                        SettingsScreen(initialTab = entry.toRoute<SettingsRoute>().tab, onBack = { nav.back(entry) })
                    }
                }
                SnackbarHost(
                    hostState = snackbar,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp),
                )
            }
        }
    }
}

package com.rudnam.samfran.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import com.rudnam.samfran.core.designsystem.theme.SamFranMotion
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import com.rudnam.samfran.R
import com.rudnam.samfran.core.designsystem.component.LinkButton
import com.rudnam.samfran.core.designsystem.component.Notice
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SecondaryButton
import com.rudnam.samfran.core.designsystem.icon.LineIcon
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.AppUpdate
import com.rudnam.samfran.core.model.Features
import com.rudnam.samfran.core.model.Me
import com.rudnam.samfran.core.ui.MaxContentWidth
import com.rudnam.samfran.core.ui.openWeb
import com.rudnam.samfran.feature.bus.navigation.busScreen
import com.rudnam.samfran.feature.places.navigation.PlacesNavigation
import com.rudnam.samfran.feature.places.navigation.PlacesRoute
import com.rudnam.samfran.feature.places.navigation.PlaceFormRoute
import com.rudnam.samfran.feature.places.navigation.PlaceRoute
import com.rudnam.samfran.feature.places.navigation.placesScreens
import com.rudnam.samfran.feature.shifts.navigation.ShiftsNavigation
import com.rudnam.samfran.feature.shifts.navigation.shiftsScreens
import com.rudnam.samfran.feature.signin.navigation.signInScreen
import com.rudnam.samfran.feature.us.navigation.FeaturesRoute
import com.rudnam.samfran.feature.us.navigation.LockAppRoute
import com.rudnam.samfran.feature.us.navigation.LocksRoute
import com.rudnam.samfran.feature.us.navigation.UsNavigation
import com.rudnam.samfran.feature.us.navigation.WatchRoute
import com.rudnam.samfran.feature.us.navigation.usScreen
import com.rudnam.samfran.feature.us.SetupScreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.foundation.layout.widthIn

/** What the notices above every page and the tab bar show. */
data class ShellState(
    val me: Me? = null,
    val update: AppUpdate? = null,
    /** The other person's changes not yet seen here: the Us tab's dot. */
    val unseen: Int = 0,
    val confirmSent: Boolean = false,
    /** What the space uses: the tabs shown. */
    val features: Features = Features.All,
    /** False until the space has picked its features: the setup asks first. */
    val setUp: Boolean = true,
)

interface ShellActions {
    val shell: StateFlow<ShellState>
    fun updateLater()
    fun resendConfirmation()
    fun leaveDemo()
}

/** The app: the four tabs along the bottom, and the pages above them, each a destination of the NavHost. */
@Composable
fun SamFranApp(
    signedIn: Boolean,
    links: Flow<AppLink>,
    shell: ShellActions,
    appState: SamFranAppState = rememberSamFranAppState(),
    /** Update tapped on a copy from the Play Store: Play's own update screen. */
    onPlayUpdate: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    val state by shell.shell.collectAsStateWithLifecycle()
    val tab = appState.currentTab
    val context = LocalContext.current

    // The app follows the session: the sign-in page without one, Places with one.
    LaunchedEffect(signedIn) {
        if (!signedIn) appState.showSignIn() else if (appState.onSignIn || appState.navController.currentBackStackEntry == null) appState.showHome()
    }
    // Links into the app wait until someone is signed in; one to a feature the space has off goes nowhere.
    val features by rememberUpdatedState(state.features)
    LaunchedEffect(links, signedIn) {
        if (signedIn) links.collect { if (it.shownWith(features)) appState.open(it) }
    }
    // A tab turned off while it's showing (here or on the other phone): back to Places.
    LaunchedEffect(tab, state.features) {
        if (tab != null && !tab.shownWith(state.features)) appState.navigateToTab(TopLevelDestination.Places)
    }
    // A space that hasn't picked its features: the setup, until Done (it stays open for the invite after saving).
    var setup by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(signedIn, state.setUp) {
        if (signedIn && !state.setUp) setup = true
        if (!signedIn) setup = false
    }

    Scaffold(
        containerColor = SamFranTheme.colors.bg,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (signedIn && tab != null) {
                Banners(
                    state,
                    onUpdate = { state.update?.let { if (it.fromPlay) onPlayUpdate() else context.openWeb(it.url) } },
                    shell = shell,
                    onLeaveDemo = {
                        appState.signUpNext = true
                        shell.leaveDemo()
                    },
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = signedIn && tab != null && !setup,
                enter = expandVertically(SamFranMotion.spatialDefault()) + fadeIn(SamFranMotion.effectsDefault()),
                exit = shrinkVertically(SamFranMotion.spatialFast()) + fadeOut(SamFranMotion.effectsFast()),
            ) {
                TabBar(TopLevelDestination.entries.filter { it.shownWith(state.features) }, tab ?: TopLevelDestination.Places, state.unseen, appState::navigateToTab)
            }
        },
    ) { padding ->
        // Where the app starts, fixed when it opens; after that it follows the session by navigating.
        val start = remember { if (signedIn) PlacesRoute else com.rudnam.samfran.feature.signin.navigation.SignInRoute() }
        Box(Modifier.fillMaxSize()) {
            NavHost(
                appState.navController,
                startDestination = start,
                modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                // Tabs cross-fade; a page opened from one springs in a little from the right, and exits faster.
                enterTransition = {
                    val fade = fadeIn(tween(180, delayMillis = 40))
                    if (targetState.destination.isTab()) fade else fade + slideInHorizontally(SamFranMotion.spatialDefault()) { it / 14 }
                },
                exitTransition = { fadeOut(tween(110)) },
                popEnterTransition = { fadeIn(tween(180, delayMillis = 40)) },
                popExitTransition = {
                    val fade = fadeOut(tween(130))
                    if (initialState.destination.isTab()) fade else fade + slideOutHorizontally(tween(200, easing = FastOutLinearInEasing)) { it / 14 }
                },
                // The back gesture: the page follows the finger off to the right, over the one it goes back
                // to, which slides in a little from the left (Navigation's own shrinks the page to the middle).
                // These run as far as the gesture has got, so linear: the page moves with the finger.
                predictivePopEnterTransition = {
                    if (targetState.destination.isTab() && initialState.destination.isTab()) {
                        fadeIn(tween(220))
                    } else {
                        slideInHorizontally(tween(300, easing = LinearEasing)) { -it / 4 } + fadeIn(tween(300, easing = LinearEasing), initialAlpha = 0.6f)
                    }
                },
                predictivePopExitTransition = {
                    if (targetState.destination.isTab() && initialState.destination.isTab()) {
                        fadeOut(tween(160))
                    } else {
                        slideOutHorizontally(tween(300, easing = LinearEasing)) { it }
                    }
                },
            ) {
                signInScreen()
                placesScreens(
                    navigation = object : PlacesNavigation {
                        override fun openPlace(id: Long) = appState.navController.navigate(PlaceRoute(id))
                        override fun addPlace(want: Boolean) = appState.navController.navigate(PlaceFormRoute(want = want))
                        override fun editPlace(id: Long) = appState.navController.navigate(PlaceFormRoute(id = id))
                        override fun openWrapped(year: Int) = appState.navController.navigate(com.rudnam.samfran.feature.places.navigation.WrappedRoute(year)) { launchSingleTop = true }
                        override fun placeSaved(id: Long) {
                            appState.navController.navigate(PlaceRoute(id)) {
                                popUpTo<PlaceFormRoute> { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                        override fun back() {
                            appState.navController.popBackStack()
                        }
                    },
                    snackbar = snackbar,
                )
                shiftsScreens(
                    navigation = object : ShiftsNavigation {
                        override fun navigate(route: Any) = appState.navController.navigate(route)
                        override fun replace(route: Any) {
                            if (route is com.rudnam.samfran.feature.shifts.navigation.ShiftsRoute) appState.showMonth(route) else appState.navController.navigate(route)
                        }
                        override fun back() {
                            appState.navController.popBackStack()
                        }
                    },
                    snackbar = snackbar,
                )
                busScreen(snackbar = snackbar)
                usScreen(
                    navigation = object : UsNavigation {
                        override fun leaveDemo() {
                            appState.signUpNext = true
                            shell.leaveDemo()
                        }
                        override fun openLocks() = appState.navController.navigate(LocksRoute)
                        override fun lockApp() = appState.navController.navigate(LockAppRoute)
                        override fun openFeatures() = appState.navController.navigate(FeaturesRoute)
                        override fun openWatch() = appState.navController.navigate(WatchRoute())
                        override fun openWrapped(year: Int) = appState.navController.navigate(com.rudnam.samfran.feature.places.navigation.WrappedRoute(year)) { launchSingleTop = true }
                        override fun back() {
                            appState.navController.popBackStack()
                        }
                    },
                    snackbar = snackbar,
                )
            }
            if (signedIn && setup) {
                SetupScreen(
                    onDone = { setup = false },
                    // Over the app: a tap anywhere on it stays here, never reaching the page beneath.
                    modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }.padding(padding).consumeWindowInsets(padding),
                )
            }
        }
    }
}

private fun NavDestination.isTab() = TopLevelDestination.entries.any { hasRoute(it.route::class) }

/** The notices above every tab: a newer build, the demo, confirming the email. */
@Composable
private fun Banners(state: ShellState, onUpdate: () -> Unit, shell: ShellActions, onLeaveDemo: () -> Unit) {
    val me = state.me
    val any = state.update != null || me?.demo == true || me?.confirmEmail == true
    if (!any) return
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .widthIn(max = MaxContentWidth),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.update?.let { u ->
            UpdateNotice(u, onLater = shell::updateLater, onUpdate = onUpdate)
        }
        if (me?.demo == true) {
            Notice(actions = { SecondaryButton(stringResource(R.string.demo_create), onLeaveDemo) }) {
                Text(stringResource(R.string.demo_title), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.demo_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (me?.confirmEmail == true) {
            Notice(actions = { if (!state.confirmSent) LinkButton(stringResource(R.string.confirm_again), shell::resendConfirmation) }) {
                Text(stringResource(if (state.confirmSent) R.string.confirm_sent else R.string.confirm_email, me.email), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun UpdateNotice(update: AppUpdate, onLater: () -> Unit, onUpdate: () -> Unit) {
    Notice(actions = {
        LinkButton(stringResource(R.string.update_later), onLater, quiet = true)
        PrimaryButton(stringResource(R.string.update_now), onUpdate)
    }) {
        Text(
            if (update.name.isNotEmpty()) stringResource(R.string.update_named, update.name)
            else stringResource(R.string.update_unnamed),
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TabBar(tabs: List<TopLevelDestination>, current: TopLevelDestination, unseen: Int, onSelect: (TopLevelDestination) -> Unit) {
    val colors = SamFranTheme.colors
    NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
        for (tab in tabs) {
            val selected = tab == current
            NavigationBarItem(
                selected = selected,
                onClick = { if (!selected) onSelect(tab) },
                icon = {
                    if (tab == TopLevelDestination.Us && unseen > 0) {
                        val badge = pluralStringResource(R.plurals.new_changes, unseen, unseen)
                        BadgedBox(badge = { Badge(Modifier.semantics { contentDescription = badge }, containerColor = colors.heart) }) {
                            LineIcon(tab.icon, null)
                        }
                    } else {
                        LineIcon(tab.icon, null)
                    }
                },
                label = { Text(stringResource(tab.label), style = MaterialTheme.typography.labelMedium) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.accentInk,
                    selectedTextColor = colors.accentInk,
                    indicatorColor = colors.highlight,
                    unselectedIconColor = colors.muted,
                    unselectedTextColor = colors.muted,
                ),
            )
        }
    }
}

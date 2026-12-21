package com.rudnam.samfran.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.rudnam.samfran.core.model.Features
import com.rudnam.samfran.R
import com.rudnam.samfran.core.designsystem.icon.SamFranIcons
import com.rudnam.samfran.feature.bus.navigation.BusRoute
import com.rudnam.samfran.feature.places.navigation.PlacesRoute
import com.rudnam.samfran.feature.places.navigation.PlaceFormRoute
import com.rudnam.samfran.feature.shifts.navigation.ShiftsRoute
import com.rudnam.samfran.feature.signin.navigation.SignInRoute
import com.rudnam.samfran.feature.us.navigation.LocksRoute
import com.rudnam.samfran.feature.us.navigation.UsRoute
import com.rudnam.samfran.feature.us.navigation.WatchRoute

/** The four tabs, as on the website. */
enum class TopLevelDestination(@StringRes val label: Int, val icon: String, val route: Any) {
    Places(R.string.tab_places, SamFranIcons.places, PlacesRoute),
    Shifts(R.string.tab_shifts, SamFranIcons.shifts, ShiftsRoute()),
    Bus(R.string.tab_bus, SamFranIcons.ride, BusRoute()),
    Us(R.string.tab_us, SamFranIcons.us, UsRoute),
}

/** The tab is one the space uses: Shifts and Ride can be turned off (Us › Features). */
fun TopLevelDestination.shownWith(features: Features) = when (this) {
    TopLevelDestination.Shifts -> features.shifts
    TopLevelDestination.Bus -> features.ride
    else -> true
}

/** What opens a page from outside the app: its notifications and widgets, a place shared from Google Maps, and a video shared from YouTube. */
sealed interface AppLink {
    /** The Bus tab; [start]: from "Start bus alarm?", which starts the trip. */
    /** [start] the trip (to [stop], by id, when given), or [pick] which stop first. */
    data class Bus(val start: Boolean, val stop: Long = 0, val pick: Boolean = false) : AppLink

    data object Us : AppLink

    /** Us › Locked apps: a locked app's notification. */
    data object Locks : AppLink
    /** The Shifts tab (from the Next shift widget). */
    data object Shifts : AppLink

    /** Add a place, filled in with text shared from Maps. */
    data class AddPlace(val shared: String) : AppLink

    /** Us › Watch together: [share], a video shared from YouTube; [join], an invitation's Join. */
    data class Watch(val share: String? = null, val join: Boolean = false) : AppLink
}

/** The link opens something the space uses (a widget can outlast its feature). */
fun AppLink.shownWith(features: Features) = when (this) {
    is AppLink.Bus -> features.ride
    AppLink.Shifts -> features.shifts
    else -> true
}

/** The app's navigation, in one place the app's UI reads. */
@Stable
class SamFranAppState(val navController: NavHostController) {
    private val page: NavBackStackEntry?
        @Composable get() = navController.visibleEntries.collectAsState().value.lastOrNull { it.destination.navigatorName != "dialog" }

    /** The tab whose own page is shown: the tab bar shows only there. A page over a tab has its own way back. */
    val currentTab: TopLevelDestination?
        @Composable get() {
            val destination = page?.destination ?: return null
            return TopLevelDestination.entries.firstOrNull { destination.hasRoute(it.route::class) }
        }

    fun navigateToTab(tab: TopLevelDestination) {
        navController.navigate(tab.route) {
            // Places is the root once someone is signed in (the graph may have started on signing in).
            popUpTo<PlacesRoute> { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun open(link: AppLink) {
        when (link) {
            is AppLink.Bus -> navController.navigate(BusRoute(start = link.start, stop = link.stop, pick = link.pick)) {
                popUpTo<PlacesRoute>()
                launchSingleTop = !link.start && !link.pick
            }
            AppLink.Us -> navigateToTab(TopLevelDestination.Us)
            AppLink.Locks -> {
                navigateToTab(TopLevelDestination.Us)
                navController.navigate(LocksRoute) { launchSingleTop = true }
            }
            AppLink.Shifts -> navigateToTab(TopLevelDestination.Shifts)
            is AppLink.AddPlace -> navController.navigate(PlaceFormRoute(shared = link.shared))
            is AppLink.Watch -> {
                navigateToTab(TopLevelDestination.Us)
                navController.navigate(WatchRoute(share = link.share, join = link.join)) {
                    // A second share or Join replaces the page rather than stacking another.
                    popUpTo<WatchRoute> { inclusive = true }
                }
            }
        }
    }

    /** The sign-in page is up (signed out). */
    val onSignIn: Boolean
        get() = navController.currentBackStackEntry?.destination?.hasRoute<SignInRoute>() == true

    /** Leaving a demo for an account of one's own: the next sign-in page opens on creating one. */
    var signUpNext: Boolean = false

    fun showSignIn() {
        val mode = if (signUpNext) "sign-up" else "sign-in"
        signUpNext = false
        navController.navigate(SignInRoute(mode)) { popUpTo(0) { inclusive = true } }
    }

    /** A saved month: the Shifts tab's page, showing it, in place of the editor and the page under it. */
    fun showMonth(route: ShiftsRoute) {
        navController.navigate(route) {
            popUpTo<ShiftsRoute> { inclusive = true }
            launchSingleTop = true
        }
    }

    fun showHome() {
        navController.navigate(PlacesRoute) { popUpTo(0) { inclusive = true } }
    }
}

@Composable
fun rememberSamFranAppState(navController: NavHostController = rememberNavController()) =
    remember(navController) { SamFranAppState(navController) }

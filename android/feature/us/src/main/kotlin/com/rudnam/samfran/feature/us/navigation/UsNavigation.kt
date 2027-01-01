package com.rudnam.samfran.feature.us.navigation

import androidx.compose.material3.SnackbarHostState
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.rudnam.samfran.core.designsystem.component.Page
import com.rudnam.samfran.feature.us.FeaturesDestination
import com.rudnam.samfran.feature.us.LockAppDestination
import com.rudnam.samfran.feature.us.LocksDestination
import com.rudnam.samfran.feature.us.UsDestination
import com.rudnam.samfran.feature.us.WatchDestination
import kotlinx.serialization.Serializable

/** The Us tab (the website's us). */
@Serializable
data object UsRoute

/** Locked apps (Us › Locked apps). */
@Serializable
data object LocksRoute

/** What the two of you use (Us › Features). */
@Serializable
data object FeaturesRoute

/** Watch together (Us › Watch together): [share], a video shared from YouTube; [join], from an invitation's Join. */
@Serializable
data class WatchRoute(val share: String? = null, val join: Boolean = false)

/** Choosing an app on this phone to lock. */
@Serializable
data object LockAppRoute

interface UsNavigation {
    /** End the demo and open on creating an account. */
    fun leaveDemo()

    fun openLocks()

    fun lockApp()

    fun openFeatures()

    fun openWatch()

    fun openWrapped(year: Int)

    fun back()
}

fun NavGraphBuilder.usScreen(navigation: UsNavigation, @Suppress("UNUSED_PARAMETER") snackbar: SnackbarHostState) {
    composable<UsRoute> { Page { UsDestination(navigation) } }
    composable<LocksRoute> { Page { LocksDestination(navigation) } }
    composable<LockAppRoute> { Page { LockAppDestination(navigation) } }
    composable<FeaturesRoute> { Page { FeaturesDestination(navigation) } }
    composable<WatchRoute> { entry ->
        val route = entry.toRoute<WatchRoute>()
        Page { WatchDestination(navigation, route.share, route.join) }
    }
}

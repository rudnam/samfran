package com.rudnam.samfran.feature.places.navigation

import androidx.compose.material3.SnackbarHostState
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.rudnam.samfran.core.designsystem.component.Page
import com.rudnam.samfran.feature.places.PlacesListDestination
import com.rudnam.samfran.feature.places.PlaceDestination
import com.rudnam.samfran.feature.places.PlaceFormDestination
import com.rudnam.samfran.feature.places.wrapped.WrappedDestination
import kotlinx.serialization.Serializable

/** The Places tab: the website's home (been there) and want. */
@Serializable
data object PlacesRoute

/** One place (the website's place?id=…). */
@Serializable
data class PlaceRoute(val id: Long)

/**
 * Adding a place (the website's add, with want and shared) or editing one
 * ([id]). [shared] is text shared from Google Maps, to fill it in.
 */
@Serializable
data class PlaceFormRoute(val id: Long? = null, val want: Boolean = false, val shared: String? = null)

/** A year's places as a story (the recap, in January). */
@Serializable
data class WrappedRoute(val year: Int)

/** Where the Places pages go. */
interface PlacesNavigation {
    fun openPlace(id: Long)
    fun addPlace(want: Boolean)
    fun editPlace(id: Long)
    /** A place saved from the form: its page, in the form's place. */
    fun placeSaved(id: Long)
    fun openWrapped(year: Int)
    fun back()
}

fun NavGraphBuilder.placesScreens(navigation: PlacesNavigation, snackbar: SnackbarHostState) {
    composable<PlacesRoute> { Page { PlacesListDestination(navigation) } }
    composable<PlaceRoute> { Page { PlaceDestination(navigation, snackbar) } }
    composable<PlaceFormRoute> { Page { PlaceFormDestination(navigation) } }
    composable<WrappedRoute> { WrappedDestination(navigation) }
}

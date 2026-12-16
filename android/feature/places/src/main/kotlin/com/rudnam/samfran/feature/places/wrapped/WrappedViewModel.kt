package com.rudnam.samfran.feature.places.wrapped

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.SpaceRepository
import com.rudnam.samfran.core.data.WrappedRepository
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.Wrapped
import com.rudnam.samfran.feature.places.navigation.WrappedRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** The recap opening: the year and its song come first, so nothing waits once it starts. */
data class WrappedUiState(
    val year: Wrapped? = null,
    /** The song on the phone; null without one (it plays quietly then). */
    val song: File? = null,
    val space: Space? = null,
    val problem: Outcome<Wrapped>? = null,
) {
    val ready: Boolean get() = year != null
}

@HiltViewModel
class WrappedViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val wrapped: WrappedRepository,
    spaces: SpaceRepository,
) : ViewModel() {
    private val yearNumber = savedState.toRoute<WrappedRoute>().year
    private val local = MutableStateFlow(WrappedUiState())

    val state: StateFlow<WrappedUiState> = combine(local, spaces.space) { s, space -> s.copy(space = space) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        load()
    }

    fun load() {
        local.update { it.copy(problem = null) }
        viewModelScope.launch {
            when (val result = wrapped.year(yearNumber)) {
                is Outcome.Done -> {
                    val song = result.value.music?.let { wrapped.song(it) }
                    local.update { it.copy(year = result.value, song = song) }
                }
                else -> local.update { it.copy(problem = result) }
            }
        }
    }
}

/** Which year January looks back on, in Japan's time: the one before. */
internal fun recapYear(today: LocalDate): Int? = if (today.monthValue == 1) today.year - 1 else null

/** The Places tab's card for the year's recap: all January, opening by itself the first time. */
data class WrappedCardState(
    /** The year to show; null when there's no recap to show (not January, or no places that year). */
    val year: Int? = null,
    /** A few of the year's photos, for the card. */
    val photos: List<String> = emptyList(),
    /** It hasn't opened on this phone yet: it opens by itself. */
    val opensItself: Boolean = false,
)

@HiltViewModel
class WrappedCardViewModel @Inject constructor(
    private val wrapped: WrappedRepository,
    private val clock: Clock,
) : ViewModel() {
    private val local = MutableStateFlow(WrappedCardState())
    val state: StateFlow<WrappedCardState> = local

    init {
        viewModelScope.launch {
            val year = recapYear(LocalDate.now(clock.withZone(ZoneId.of("Asia/Tokyo")))) ?: return@launch
            val recap = (wrapped.year(year) as? Outcome.Done)?.value ?: return@launch
            if (recap.places == 0) return@launch
            val opened = wrapped.opened.first()
            local.value = WrappedCardState(year, recap.collage.take(3).map { it.thumbUrl }, opensItself = opened < year)
        }
    }

    private val peeks = kotlinx.coroutines.channels.Channel<Int>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** The years to open early, for the one who uploaded their song. */
    val peek: kotlinx.coroutines.flow.Flow<Int> = peeks.receiveAsFlow()

    /**
     * A look at [year] before it's shown: only for the one who uploaded its
     * song, so it stays a surprise for the other. For anyone else, nothing happens.
     */
    fun peek(year: Int) {
        viewModelScope.launch {
            val recap = (wrapped.year(year) as? Outcome.Done)?.value ?: return@launch
            if (recap.music?.mine == true) peeks.send(year)
        }
    }

    /** It has opened (by itself or tapped): it doesn't open by itself again. */
    fun opened() {
        val year = local.value.year ?: return
        local.update { it.copy(opensItself = false) }
        viewModelScope.launch { wrapped.setOpened(year) }
    }
}

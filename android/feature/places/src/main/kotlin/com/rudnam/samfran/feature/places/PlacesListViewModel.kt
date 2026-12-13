package com.rudnam.samfran.feature.places

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rudnam.samfran.core.data.BusAlarm
import com.rudnam.samfran.core.data.PlacesRepository
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.SpaceRepository
import com.rudnam.samfran.core.datastore.UserPreferencesRepository
import com.rudnam.samfran.core.model.PlacesLists
import com.rudnam.samfran.core.model.PlaceCategory
import com.rudnam.samfran.core.model.Place
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.byDistance
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.text.Collator
import java.util.Locale
import javax.inject.Inject

enum class PlacesTab { Been, Want }

/** How the list is ordered, in the menu's order (web: PlacesPage.tsx's sorts). */
enum class PlaceOrder(val key: String, val title: Int) {
    Newest("newest", R.string.sort_newest),
    Oldest("oldest", R.string.sort_oldest),
    Nearby("nearby", R.string.sort_nearby),
    TopRated("rated", R.string.sort_top_rated),
    Name("name", R.string.sort_name),
    ;

    companion object {
        fun of(key: String): PlaceOrder = entries.firstOrNull { it.key == key } ?: Newest
    }
}

/** The average of everyone's stars; null when nobody has rated it. */
internal val Place.averageStars: Double? get() = ratings.takeIf { it.isNotEmpty() }?.map { it.stars }?.average()

/** Finding where the phone is, for Nearby. */
enum class Locating { No, Asking, Failed }

data class PlacesListUiState(
    /** Null until the first answer (from the phone's copy or the server). */
    val all: List<Place>? = null,
    val tab: PlacesTab = PlacesTab.Been,
    val query: String = "",
    /** The category chosen to show; null for all. Remembered on the phone. */
    val filter: PlaceCategory? = null,
    /** How the list is ordered. Remembered on the phone. */
    val order: PlaceOrder = PlaceOrder.Newest,
    /** On a map rather than a list. Remembered on the phone. */
    val onMap: Boolean = false,
    /** Where the phone is, once found for Nearby. */
    val here: Pair<Double, Double>? = null,
    val locating: Locating = Locating.No,
    val space: Space? = null,
    val refreshing: Boolean = false,
    /** The last refresh didn't work (offline, say); what's shown is the phone's copy. */
    val problem: Outcome<Unit>? = null,
    val today: LocalDate = LocalDate.now(),
) {
    private val lists: PlacesLists get() = PlacesLists.of(all.orEmpty())
    val been: List<Place> get() = lists.been
    val want: List<Place> get() = lists.want

    /** The tab's places, in any category. */
    val onTab: List<Place> get() = if (tab == PlacesTab.Been) been else want

    /** The category chips show once there's more than one category to tell apart. */
    val filterable: Boolean
        get() {
            val inUse = all.orEmpty().map { it.category }.toSet()
            return inUse.size > 1 || (filter != null && inUse.isNotEmpty())
        }

    /** The category the list is filtered by: none while the chips are hidden. */
    val activeFilter: PlaceCategory? get() = filter.takeIf { filterable }

    /** How many of the tab's places are in each category. */
    val counts: Map<PlaceCategory, Int> get() = onTab.groupingBy { it.category }.eachCount()

    /** The chips: every category the tab has a place in, and the one chosen. */
    val chips: List<PlaceCategory> get() = PlaceCategory.entries.filter { (counts[it] ?: 0) > 0 || it == activeFilter }

    /** Nearest first. */
    val nearby: Boolean get() = order == PlaceOrder.Nearby

    /** Where the phone is, when the list is nearest first. */
    val near: Pair<Double, Double>? get() = here.takeIf { nearby }

    /**
     * The tab's places in the chosen category that match the search, in the chosen order: newest, oldest, nearest
     * (newest while the phone's place isn't known), best rated (the unrated last), or by name.
     */
    val shown: List<Place>
        get() = onTab.filter { (activeFilter == null || it.category == activeFilter) && it.matches(query) }
            .let { list ->
                when (order) {
                    PlaceOrder.Newest -> list
                    PlaceOrder.Oldest -> list.reversed()
                    PlaceOrder.Nearby -> near?.let(list::byDistance) ?: list
                    PlaceOrder.TopRated -> list.sortedByDescending { it.averageStars ?: -1.0 }
                    PlaceOrder.Name -> {
                        val collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
                        list.sortedWith { a, b -> collator.compare(a.name, b.name) }
                    }
                }
            }

    /** Places last visited this month. */
    val thisMonth: Int get() = been.count { it.lastVisit?.let(YearMonth::from) == YearMonth.from(today) }

    /** The search shows once there are enough places to search. */
    val searchable: Boolean get() = all.orEmpty().size > 4
}

interface PlacesListActions {
    fun setTab(tab: PlacesTab)
    fun setQuery(query: String)
    fun setFilter(category: PlaceCategory?)
    /** How to order the list; the screen asks for location permission before choosing Nearby. */
    fun setOrder(order: PlaceOrder)
    /** Finds where the phone is (with permission), for Nearby. */
    fun findHere()
    fun setOnMap(onMap: Boolean)
    fun refresh()
}

@HiltViewModel
class PlacesListViewModel @Inject constructor(
    private val places: PlacesRepository,
    private val spaces: SpaceRepository,
    private val preferences: UserPreferencesRepository,
    private val location: BusAlarm,
    private val clock: Clock,
) : ViewModel(), PlacesListActions {
    private val local = MutableStateFlow(PlacesListUiState(today = LocalDate.now(clock)))

    val state: StateFlow<PlacesListUiState> = combine(
        local,
        places.all,
        spaces.space,
        preferences.preferences,
    ) { s, all, space, p ->
        s.copy(
            all = all ?: s.all,
            space = space,
            filter = p.placesCategory.takeIf { it.isNotEmpty() }?.let(PlaceCategory::of),
            order = PlaceOrder.of(p.placesOrder),
            onMap = p.placesOnMap,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        refresh(quietly = true)
    }

    override fun setTab(tab: PlacesTab) = local.update { it.copy(tab = tab) }

    override fun setQuery(query: String) = local.update { it.copy(query = query) }

    override fun setFilter(category: PlaceCategory?) {
        viewModelScope.launch { preferences.setPlacesCategory(category?.key.orEmpty()) }
    }

    override fun setOrder(order: PlaceOrder) {
        viewModelScope.launch { preferences.setPlacesOrder(order.key) }
        if (order == PlaceOrder.Nearby) findHere()
    }

    override fun findHere() {
        if (local.value.locating == Locating.Asking) return
        local.update { it.copy(locating = Locating.Asking) }
        viewModelScope.launch {
            val here = location.here()
            local.update { if (here != null) it.copy(here = here, locating = Locating.No) else it.copy(locating = Locating.Failed) }
        }
    }

    override fun setOnMap(onMap: Boolean) {
        viewModelScope.launch { preferences.setPlacesOnMap(onMap) }
    }

    override fun refresh() = refresh(quietly = false)

    private fun refresh(quietly: Boolean) {
        local.update { it.copy(refreshing = !quietly) }
        viewModelScope.launch {
            val result = places.refresh()
            spaces.refresh()
            local.update { it.copy(refreshing = false, problem = result.takeIf { r -> r !is Outcome.Done }) }
        }
    }
}

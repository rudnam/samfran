package com.rudnam.samfran.feature.places

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.PlaceCategory
import com.rudnam.samfran.core.testing.SampleWrapped
import com.rudnam.samfran.core.testing.Samples
import com.rudnam.samfran.feature.places.wrapped.Leaf
import com.rudnam.samfran.feature.places.wrapped.THE_END
import com.rudnam.samfran.feature.places.wrapped.WrappedCard
import com.rudnam.samfran.feature.places.wrapped.WrappedStory
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The year's recap, each page as it ends (and the map on its way), into build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class WrappedScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun page(leaf: Leaf, at: Long = THE_END, name: String = leaf.name.lowercase()) {
        compose.setContent {
            SamFranTheme { WrappedStory(SampleWrapped.year, Samples.space, null, onClose = {}, startAt = leaf.ordinal, frozenAt = at) }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/wrapped-$name.png")
    }

    @Test fun cover() = page(Leaf.Cover)
    @Test fun coverFalling() = page(Leaf.Cover, 900, "cover-falling")
    @Test fun count() = page(Leaf.Count)
    @Test fun countCounting() = page(Leaf.Count, 700, "count-counting")
    @Test fun mapStart() = page(Leaf.Map, 2_500, "map-1")
    @Test fun mapKanto() = page(Leaf.Map, 6_200, "map-2")
    @Test fun mapKansai() = page(Leaf.Map, 9_800, "map-3")
    @Test fun map() = page(Leaf.Map)
    @Test fun months() = page(Leaf.Months)
    @Test fun bigDay() = page(Leaf.BigDay)
    @Test fun photos() = page(Leaf.Photos)
    @Test fun loved() = page(Leaf.Loved)
    @Test fun words() = page(Leaf.Words)
    @Test fun outro() = page(Leaf.Outro)

    @Test
    @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun coverJapanese() = page(Leaf.Cover, name = "cover-ja")

    @Test
    @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun mapJapanese() = page(Leaf.Map, name = "map-ja")

    @Test
    @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun monthsJapanese() = page(Leaf.Months, name = "months-ja")

    @Test
    fun cardOnPlaces() {
        val list = object : PlacesListActions {
            override fun setTab(tab: PlacesTab) {}
            override fun setQuery(query: String) {}
            override fun setFilter(category: PlaceCategory?) {}
            override fun setOrder(order: PlaceOrder) {}
            override fun findHere() {}
            override fun setOnMap(onMap: Boolean) {}
            override fun refresh() {}
        }
        val state = PlacesListUiState(all = Samples.places, space = Samples.space, today = LocalDate.of(2027, 1, 2))
        compose.setContent {
            SamFranTheme { PlacesListScreen(state, list, {}, {}, recap = { WrappedCard(2026, emptyList()) {} }) }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/wrapped-card.png")
    }
}

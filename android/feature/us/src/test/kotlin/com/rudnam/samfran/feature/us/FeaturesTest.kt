package com.rudnam.samfran.feature.us

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.rudnam.samfran.core.data.InviteLinkMade
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.Features
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.testing.FakeSpaceRepository
import com.rudnam.samfran.core.testing.MainDispatcherRule
import com.rudnam.samfran.core.testing.Samples
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** The setup after signing up, and Us › Features, at phone size, into build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h900dp-xxhdpi")
class FeaturesScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { SamFranTheme(darkTheme = dark) { content() } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/us-$name.png")
    }

    private val actions = object : FeaturesActions {
        override fun setFeatures(shifts: Boolean?, ride: Boolean?, locks: Boolean?, after: (Space) -> Unit) {}
        override fun createInviteLink() {}
        override fun cancelInviteLink() {}
    }

    private val newSpace = Samples.spaceAlone.copy(features = Features(shifts = false, ride = true, locks = false), setUp = false)

    @Test
    fun setup() = shot("setup") { SetupContent(FeaturesUiState(space = newSpace), actions, {}, {}, {}) }

    @Test
    @Config(qualifiers = "ja-w411dp-h900dp-xxhdpi")
    fun setupJapanese() = shot("setup-ja") { SetupContent(FeaturesUiState(space = newSpace), actions, {}, {}, {}) }

    @Test
    fun setupInvite() = shot("setup-invite") {
        SetupContent(
            FeaturesUiState(space = newSpace, invite = InviteLinkMade("https://samfran.rudnam.com/join/k3x9", Instant.parse("9999-12-31T00:00:00Z"))),
            actions, {}, {}, {}, startOnInvite = true,
        )
    }

    @Test
    fun features() = shot("features") { FeaturesScreen(FeaturesUiState(space = Samples.space.copy(features = Features(shifts = false, ride = true, locks = true))), actions) {} }

    @Test
    fun featuresDark() = shot("features-dark", dark = true) { FeaturesScreen(FeaturesUiState(space = Samples.space), actions) {} }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FeaturesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `turning features on or off saves them and marks the space set up`() = runTest {
        val spaces = FakeSpaceRepository(Samples.spaceAlone.copy(features = Features(shifts = false, ride = true, locks = false), setUp = false))
        val vm = FeaturesViewModel(spaces)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        var saved: Space? = null
        vm.setFeatures(shifts = true) { saved = it }
        val space = spaces.spaceFlow.value!!
        assertEquals(Features(shifts = true, ride = true, locks = false), space.features)
        assertTrue(space.setUp)
        assertEquals(space, saved)
    }
}

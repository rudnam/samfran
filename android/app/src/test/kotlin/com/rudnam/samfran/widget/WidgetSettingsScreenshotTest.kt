package com.rudnam.samfran.widget

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.rudnam.samfran.core.designsystem.component.Page
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Next shift widget's settings (long-press, then its settings), into build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetSettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String, everyone: Boolean, dark: Boolean = false) {
        compose.setContent { SamFranTheme(darkTheme = dark) { Page { WidgetSettings(everyone, onEveryone = {}, onDone = {}) } } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/widget-settings-$name.png")
    }

    @Test fun off() = shot("off", everyone = false)

    @Test fun on() = shot("on", everyone = true)

    @Test
    @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun japanese() = shot("ja", everyone = true)
}

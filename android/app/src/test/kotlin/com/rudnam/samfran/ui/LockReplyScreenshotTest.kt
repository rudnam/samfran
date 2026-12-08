package com.rudnam.samfran.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.rudnam.samfran.LockReplyPopup
import com.rudnam.samfran.LockReplyRequest
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The popup from a lock request's Reply, into build/outputs/roborazzi (CI's native-screenshots). */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LockReplyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val request = LockReplyRequest(7, "Sam asks to open YouTube for 15 min", "one video", typing = false)

    @Test
    fun `the reply typed in the popup goes with Allow or Deny`() {
        val answers = mutableListOf<Pair<Boolean, String>>()
        compose.setContent {
            SamFranTheme { LockReplyPopup(request, busy = false, failed = false, onAnswer = { a, r -> answers += a to r }, onClose = {}) }
        }
        compose.onNodeWithText("Allow").performClick()
        compose.onNodeWithTag("lock-reply").performTextInput("Only 10 min")
        compose.onNodeWithText("Deny").performClick()
        assertEquals(listOf(true to "", false to "Only 10 min"), answers)
        captureScreenRoboImage("build/outputs/roborazzi/lock-reply-typed.png")
    }

    private fun shot(name: String, dark: Boolean = false, failed: Boolean = false, r: LockReplyRequest = request) {
        compose.setContent {
            SamFranTheme(darkTheme = dark) { LockReplyPopup(r, busy = false, failed = failed, onAnswer = { _, _ -> }, onClose = {}) }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/lock-reply-$name.png")
    }

    @Test
    fun light() = shot("light")

    @Test
    fun dark() = shot("dark", dark = true)

    @Test
    fun failed() = shot("failed", failed = true)

    @Test
    @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun japanese() = shot("ja", r = LockReplyRequest(7, "SamさんがYouTubeを15分開きたいそうです", "動画1本だけ", typing = false))
}

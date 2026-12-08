package com.rudnam.samfran.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rudnam.samfran.LockReplyCard
import com.rudnam.samfran.LockReplyRequest
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The popup (its card, on the dimmed screen behind it) from a lock request's Reply, into build/outputs/roborazzi (CI's native-screenshots). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LockReplyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @androidx.compose.runtime.Composable
    private fun Dimmed(content: @androidx.compose.runtime.Composable () -> Unit) =
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).padding(24.dp), contentAlignment = Alignment.Center) { content() }

    private val request = LockReplyRequest(7, "Sam asks to open YouTube for 15 min", "one video", typing = false)

    @Test
    fun `the reply typed in the popup goes with Allow or Deny`() {
        val answers = mutableListOf<Pair<Boolean, String>>()
        compose.setContent {
            SamFranTheme { Dimmed { LockReplyCard(request, busy = false, failed = false, onAnswer = { a, r -> answers += a to r }) } }
        }
        compose.onNodeWithText("Allow").performClick()
        compose.onNodeWithTag("lock-reply").performTextInput("Only 10 min")
        compose.onNodeWithText("Deny").performClick()
        assertEquals(listOf(true to "", false to "Only 10 min"), answers)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/lock-reply-typed.png")
    }

    private fun shot(name: String, dark: Boolean = false, failed: Boolean = false, r: LockReplyRequest = request) {
        compose.setContent {
            SamFranTheme(darkTheme = dark) { Dimmed { LockReplyCard(r, busy = false, failed = failed, onAnswer = { _, _ -> }) } }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/lock-reply-$name.png")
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

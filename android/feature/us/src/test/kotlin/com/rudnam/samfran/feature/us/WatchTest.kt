package com.rudnam.samfran.feature.us

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.QueueItem
import com.rudnam.samfran.core.model.SharedVideo
import com.rudnam.samfran.core.model.WatchPerson
import com.rudnam.samfran.core.model.WatchSession
import com.rudnam.samfran.core.model.WatchState
import com.rudnam.samfran.core.testing.Samples
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Watch together, at phone size, into build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h2000dp-xxhdpi")
class WatchScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()

    private val actions = object : WatchActions {
        override fun openControlSettings() { done += "control" }
        override fun openOverlaySettings() { done += "overlay" }
        override fun watchShared() { done += "watch" }
        override fun queueShared() { done += "queue" }
        override fun queueLink(text: String?) { done += "link $text" }
        override fun dismissShared() {}
        override fun join() { done += "join" }
        override fun decline() { done += "decline" }
        override fun leave() { done += "leave" }
        override fun skip() { done += "skip" }
        override fun playQueued(id: Long) { done += "play $id" }
        override fun moveUp(id: Long) { done += "up $id" }
        override fun remove(id: Long) { done += "remove $id" }
    }

    private val fran = Samples.space.members.first { it.me }.name
    private val sam = Samples.space.partner!!.name

    private val playing = WatchSession(
        seq = 3, rev = 9, videoId = "dQw4w9WgXcQ", title = "Kyoto in the snow: a slow walk", channel = "Slow Travel",
        playing = true, positionMs = 754_000, atMs = 1_000, paused = false, finished = false, startedBy = fran,
        people = listOf(WatchPerson(fran, me = true, joined = true, invited = false, ready = true), WatchPerson(sam, me = false, joined = true, invited = false, ready = true)),
    )

    private val queue = listOf(
        QueueItem(1, "aaaaaaaaaaa", "Making ramen from scratch", "Home Kitchen", sam),
        QueueItem(2, "bbbbbbbbbbb", "The quietest trains in Japan", "Rail Notes", fran),
    )

    private fun state(session: WatchSession?, queue: List<QueueItem> = this.queue, canControl: Boolean = true, canOpen: Boolean = true, shared: String? = null) = WatchUiState(
        watch = WatchState(session, queue, nowMs = 1_000),
        space = Samples.space,
        canControl = canControl,
        canOpen = canOpen,
        shared = shared,
        sharedVideo = shared?.let { SharedVideo(it, "Making ramen from scratch", "Home Kitchen") },
        serverNowMs = 1_000,
        lengthMs = 1_580_000,
    )

    private fun shot(name: String, s: WatchUiState, dark: Boolean = false) {
        compose.setContent { SamFranTheme(darkTheme = dark) { WatchScreen(s, actions, {}) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/us-watch-$name.png")
    }

    @Test
    fun playing() = shot("playing", state(playing))

    @Test
    fun playingDark() = shot("playing-dark", state(playing), dark = true)

    @Test
    fun setup() = shot("setup", state(null, emptyList(), canControl = false, canOpen = false))

    @Test
    fun invited() {
        val asked = playing.copy(
            playing = false, positionMs = 0,
            people = listOf(WatchPerson(fran, me = true, joined = false, invited = true, ready = false), WatchPerson(sam, me = false, joined = true, invited = false, ready = true)),
        )
        shot("invited", state(asked))
        compose.onNodeWithText("Join").performClick()
        assertEquals(listOf("join"), done)
    }

    @Test
    fun shareNotWatching() {
        shot("share", state(null, shared = "dQw4w9WgXcQ"))
        compose.onNodeWithText("Watch with $sam").performClick()
        assertEquals(listOf("watch"), done)
    }

    @Test
    fun shareLoading() = shot("share-loading", state(null, shared = "dQw4w9WgXcQ").copy(sharedVideo = null))

    @Test
    fun shareUnnamed() = shot("share-unnamed", state(null, shared = "dQw4w9WgXcQ").copy(sharedVideo = SharedVideo("dQw4w9WgXcQ", "", "")))

    @Test
    fun aThumbnailPlaysIt() {
        compose.setContent { SamFranTheme { WatchScreen(state(playing), actions, {}) } }
        compose.onNodeWithText("Up next").assertExists()
        compose.onAllNodesWithContentDescription("Play now")[1].performClick()
        assertEquals(listOf("play 2"), done)
    }

    @Test
    fun pasteWhileWatching() {
        compose.setContent { SamFranTheme { WatchScreen(state(playing), actions, {}, onPaste = { "https://youtu.be/ccccccccccc?si=x" }) } }
        compose.onNodeWithText("Paste a link").performClick()
        assertEquals(listOf("link https://youtu.be/ccccccccccc?si=x"), done)
    }

    @Test
    fun noLinkCopied() = shot("paste-none", state(playing).copy(noLink = true))
}

package com.rudnam.samfran

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.rudnam.samfran.core.model.Tone
import com.rudnam.samfran.core.model.WatchDid
import com.rudnam.samfran.core.model.WatchNote
import com.rudnam.samfran.core.model.WatchWait
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What's said of the other person while watching, and of a video they queued. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h300dp-xxhdpi")
class WatchPopupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun did(what: WatchDid.What, title: String = "") = WatchNote.Did(WatchDid(1, "Sam", false, what, positionMs = 500_000, title = title))

    private fun shot(name: String, note: WatchNote) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val view = WatchPopup(activity, toneOf = { Tone.B }) {}.content(note)
        val frame = FrameLayout(activity).apply { setBackgroundColor(Color.DKGRAY) }
        val wide = if ((note as? WatchNote.Did)?.did?.what == WatchDid.What.Queued) FrameLayout.LayoutParams.MATCH_PARENT else FrameLayout.LayoutParams.WRAP_CONTENT
        frame.addView(view, FrameLayout.LayoutParams(wide, FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL))
        activity.setContentView(frame)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        (frame as View).captureRoboImage("build/outputs/roborazzi/watch-popup-$name.png")
    }

    @Test
    fun ad() = shot("ad", WatchNote.Waiting("Sam", WatchWait.Ad))

    @Test
    fun queued() = shot("queued", did(WatchDid.What.Queued, "A quiet walk through Kyoto in the snow, all night long"))

    @Test
    @Config(qualifiers = "ja-w411dp-h300dp-night-xxhdpi")
    fun queuedJapaneseDark() = shot("queued-ja-dark", did(WatchDid.What.Queued, "雪の京都をゆっくり歩く"))

    @Test
    fun `says what they did`() {
        assertEquals("Sam went to 8:20", did(WatchDid.What.Moved).text(context))
        assertEquals("Sam paused", did(WatchDid.What.Paused).text(context))
        assertEquals("Sam’s video is loading", WatchNote.Waiting("Sam", WatchWait.Loading).text(context))
    }

    @Test
    fun `videos added in a row share one notification`() = runBlocking {
        val nm = context.getSystemService(NotificationManager::class.java)
        WatchNotifications.queued(context, mapOf("who" to "Sam", "title" to "Tonkatsu"))
        fun shown() = shadowOf(nm).allNotifications.single()
        assertEquals("Sam added to the queue", shown().extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Tonkatsu", shown().extras.getString(Notification.EXTRA_TEXT))
        WatchNotifications.queued(context, mapOf("who" to "Sam", "title" to "Kyoto"))
        assertEquals("Sam added 2 videos to the queue", shown().extras.getString(Notification.EXTRA_TITLE))
        assertEquals(listOf("Kyoto", "Tonkatsu"), shown().extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)!!.map { it.toString() })
    }
}

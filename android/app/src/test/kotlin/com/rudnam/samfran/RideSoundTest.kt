package com.rudnam.samfran

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.common.collect.ImmutableList
import com.rudnam.samfran.core.model.Buzz
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.IOException
import java.util.concurrent.TimeUnit

/** When and where the ride alarm's sound plays, if the buzz isn't stopped. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RideSoundTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val am = context.getSystemService(AudioManager::class.java)
    private val tone: Uri = Uri.parse("content://media/external/audio/media/7")
    private val own = DataSource.toDataSource(context, Uri.parse("android.resource://${context.packageName}/${R.raw.ride_alarm}"))
    private val players = mutableListOf<MediaPlayer>()

    @Before
    fun setUp() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(60_000, 0) }
        ShadowMediaPlayer.setCreateListener { p, _ -> players += p }
        RingtoneManager.setActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM, tone)
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    @After
    fun tearDown() = BusTripService.stopBuzz(context)

    /** What media plays on now. */
    private fun connect(type: Int) {
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        shadowOf(am).setAudioDevicesForAttributes(media, ImmutableList.of(AudioDeviceInfoBuilder.newBuilder().setType(type).build()))
    }

    private fun ring() = BusTripService.ring(context, "葵西", Buzz.Strong)

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun playing() = players.any { shadowOf(it).state == ShadowMediaPlayer.State.STARTED }

    @Test
    fun `without earphones it is out loud after 15 seconds`() {
        ring()
        pass(14_900)
        assertEquals(null, RideSound.where)
        assertFalse(playing())
        pass(200)
        assertEquals(RideSound.Where.Aloud, RideSound.where)
        assertTrue(playing())
        // Full after its rise, and still going much later.
        pass(RideSound.RISE_MS)
        assertEquals(1f, shadowOf(players.last()).leftVolume, 0.001f)
        pass(5 * 60_000)
        assertTrue(playing())
    }

    @Test
    fun `stopping the buzz first means no sound`() {
        ring()
        pass(10_000)
        BusTripService.stopBuzz(context)
        pass(60_000)
        assertTrue(players.isEmpty())
    }

    @Test
    fun `in earphones only, then out loud after 20 more seconds, and Stop ends it`() {
        connect(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        ring()
        pass(RideSound.AFTER_MS + 100)
        assertEquals(RideSound.Where.Earphones, RideSound.where)
        assertTrue(playing())
        pass(RideSound.EARPHONES_MS - 200)
        assertEquals(RideSound.Where.Earphones, RideSound.where)
        pass(200)
        assertEquals(RideSound.Where.Aloud, RideSound.where)
        assertTrue(playing())
        // Straight to full: it was already loud in the earphones.
        assertEquals(1f, shadowOf(players.last()).leftVolume, 0.001f)
        BusTripService.stopBuzz(context)
        assertEquals(null, RideSound.where)
        assertFalse(playing())
    }

    @Test
    fun `out loud at once when the earphones disconnect`() {
        connect(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        ring()
        pass(RideSound.AFTER_MS + 1_000)
        assertEquals(RideSound.Where.Earphones, RideSound.where)
        connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        pass(0)
        assertEquals(RideSound.Where.Aloud, RideSound.where)
        assertTrue(playing())
    }

    @Test
    fun `a low volume is raised for the alarm, then put back`() {
        connect(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        am.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        ring()
        pass(RideSound.AFTER_MS + 100)
        assertTrue(am.getStreamVolume(AudioManager.STREAM_MUSIC) >= am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 0.4)
        pass(RideSound.EARPHONES_MS)
        assertEquals(0, am.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertTrue(am.getStreamVolume(AudioManager.STREAM_ALARM) >= am.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 0.4)
        BusTripService.stopBuzz(context)
        assertEquals(1, am.getStreamVolume(AudioManager.STREAM_ALARM))
    }

    @Test
    fun `the app's own sound when the phone's can't be played`() {
        ShadowMediaPlayer.addException(DataSource.toDataSource(context, tone), IOException("no permission"))
        ring()
        pass(RideSound.AFTER_MS + 100)
        assertTrue(playing())
        assertEquals(own, shadowOf(players.last()).dataSource)
    }

    @Test
    fun `the app's own sound when the phone's fails part way`() {
        ring()
        pass(RideSound.AFTER_MS + 100)
        shadowOf(players.last()).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
        assertTrue(playing())
        assertEquals(own, shadowOf(players.last()).dataSource)
        assertEquals(RideSound.Where.Aloud, RideSound.where)
    }
}

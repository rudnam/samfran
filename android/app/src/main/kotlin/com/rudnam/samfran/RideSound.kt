package com.rudnam.samfran

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlin.math.ceil

/**
 * The ride alarm's sound, for when the buzz isn't stopped ([BusTripService.ring]).
 *
 * It starts [AFTER_MS] into the buzz. With earphones connected it plays only
 * in them, as media; [EARPHONES_MS] later, or as soon as they disconnect, it
 * plays out loud: as an alarm, which Android sends to the speaker even on
 * silent, and to earphones as well. Without earphones it's out loud from the
 * start. Any Bluetooth audio counts as earphones: Android can't say whether
 * it's worn, or is a speaker, but it's never the only place for long.
 *
 * Everything here runs on the main thread.
 */
internal object RideSound {
    const val AFTER_MS = 15_000L
    const val EARPHONES_MS = 20_000L

    /** How long the sound takes to rise from quiet to full. */
    const val RISE_MS = 8_000L
    private const val QUIET = 0.1f

    /** The least of the phone's volume the alarm plays at; lower is raised to it, then put back. */
    private const val LEAST_VOLUME = 0.4f

    enum class Where { Earphones, Aloud }

    /** Where the sound plays now; null while it doesn't. */
    var where: Where? = null
        private set

    /** The volume raised for the alarm: its stream, what it was, and what it was raised to. */
    private class Raised(val stream: Int, val from: Int, val to: Int)

    private val main = Handler(Looper.getMainLooper())
    private val timer = Any()
    private val steps = Any()
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var raised: Raised? = null
    private var devices: AudioDeviceCallback? = null
    private var noisy: BroadcastReceiver? = null

    private val earphoneTypes = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
    )

    private fun attributes(where: Where): AudioAttributes = AudioAttributes.Builder()
        .setUsage(if (where == Where.Aloud) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun stream(where: Where) = if (where == Where.Aloud) AudioManager.STREAM_ALARM else AudioManager.STREAM_MUSIC

    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)

    /** Whether media plays in earphones, and only there, right now. */
    private fun earphones(c: Context): Boolean {
        val am = audio(c)
        if (Build.VERSION.SDK_INT >= 33) {
            val route = am.getAudioDevicesForAttributes(attributes(Where.Earphones))
            return route.isNotEmpty() && route.all { it.type in earphoneTypes }
        }
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in earphoneTypes }
    }

    /** The buzz has started: the sound joins in unless [stop] comes first. */
    fun schedule(c: Context) {
        val app = c.applicationContext
        stop(app)
        after(AFTER_MS) { if (earphones(app)) inEarphones(app) else aloud(app) }
    }

    fun stop(c: Context) {
        val app = c.applicationContext
        main.removeCallbacksAndMessages(timer)
        unwatch(app)
        silence(app)
        focus?.let { audio(app).abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun after(ms: Long, f: () -> Unit) {
        main.removeCallbacksAndMessages(timer)
        main.postAtTime(f, timer, SystemClock.uptimeMillis() + ms)
    }

    private fun inEarphones(app: Context) {
        after(EARPHONES_MS) { aloud(app) }
        // "Becoming noisy" comes before the sound would move to the speaker; the callback covers what doesn't send it.
        noisy = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = aloud(app)
        }.also { ContextCompat.registerReceiver(app, it, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED) }
        devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (!earphones(app)) aloud(app)
            }
        }.also { audio(app).registerAudioDeviceCallback(it, main) }
        play(app, Where.Earphones, rise = true)
    }

    private fun aloud(app: Context) {
        if (where == Where.Aloud) return
        main.removeCallbacksAndMessages(timer)
        unwatch(app)
        // Moving on from earphones, it's already loud: no quiet start again.
        play(app, Where.Aloud, rise = where == null)
    }

    private fun unwatch(app: Context) {
        noisy?.let { app.unregisterReceiver(it) }
        noisy = null
        devices?.let { audio(app).unregisterAudioDeviceCallback(it) }
        devices = null
    }

    /** What to play, best first: the phone's alarm sound, or the app's own when that can't be played (or is "None"). */
    private fun sounds(app: Context): List<Uri> = listOfNotNull(
        RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_ALARM),
        Uri.parse("android.resource://${app.packageName}/${R.raw.ride_alarm}"),
    )

    private fun play(app: Context, to: Where, rise: Boolean, from: List<Uri> = sounds(app)) {
        silence(app)
        where = to
        val am = audio(app)
        focus?.let { am.abandonAudioFocusRequest(it) }
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes(to)).build()
            .also { am.requestAudioFocus(it) }
        raise(app, stream(to))
        for ((i, uri) in from.withIndex()) {
            val p = MediaPlayer()
            try {
                p.setAudioAttributes(attributes(to))
                p.setDataSource(app, uri)
                p.isLooping = true
                val start = if (rise) QUIET else 1f
                p.setVolume(start, start)
                // Failing while it plays: the next sound.
                p.setOnErrorListener { failed, _, _ ->
                    if (player === failed) play(app, to, rise = false, from = from.drop(i + 1))
                    true
                }
                p.prepare()
                p.start()
                player = p
                if (rise) rise(p)
                return
            } catch (e: Exception) {
                p.release()
            }
        }
    }

    private fun rise(p: MediaPlayer) {
        val now = SystemClock.uptimeMillis()
        val n = 16
        for (i in 1..n) {
            val v = QUIET + (1f - QUIET) * i / n
            main.postAtTime({ if (player === p) p.setVolume(v, v) }, steps, now + RISE_MS * i / n)
        }
    }

    private fun raise(app: Context, stream: Int) {
        val am = audio(app)
        val now = am.getStreamVolume(stream)
        val least = ceil(am.getStreamMaxVolume(stream) * LEAST_VOLUME).toInt()
        if (now >= least) return
        try {
            am.setStreamVolume(stream, least, 0)
            raised = Raised(stream, now, least)
        } catch (e: SecurityException) {
            // Do Not Disturb can refuse it: play at the volume there is.
        }
    }

    /** Stops the player and puts the volume back. */
    private fun silence(app: Context) {
        main.removeCallbacksAndMessages(steps)
        player?.release()
        player = null
        raised?.let { r ->
            val am = audio(app)
            // Not if it was changed meanwhile; nor when the earphones have gone, as the media volume is then the speaker's.
            val same = am.getStreamVolume(r.stream) == r.to && (r.stream != AudioManager.STREAM_MUSIC || earphones(app))
            try {
                if (same) am.setStreamVolume(r.stream, r.from, 0)
            } catch (e: SecurityException) {
                // Do Not Disturb came on: it stays raised.
            }
        }
        raised = null
        where = null
    }
}

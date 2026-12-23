package com.rudnam.samfran.core.data

import android.os.SystemClock
import com.rudnam.samfran.core.common.ApplicationScope
import com.rudnam.samfran.core.common.Dispatcher
import com.rudnam.samfran.core.common.SamFranDispatchers
import com.rudnam.samfran.core.model.SharedVideo
import com.rudnam.samfran.core.model.WatchState
import com.rudnam.samfran.core.model.WatchWait
import com.rudnam.samfran.core.network.SamFranNetwork
import com.rudnam.samfran.core.network.WatchEvents
import com.rudnam.samfran.core.network.model.NetworkWatchState
import com.rudnam.samfran.core.network.model.asModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watch together (internal/watch): the session and the queue. [live] keeps
 * the server's stream open while anyone collects it, and every answer and
 * event updates [state]. [serverNow] is the server's clock as best the
 * phone can tell, for where a playing video is.
 */
interface WatchRepository {
    val state: StateFlow<WatchState?>

    /** The state each time it changes, for as long as it's collected. */
    val live: Flow<WatchState>

    fun serverNow(): Long

    suspend fun refresh(): Outcome<WatchState>

    /** A video's title and channel, to name one shared from YouTube. */
    suspend fun video(videoId: String): Outcome<SharedVideo>

    /** Which video YouTube is showing, from what it says of it: its title, channel and length. Fails when none is certain. */
    suspend fun find(title: String, channel: String?, durationMs: Long): Outcome<SharedVideo>

    /** Plays [videoId] for both of you from [positionMs]: a new session (inviting the other person), or the next video of this one. */
    suspend fun start(videoId: String, positionMs: Long): Outcome<WatchState>

    /** Plays a queued video now. */
    suspend fun startQueued(id: Long): Outcome<WatchState>

    suspend fun join(): Outcome<WatchState>

    suspend fun decline(): Outcome<WatchState>

    suspend fun leave(): Outcome<WatchState>

    suspend fun control(seq: Long, playing: Boolean, positionMs: Long): Outcome<WatchState>

    /** This phone has video [seq] ready to play, or doesn't, and [why]. */
    suspend fun ready(seq: Long, ready: Boolean, why: WatchWait? = null): Outcome<WatchState>

    /** Video [seq] ended, or this person [skipped] it: on to the next in the queue. */
    suspend fun next(seq: Long, skipped: Boolean): Outcome<WatchState>

    suspend fun queue(videoId: String): Outcome<WatchState>

    suspend fun unqueue(id: Long): Outcome<WatchState>

    suspend fun moveUp(id: Long): Outcome<WatchState>
}

@Singleton
internal class ServerWatchRepository @Inject constructor(
    private val network: SamFranNetwork,
    events: WatchEvents,
    @Dispatcher(SamFranDispatchers.IO) private val io: CoroutineDispatcher,
    @ApplicationScope scope: CoroutineScope,
) : WatchRepository {
    private val current = MutableStateFlow<WatchState?>(null)
    override val state: StateFlow<WatchState?> = current.asStateFlow()

    /** The server's clock minus this phone's (elapsed), from the latest answer. */
    @Volatile private var offset: Long? = null

    override val live: Flow<WatchState> = events.stream()
        .map(::take)
        .catch { /* signed out: the app goes back to signing in */ }
        .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000), replay = 1)

    override fun serverNow(): Long {
        val now = SystemClock.elapsedRealtime()
        return now + (offset ?: (System.currentTimeMillis() - now))
    }

    private fun take(n: NetworkWatchState): WatchState {
        val s = n.asModel()
        // The answer left the server a moment ago: this is a little behind, never ahead.
        if (s.nowMs > 0) offset = s.nowMs - SystemClock.elapsedRealtime()
        // An answer and an event can cross: an older state of the same video doesn't replace a newer one.
        val old = current.value?.session
        val new = s.session
        val stale = old != null && new != null && new.seq == old.seq && new.videoId == old.videoId && new.rev < old.rev
        current.value = if (stale) s.copy(session = old) else s
        return current.value ?: s
    }

    private suspend fun call(block: suspend () -> NetworkWatchState) = outcome(io) { take(block()) }

    override suspend fun refresh() = call { network.watch() }

    override suspend fun video(videoId: String) = outcome(io) { network.watchVideo(videoId).asModel() }
    override suspend fun find(title: String, channel: String?, durationMs: Long) =
        outcome(io) { network.watchFind(title, channel.orEmpty(), durationMs).asModel() }

    override suspend fun start(videoId: String, positionMs: Long) = call { network.watchStart(videoId, positionMs.coerceAtLeast(0)) }

    override suspend fun startQueued(id: Long) = call { network.watchStartQueued(id) }

    override suspend fun join() = call { network.watchJoin() }

    override suspend fun decline() = call { network.watchDecline() }

    override suspend fun leave() = call { network.watchLeave() }

    override suspend fun control(seq: Long, playing: Boolean, positionMs: Long) = call { network.watchControl(seq, playing, positionMs.coerceAtLeast(0)) }

    override suspend fun ready(seq: Long, ready: Boolean, why: WatchWait?) = call { network.watchReady(seq, ready, why?.wire) }

    override suspend fun next(seq: Long, skipped: Boolean) = call { network.watchNext(seq, skipped) }

    override suspend fun queue(videoId: String) = call { network.queueAdd(videoId) }

    override suspend fun unqueue(id: Long) = call { network.queueRemove(id) }

    override suspend fun moveUp(id: Long) = call { network.queueUp(id) }
}

/**
 * The phone's side of watching together (the app's WatchService): reading
 * and steering YouTube needs notification access, and opening the next video
 * by itself needs "display over other apps".
 */
interface WatchPlayer {
    /** Notification access: without it nothing can be kept in step. */
    val canControl: StateFlow<Boolean>

    /** "Display over other apps": the next video opens by itself. */
    val canOpen: StateFlow<Boolean>

    /** The playing video's length, as this phone's YouTube says it; 0 when not known. */
    val lengthMs: StateFlow<Long>

    /** Reads what's allowed again (the person may have just changed them in Settings). */
    fun check()

    fun openControlSettings()

    fun openOverlaySettings()

    /** Keeps this phone's YouTube in step for as long as this person is in the session. */
    fun begin()

    /** Brings YouTube to the front, as it is (the video she shared is still on it). */
    fun showYouTube()

    /** The queue is on screen: its notification of added videos goes. */
    fun queueSeen()
}

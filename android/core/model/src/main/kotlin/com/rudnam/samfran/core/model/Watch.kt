package com.rudnam.samfran.core.model

import java.net.URI
import kotlin.math.abs

/** Watching YouTube together (internal/watch): what's playing for the two of you, and the queue. */
data class WatchState(
    /** Null while nobody is watching. */
    val session: WatchSession?,
    val queue: List<QueueItem>,
    /** The server's clock when it said this (Unix ms). */
    val nowMs: Long,
)

data class WatchSession(
    /** Which video of the session; changes whenever the video does. */
    val seq: Long,
    val rev: Long,
    val videoId: String,
    val title: String,
    val channel: String,
    /** Moving: it was at [positionMs] at [atMs] (server time). Otherwise it's still at [positionMs]. */
    val playing: Boolean,
    val positionMs: Long,
    val atMs: Long,
    /** Someone paused it. Neither playing nor paused: it's waiting for someone to be ready. */
    val paused: Boolean,
    /** It ended with nothing queued after it. */
    val finished: Boolean,
    val startedBy: String,
    val people: List<WatchPerson>,
) {
    /** Where the video is at [serverNowMs]. */
    fun positionAt(serverNowMs: Long): Long = if (playing) positionMs + (serverNowMs - atMs).coerceAtLeast(0) else positionMs

    val me: WatchPerson? get() = people.firstOrNull { it.me }

    /** The other person, joined or invited. */
    val partner: WatchPerson? get() = people.firstOrNull { !it.me }

    /** Waiting for someone, not paused by anyone. */
    val waiting: Boolean get() = !playing && !paused && !finished

    /** Whom it's waiting for: invited and not in yet, or in and not ready. */
    val waitingFor: List<WatchPerson> get() = if (waiting) people.filter { it.invited || (it.joined && !it.ready) } else emptyList()
}

data class WatchPerson(
    val name: String,
    val me: Boolean,
    val joined: Boolean,
    val invited: Boolean,
    val ready: Boolean,
)

/** A video shared from YouTube, named before it's watched or queued; [title] and [channel] are "" when YouTube didn't say. */
data class SharedVideo(val videoId: String, val title: String, val channel: String)

data class QueueItem(
    val id: Long,
    val videoId: String,
    /** "" when YouTube didn't say (a private video): the apps call it a YouTube video. */
    val title: String,
    val channel: String,
    /** Who queued it; "" if they've left. */
    val addedBy: String,
)

/** YouTube's links, and opening a video at a time. */
object YouTube {
    const val PACKAGE = "com.google.android.youtube"

    private val link = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val id = Regex("""^[A-Za-z0-9_-]{11}$""")

    /** The video in text shared from YouTube ("https://youtu.be/ID?si=…", or a watch, shorts or live link), or null. */
    fun videoId(text: String?): String? {
        if (text.isNullOrBlank()) return null
        for (m in link.findAll(text)) {
            val u = runCatching { URI(m.value.trim()) }.getOrNull() ?: continue
            val host = u.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: continue
            val path = u.path.orEmpty().trim('/')
            val found = when (host) {
                "youtu.be" -> path.substringBefore('/')
                "youtube.com", "music.youtube.com" -> when {
                    path == "watch" -> query(u, "v")
                    path.startsWith("shorts/") || path.startsWith("live/") || path.startsWith("embed/") -> path.substringAfter('/').substringBefore('/')
                    else -> null
                }
                else -> null
            }
            if (found != null && id.matches(found)) return found
        }
        return null
    }

    private fun query(u: URI, key: String): String? = u.rawQuery.orEmpty().split('&')
        .map { it.split('=', limit = 2) }
        .firstOrNull { it.size == 2 && it[0] == key }?.get(1)

    /** The link that opens [videoId] at [positionMs] in YouTube. */
    fun watchUrl(videoId: String, positionMs: Long): String {
        val s = positionMs / 1000
        return if (s > 0) "https://www.youtube.com/watch?v=$videoId&t=${s}s" else "https://www.youtube.com/watch?v=$videoId"
    }
}

/** "3:10", "1:02:05". */
fun formatPlayTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** What this phone's YouTube is doing, as its player tells it. */
data class PlayerSnapshot(
    /** The video's title, as YouTube shows it; null before it has one. */
    val title: String?,
    val playing: Boolean,
    val buffering: Boolean,
    /** Stopped, or nothing loaded yet. */
    val stopped: Boolean,
    val positionMs: Long,
    /** 0 when not known. */
    val durationMs: Long,
)

/** What the phone does to its YouTube, or tells the server. */
sealed interface WatchAction {
    data class Open(val videoId: String, val positionMs: Long) : WatchAction
    data object Play : WatchAction
    data object Pause : WatchAction
    data class Seek(val positionMs: Long) : WatchAction

    /** Its person played, paused or moved the video. */
    data class Report(val seq: Long, val playing: Boolean, val positionMs: Long) : WatchAction

    /** Its YouTube has the video loaded (or is loading it again). */
    data class Ready(val seq: Long, val ready: Boolean) : WatchAction

    /** The video ended: on to the next in the queue. */
    data class Next(val seq: Long) : WatchAction
}

/**
 * Keeps one phone's YouTube in step with the session. [step] is called with
 * the session and what YouTube is doing, whenever either changes and every
 * second, and says what to do. It tells its own commands from its person's
 * taps by when they come: what YouTube does within [SETTLE_MS] of a command
 * is taken as that command's doing.
 */
class WatchSync {
    private var seq = 0L
    private var openedAt = 0L
    private var titleAtOpen: String? = null
    private var loaded = false
    private var readySent = false
    private var nextSent = false
    private var commandedAt = Long.MIN_VALUE / 2
    private var bufferingSince = 0L
    private var lastRev = -1L

    /** The player at the last look, to tell her own taps from YouTube not following a command. */
    private var lastPlaying: Boolean? = null
    private var lastPosition = 0L
    private var lastLook = 0L

    /** Plays sent that YouTube hasn't followed. */
    private var playTries = 0

    /**
     * [serverNowMs]: the server's clock now, as best this phone can tell;
     * [nowMs]: this phone's clock (elapsed), for its own timings.
     */
    fun step(session: WatchSession, player: PlayerSnapshot?, serverNowMs: Long, nowMs: Long): List<WatchAction> {
        val out = mutableListOf<WatchAction>()
        val target = session.positionAt(serverNowMs)
        // What the player did since the last look.
        val was = lastPlaying
        val wasAt = lastPosition
        val elapsed = nowMs - lastLook
        if (player != null) {
            lastPlaying = player.playing
            lastPosition = player.positionMs
            lastLook = nowMs
        }
        if (session.seq != seq) {
            seq = session.seq
            playTries = 0
            loaded = false
            readySent = false
            nextSent = false
            bufferingSince = 0
            // Already showing it (she shared the video she's watching): no need to open it again.
            if (player != null && session.title.isNotEmpty() && sameTitle(player.title, session.title) && !player.stopped) {
                loaded = true
                readySent = true
                command(nowMs)
                if (player.playing && !session.playing) out += WatchAction.Pause
                if (abs(player.positionMs - target) > SEEK_MS) out += WatchAction.Seek(target)
                out += WatchAction.Ready(seq, true)
                return out
            } else {
                openedAt = nowMs
                titleAtOpen = player?.title
                command(nowMs)
                out += WatchAction.Open(session.videoId, target)
                return out
            }
        }
        if (player == null) return out
        val settling = nowMs - commandedAt < SETTLE_MS

        if (!loaded) {
            loaded = isLoaded(session, player, nowMs)
            if (!loaded) {
                // Opened but YouTube hasn't shown it: open it again.
                if (nowMs - openedAt > REOPEN_MS) {
                    openedAt = nowMs
                    command(nowMs)
                    out += WatchAction.Open(session.videoId, target)
                }
                return out
            }
            command(nowMs)
            if (!session.playing && player.playing) out += WatchAction.Pause
            if (abs(player.positionMs - target) > SEEK_MS) out += WatchAction.Seek(target)
            out += WatchAction.Ready(seq, true)
            readySent = true
            return out
        }

        // It ended: on to the next video (once).
        // Closing the video isn't its end: only reaching it, or YouTube moving on to another.
        val ended = (player.durationMs > 0 && player.positionMs >= player.durationMs - END_MS && !player.buffering) ||
            (session.title.isNotEmpty() && player.title != null && !sameTitle(player.title, session.title))
        if (ended && !settling) {
            if (!nextSent && !session.finished) {
                nextSent = true
                out += WatchAction.Next(seq)
            }
            if (player.playing && session.title.isNotEmpty() && !sameTitle(player.title, session.title)) {
                // YouTube's autoplay moved on to a video of its own choosing.
                command(nowMs)
                out += WatchAction.Pause
            }
            return out
        }

        // Loading again in the middle: everyone waits until it's back.
        if (player.buffering) {
            if (bufferingSince == 0L) bufferingSince = nowMs
            if (readySent && nowMs - bufferingSince > BUFFERING_MS) {
                readySent = false
                out += WatchAction.Ready(seq, false)
            }
            return out
        }
        bufferingSince = 0
        if (!readySent) {
            readySent = true
            out += WatchAction.Ready(seq, true)
        }

        // Its person's own tap: told to the server, which tells the other phone. Only
        // a change the player made by itself counts: one that hasn't followed a
        // command (YouTube in the background, slow to play) is commanded again.
        val newRev = session.rev != lastRev
        lastRev = session.rev
        if (!settling && !newRev && was != null) {
            val toldPlaying = session.playing || session.waiting
            val tapped = player.playing != was
            if (tapped && player.playing != toldPlaying && !(session.waiting && !player.playing)) {
                out += WatchAction.Report(seq, player.playing, player.positionMs)
                command(nowMs)
                return out
            }
            // Moved: further than playing since the last look could take it.
            val played = if (was || player.playing) elapsed else 0
            val moved = player.positionMs < wasAt - MOVED_MS || player.positionMs > wasAt + played + MOVED_MS
            if (moved && abs(player.positionMs - target) > MOVED_MS) {
                // Moving the video doesn't pause it, nor start it.
                out += WatchAction.Report(seq, toldPlaying || player.playing, player.positionMs)
                command(nowMs)
                return out
            }
        }

        // Follow the session (YouTube is still taking the last command while settling).
        if (settling) return out
        if (session.playing && !player.playing) {
            command(nowMs)
            if (++playTries > PLAY_TRIES) {
                // YouTube isn't taking Play (in the background): open the video, which brings it to the front.
                playTries = 0
                out += WatchAction.Open(session.videoId, target)
                return out
            }
            out += WatchAction.Play
        } else if (!session.playing && player.playing) {
            command(nowMs)
            out += WatchAction.Pause
        }
        if (session.playing == player.playing) playTries = 0
        if (abs(player.positionMs - target) > SEEK_MS) {
            command(nowMs)
            out += WatchAction.Seek(target)
        }
        return out
    }

    private fun command(nowMs: Long) {
        commandedAt = nowMs
    }

    /** YouTube shows the video: its title, or (when YouTube didn't say what it's called) a new one since opening. */
    private fun isLoaded(session: WatchSession, player: PlayerSnapshot, nowMs: Long): Boolean {
        if (player.buffering || player.stopped) return false
        if (session.title.isNotEmpty()) return sameTitle(player.title, session.title)
        return player.title != null && player.title != titleAtOpen && nowMs - openedAt > SETTLE_MS
    }

    companion object {
        /** How far apart the two may drift before one is moved. */
        const val SEEK_MS = 1_500L

        /** How far a person must move the video for it to count as their move, not drift. */
        const val MOVED_MS = 4_000L

        /** How long after a command YouTube's changes are taken as its doing. */
        const val SETTLE_MS = 2_000L

        /** How long loading again lasts before the other phone waits for it. */
        const val BUFFERING_MS = 1_000L

        /** How long YouTube may take to show a video before it's opened again. */
        const val REOPEN_MS = 20_000L

        /** Plays sent before the video is opened again instead. */
        const val PLAY_TRIES = 2

        /** How close to the end counts as the end. */
        const val END_MS = 1_000L

        fun sameTitle(a: String?, b: String?): Boolean =
            a != null && b != null && a.trim().equals(b.trim(), ignoreCase = true)
    }
}

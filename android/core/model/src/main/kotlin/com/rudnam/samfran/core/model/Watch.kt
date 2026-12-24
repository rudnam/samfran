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
    /** The latest thing someone did; null before anyone has. */
    val did: WatchDid? = null,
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
    /** Why they're in but not ready; null when they are, or the server doesn't say. */
    val why: WatchWait? = null,
)

/** Why a phone isn't ready; [wire] is what the server calls it. */
enum class WatchWait(val wire: String) {
    Loading("loading"),
    Ad("ad"),

    /** Its person opened another video in YouTube. */
    Elsewhere("elsewhere"),
    ;

    companion object {
        fun of(wire: String): WatchWait? = entries.firstOrNull { it.wire == wire }
    }
}

/** Something one of you did in the session. [id] goes up with each. */
data class WatchDid(
    val id: Long,
    val who: String,
    val me: Boolean,
    /** Null: something this build doesn't know. */
    val what: What?,
    /** Where a moved video was, before the first of several moves in a row, and where it is now. */
    val fromMs: Long = 0,
    val positionMs: Long = 0,
    /** What was queued. */
    val videoId: String = "",
    val title: String = "",
) {
    enum class What(val wire: String) {
        Paused("paused"),
        Moved("moved"),
        Skipped("skipped"),
        Started("started"),
        Joined("joined"),
        Left("left"),
        Queued("queued"),
        ;

        companion object {
            fun of(wire: String): What? = entries.firstOrNull { it.wire == wire }
        }
    }
}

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

    /** The video's picture, 16:9 and 320 wide; every video has one. */
    fun thumbnail(videoId: String): String = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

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

/** "6:12 / 16:20", or only where it is when [lengthMs] isn't known (0). */
fun formatPlayTime(ms: Long, lengthMs: Long): String =
    if (lengthMs > 0) formatPlayTime(ms.coerceAtMost(lengthMs)) + " / " + formatPlayTime(lengthMs) else formatPlayTime(ms)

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
    /** The video's channel, as YouTube shows it; null when it doesn't say. */
    val artist: String? = null,
)

/** What the phone does to its YouTube, or tells the server. */
sealed interface WatchAction {
    data class Open(val videoId: String, val positionMs: Long) : WatchAction
    data object Play : WatchAction
    data object Pause : WatchAction
    data class Seek(val positionMs: Long) : WatchAction

    /** Its person played, paused or moved the video. */
    data class Report(val seq: Long, val playing: Boolean, val positionMs: Long) : WatchAction

    /** Its YouTube has the video loaded, or doesn't any more, and [why]. */
    data class Ready(val seq: Long, val ready: Boolean, val why: WatchWait? = null) : WatchAction

    /** The video ended: on to the next in the queue. */
    data class Next(val seq: Long) : WatchAction

    /**
     * Its person opened another video in YouTube mid-way: offer to play it for both.
     * YouTube says only its title, channel and length; the server finds which video it is.
     * It was at [positionMs] at [atMs] (this phone's clock, elapsed).
     */
    data class Elsewhere(val title: String, val channel: String?, val durationMs: Long, val positionMs: Long, val atMs: Long) : WatchAction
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

    /**
     * What this phone's YouTube calls the video: learnt once it shows it, as
     * YouTube may show a title translated to the phone's language, not the
     * one the server looked up.
     */
    private var localTitle: String? = null
    private var loaded = false
    private var readySent = false

    /** When the next video was last asked for: asked again after [RETRY_MS], as the asking may be lost. */
    private var nextAt = Long.MIN_VALUE / 2

    /** The last [WatchAction.Ready] told, and when: told again while the server says otherwise. */
    private var told: WatchAction.Ready? = null
    private var toldAt = 0L

    /** Since when YouTube has been at the end of what it says is the video; 0 when it isn't. */
    private var endSince = 0L
    private var bufferingSince = 0L

    /** The last command sent to YouTube, and what it should make the player do. */
    private var commandedAt = Long.MIN_VALUE / 2
    private var expectPlaying: Boolean? = null
    private var seekedAt = Long.MIN_VALUE / 2
    private var driftSeekedAt = Long.MIN_VALUE / 2

    /** Plays sent that YouTube hasn't followed. */
    private var playTries = 0

    /** The player at the last look, to tell her own taps from YouTube not following a command. */
    private var lastPlaying: Boolean? = null
    private var lastPosition = 0L
    private var lastLook = 0L

    /** Where the session's video was at the last look while YouTube showed it, to tell its end from her opening another. */
    private var ownPosition = 0L
    private var ownDuration = 0L

    /** The video's length: the longest YouTube has said while on it. Shorter than that is an ad playing. */
    private var videoDuration = 0L

    /** The session's video's length (never an ad's); 0 until YouTube has said it. */
    val lengthMs: Long get() = videoDuration

    /** She played or paused it herself: what to, and when, until it's told or undone. */
    private var tapTo: Boolean? = null
    private var tapAt = 0L

    /** A report sent and not yet back from the server: [reportedRev] is the session it was made against. */
    private var reportedAt = Long.MIN_VALUE / 2
    private var reportedRev = -1L

    /** YouTube isn't on the video (an ad, or she opened another): the others were told to wait. */
    private var away = false

    /** The other video she opened that was offered to play for both, so it's offered once. */
    private var offered: String? = null

    /**
     * [serverNowMs]: the server's clock now, as best this phone can tell;
     * [nowMs]: this phone's clock (elapsed), for its own timings.
     */
    fun step(session: WatchSession, player: PlayerSnapshot?, serverNowMs: Long, nowMs: Long): List<WatchAction> {
        val out = look(session, player, serverNowMs, nowMs)
        val ready = out.filterIsInstance<WatchAction.Ready>().lastOrNull()
        if (ready != null) {
            told = ready
            toldAt = nowMs
            return out
        }
        // What was told never reached the server (a request lost on the way), and it would wait for good.
        val last = told ?: return out
        val heard = session.me?.ready ?: return out
        if (player == null || last.seq != session.seq || heard == last.ready || nowMs - toldAt < RETRY_MS) return out
        toldAt = nowMs
        return out + last
    }

    private fun look(session: WatchSession, player: PlayerSnapshot?, serverNowMs: Long, nowMs: Long): List<WatchAction> {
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
            loaded = false
            readySent = false
            nextAt = Long.MIN_VALUE / 2
            endSince = 0
            bufferingSince = 0
            playTries = 0
            tapTo = null
            away = false
            ownPosition = 0
            ownDuration = 0
            videoDuration = 0
            localTitle = null
            offered = null
            reportedAt = Long.MIN_VALUE / 2
            // Already showing it (she shared the video she's watching): no need to open it again.
            if (player != null && session.title.isNotEmpty() && sameTitle(player.title, session.title) && !player.stopped) {
                loaded = true
                localTitle = player.title
                readySent = true
                command(nowMs)
                if (player.playing && !session.playing) pause(out)
                if (abs(player.positionMs - target) > SEEK_MS) seek(out, target, nowMs)
                out += WatchAction.Ready(seq, true)
            } else {
                open(out, session, target, nowMs)
                titleAtOpen = player?.title
            }
            return out
        }
        if (player == null) return out
        val settling = nowMs - commandedAt < SETTLE_MS

        if (!loaded) {
            loaded = isLoaded(session, player, target, nowMs)
            if (!loaded) {
                // Opened but YouTube hasn't shown it: open it again.
                if (nowMs - openedAt > REOPEN_MS) open(out, session, target, nowMs)
                return out
            }
            command(nowMs)
            if (!session.playing && player.playing) pause(out)
            if (abs(player.positionMs - target) > SEEK_MS) seek(out, target, nowMs)
            out += WatchAction.Ready(seq, true)
            readySent = true
            return out
        }

        // Which video YouTube is on. Its name missing (between videos) says nothing.
        if (player.title == null) return out
        val showing = sameTitle(player.title, localTitle ?: session.title)
        if (showing && player.durationMs > videoDuration) videoDuration = player.durationMs
        // An ad (Premium Lite has some): YouTube says the ad's length and where it is in the ad.
        val inAd = showing && player.durationMs > 0 && videoDuration - player.durationMs > AD_GAP_MS
        if (showing && !inAd) {
            ownPosition = player.positionMs
            ownDuration = player.durationMs
        }

        // It ended: reached its end, or YouTube's autoplay moved on from its end. On to the next video, once.
        val reachedEnd = showing && !inAd && player.durationMs > 0 && player.positionMs >= player.durationMs - END_MS && !player.buffering
        val autoplayed = !showing && ownDuration > 0 && ownPosition >= ownDuration - AUTOPLAY_MS
        // The session is well before the end: the other person plays it again, or she moved to the end
        // herself (told as her move below, and then it is the end).
        val length = if (reachedEnd) player.durationMs else ownDuration
        val replayed = target < length - minOf(REPLAY_MS, length / 2)
        endSince = if (!reachedEnd) 0 else if (endSince == 0L) nowMs else endSince
        if (autoplayed && replayed) {
            // YouTube has gone on to another video: back to this one.
            if (nowMs - openedAt > REOPEN_MS) open(out, session, target, nowMs)
            return out
        }
        // An ad before the video looks like a short video: YouTube says only the ad's length so far. After
        // an ad the video comes, so what could be one must stay at its end.
        if (reachedEnd && !replayed && videoDuration <= AD_MAX_MS && nowMs - endSince < END_HOLD_MS) return out
        if ((reachedEnd && !replayed || autoplayed) && !settling) {
            if (nowMs - nextAt >= RETRY_MS && !session.finished) {
                nextAt = nowMs
                out += WatchAction.Next(seq)
            }
            if (autoplayed && player.playing) {
                command(nowMs)
                pause(out)
            }
            return out
        }

        // An ad, or another video she opened mid-way: the others wait for her, as for loading,
        // and her YouTube is left alone until it's back on the video.
        if (!showing || inAd) {
            if (!away) {
                away = true
                tapTo = null
                if (readySent) {
                    readySent = false
                    out += WatchAction.Ready(seq, false, if (inAd) WatchWait.Ad else WatchWait.Elsewhere)
                }
            }
            // Another video (not an ad, nor autoplay's: that is the end above), once YouTube says its length.
            if (!showing && player.durationMs > 0 && player.title != offered) {
                offered = player.title
                out += WatchAction.Elsewhere(player.title, player.artist, player.durationMs, player.positionMs, nowMs)
            }
            return out
        }
        if (away) {
            // Back on it: ready again, and the jump back from the ad isn't taken as her move.
            away = false
            command(nowMs)
            seekedAt = nowMs
            readySent = true
            out += WatchAction.Ready(seq, true)
            return out
        }

        // Loading again in the middle: once it's long, everyone waits until it's back.
        if (player.buffering) {
            if (bufferingSince == 0L) bufferingSince = nowMs
            if (readySent && nowMs - bufferingSince > BUFFERING_MS) {
                readySent = false
                out += WatchAction.Ready(seq, false, WatchWait.Loading)
            }
            return out
        }
        bufferingSince = 0
        if (!readySent) {
            readySent = true
            out += WatchAction.Ready(seq, true)
        }


        // Her own play or pause: a change the player made that isn't the one just commanded.
        // A pause is told once it has held a moment (scrubbing pauses for an instant).
        // YouTube following the last play or pause sent, however slowly, isn't hers.
        val followed = expectPlaying == player.playing && nowMs - commandedAt < EXPECT_MS
        if (was != null && player.playing != was && !followed) {
            tapTo = player.playing
            tapAt = nowMs
        }
        tapTo?.let { to ->
            // Playing while waiting for the other phone is told too: the server plays without a phone stuck for long.
            if (to != player.playing || to == session.playing || (session.waiting && !to)) {
                tapTo = null
            } else if (to || nowMs - tapAt >= PAUSE_HOLD_MS) {
                tapTo = null
                report(out, session, to, player.positionMs, nowMs)
                return out
            }
        }

        // Her own move (a double tap, the bar): further than playing since the last look could take it.
        val played = if (was == true || player.playing) elapsed else 0
        val moved = was != null && nowMs - seekedAt >= SETTLE_MS &&
            (player.positionMs < wasAt - MOVED_MS || player.positionMs > wasAt + played + MOVED_MS)
        if (moved) {
            // Moving the video doesn't pause it, nor start it.
            report(out, session, (!session.paused && !session.finished) || player.playing, player.positionMs, nowMs)
            return out
        }

        // Follow the session: not while YouTube is still taking the last command, a pause of hers
        // is being held, or the server hasn't yet answered what she did.
        val reportPending = nowMs - reportedAt < REPORT_WAIT_MS && session.rev == reportedRev
        if (settling || tapTo != null || reportPending) return out
        if (session.playing && !player.playing) {
            command(nowMs)
            if (++playTries > PLAY_TRIES) {
                // YouTube isn't taking Play (in the background): open the video, which brings it to the front.
                playTries = 0
                open(out, session, target, nowMs)
                return out
            }
            expectPlaying = true
            out += WatchAction.Play
        } else if (!session.playing && player.playing) {
            command(nowMs)
            pause(out)
        }
        if (session.playing == player.playing) playTries = 0
        // Far off (the other person moved it): at once. A little (drift): now and then, as
        // YouTube lands where it can, which may never be closer than this.
        val off = abs(player.positionMs - target)
        if (off > MOVED_MS || (off > SEEK_MS && nowMs - driftSeekedAt >= DRIFT_EVERY_MS)) {
            if (off <= MOVED_MS) driftSeekedAt = nowMs
            command(nowMs)
            seek(out, target, nowMs)
        }
        return out
    }

    private fun command(nowMs: Long) {
        commandedAt = nowMs
    }

    private fun pause(out: MutableList<WatchAction>) {
        expectPlaying = false
        out += WatchAction.Pause
    }

    private fun seek(out: MutableList<WatchAction>, positionMs: Long, nowMs: Long) {
        seekedAt = nowMs
        out += WatchAction.Seek(positionMs)
    }

    private fun open(out: MutableList<WatchAction>, session: WatchSession, positionMs: Long, nowMs: Long) {
        openedAt = nowMs
        seekedAt = nowMs
        expectPlaying = null
        command(nowMs)
        out += WatchAction.Open(session.videoId, positionMs)
    }

    private fun report(out: MutableList<WatchAction>, session: WatchSession, playing: Boolean, positionMs: Long, nowMs: Long) {
        reportedAt = nowMs
        reportedRev = session.rev
        out += WatchAction.Report(seq, playing, positionMs)
    }

    /**
     * YouTube shows the video since it was opened: under the title the server
     * looked up, or, a moment on, under another (translated, or the server
     * didn't know it): a new one since opening, or the one it had already
     * (the same video) where it was opened.
     */
    private fun isLoaded(session: WatchSession, player: PlayerSnapshot, target: Long, nowMs: Long): Boolean {
        val title = player.title
        if (player.buffering || player.stopped || title == null) return false
        val settled = nowMs - openedAt > SETTLE_MS
        val shows = sameTitle(title, session.title) ||
            (settled && title != titleAtOpen) ||
            (settled && abs(player.positionMs - target) < OPENED_NEAR_MS)
        if (shows) localTitle = title
        return shows
    }

    companion object {
        /** How far apart the two may drift before one is moved. */
        const val SEEK_MS = 1_500L

        /** How far a person must move the video for it to count as their move, not drift. */
        const val MOVED_MS = 4_000L

        /** How long after a command YouTube's changes are taken as its doing. */
        const val SETTLE_MS = 2_000L

        /** How long loading again lasts before the other phone waits for it (a seek loads for a moment). */
        const val BUFFERING_MS = 3_000L

        /** How long YouTube may take to show a video before it's opened again. */
        const val REOPEN_MS = 20_000L

        /** Plays sent before the video is opened again instead. */
        const val PLAY_TRIES = 2

        /** How long after a play or pause sent YouTube doing just that is taken as following it. */
        const val EXPECT_MS = 5_000L

        /** How long her pause must hold before it's told (scrubbing pauses for an instant). */
        const val PAUSE_HOLD_MS = 600L

        /** How long to wait for the server's answer to what she did before following it again. */
        const val REPORT_WAIT_MS = 3_000L

        /** How often a small drift is corrected. */
        const val DRIFT_EVERY_MS = 8_000L

        /** How close to its end the video was for YouTube moving on to count as autoplay. */
        const val AUTOPLAY_MS = 20_000L

        /** How much shorter than the video YouTube's length must be to be an ad. */
        const val AD_GAP_MS = 2_000L

        /** How near where it was opened a video already on YouTube must be to be the one opened. */
        const val OPENED_NEAR_MS = 10_000L

        /** The longest an ad before the video is taken to be. */
        const val AD_MAX_MS = 180_000L

        /** How long something short enough to be an ad must stay at its end to be the video's end. */
        const val END_HOLD_MS = 3_000L

        /** How far before the end the session must be for the video to be playing again. */
        const val REPLAY_MS = 30_000L

        /** How long to wait for the server to take what it was told before telling it again. */
        const val RETRY_MS = 5_000L

        /** How close to the end counts as the end. */
        const val END_MS = 1_000L

        fun sameTitle(a: String?, b: String?): Boolean =
            a != null && b != null && a.trim().equals(b.trim(), ignoreCase = true)
    }
}

package com.rudnam.samfran.core.model

import kotlin.math.abs

/** What the pop-up over YouTube says about the other person. */
sealed interface WatchNote {
    val who: String

    /** This phone is waiting for theirs. */
    data class Waiting(override val who: String, val why: WatchWait) : WatchNote

    /** Something they did. */
    data class Did(val did: WatchDid) : WatchNote {
        override val who: String get() = did.who
    }
}

/**
 * Decides what the pop-up says, and keeps it quiet: one thing at a time, only
 * what the other person did, and nothing until it has settled. Scrubbing and
 * double taps say only where they ended up, and nothing when that's close to
 * where it was; a pause that was part of scrubbing says nothing. [step] is
 * called with the session whenever it changes and every second.
 */
class WatchNotes {
    private var started = false
    private var did: WatchDid? = null
    private var didAt = 0L
    private var seq = 0L
    private var seqAt = 0L

    /** Swiped away: not said again. */
    private var dismissed: WatchNote? = null

    /** What to say now; null for nothing. */
    fun step(session: WatchSession, nowMs: Long): WatchNote? {
        val latest = session.did
        if (!started) {
            // What was done before this phone was looking isn't news.
            started = true
            did = latest
            didAt = Long.MIN_VALUE / 2
        } else if (latest != null && latest.id > (did?.id ?: 0)) {
            did = latest
            didAt = nowMs
        }
        if (session.seq != seq) {
            seq = session.seq
            seqAt = nowMs
        }
        val note = done(session, nowMs) ?: waiting(session, nowMs)
        // The wait it was swiped away for is over: the next one is said.
        if (dismissed is WatchNote.Waiting && !session.waiting) dismissed = null
        return note.takeIf { it != dismissed }
    }

    fun dismiss(note: WatchNote) {
        dismissed = note
    }

    private fun done(session: WatchSession, nowMs: Long): WatchNote? {
        val d = did?.takeIf { !it.me } ?: return null
        val settle = when (d.what) {
            null -> return null
            // Pressing play again so soon was part of scrubbing.
            WatchDid.What.Paused -> if (session.paused) SETTLE_MS else return null
            WatchDid.What.Moved -> if (abs(d.positionMs - d.fromMs) > SMALL_MOVE_MS) SETTLE_MS else return null
            else -> 0L
        }
        val shown = nowMs - didAt - settle
        return WatchNote.Did(d).takeIf { shown in 0 until if (d.what == WatchDid.What.Queued) QUEUED_MS else DID_MS }
    }

    private fun waiting(session: WatchSession, nowMs: Long): WatchNote? {
        // This phone isn't ready either: it isn't only them.
        if (session.me?.ready != true) return null
        val other = session.waitingFor.firstOrNull { !it.me && it.joined } ?: return null
        val why = other.why ?: return null
        // A new video loads on both phones: only a slow one is worth saying.
        if (why == WatchWait.Loading && nowMs - seqAt < LOADING_MS) return null
        return WatchNote.Waiting(other.name, why)
    }

    companion object {
        /** How long a pause or a move must hold before it's said. */
        const val SETTLE_MS = 1_500L

        /** Moves this short (a double tap's 10 seconds) aren't said. */
        const val SMALL_MOVE_MS = 15_000L

        /** How long a new video may load before it's said. */
        const val LOADING_MS = 3_000L

        const val DID_MS = 2_500L
        const val QUEUED_MS = 4_500L
    }
}

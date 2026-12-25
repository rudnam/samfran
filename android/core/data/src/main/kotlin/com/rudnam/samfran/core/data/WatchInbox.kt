package com.rudnam.samfran.core.data

import com.rudnam.samfran.core.model.WatchState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The newest of what the server has said of Watch together. Answers and
 * events come over different connections and can cross, or take a while:
 * an older one doesn't replace a newer one, and a slow one doesn't set the
 * clock back. Times called elapsed are this phone's clock since it started.
 */
internal class WatchInbox {
    private val current = MutableStateFlow<WatchState?>(null)
    val state: StateFlow<WatchState?> = current.asStateFlow()

    /** The server's clock minus this phone's as each recent answer had it, and when it came. */
    private val offsets = ArrayDeque<Pair<Long, Long>>()

    /** The server's clock minus this phone's; null before the server has said. */
    @Volatile
    var offset: Long? = null
        private set

    @Synchronized
    fun take(s: WatchState, elapsedMs: Long): WatchState {
        if (s.nowMs > 0) setClock(s.nowMs - elapsedMs, elapsedMs)
        val was = current.value
        // Much older is another clock (the server moved), not a late answer.
        if (was != null && s.nowMs > 0 && was.nowMs - s.nowMs in 1 until OTHER_CLOCK_MS) return was
        val old = was?.session
        val new = s.session
        val stale = old != null && new != null && new.seq == old.seq && new.videoId == old.videoId && new.rev < old.rev
        return (if (stale) s.copy(session = old) else s).also { current.value = it }
    }

    /**
     * An answer left the server a moment before it came, so each puts the
     * clock a little behind: the one that took the least time is the closest.
     */
    private fun setClock(measured: Long, elapsedMs: Long) {
        val best = offset
        if (best != null && kotlin.math.abs(measured - best) >= OTHER_CLOCK_MS) offsets.clear()
        offsets.removeAll { (_, at) -> elapsedMs - at > CLOCK_FOR_MS }
        offsets.addLast(measured to elapsedMs)
        if (offsets.size > CLOCK_ANSWERS) offsets.remove(offsets.minBy { it.first })
        offset = offsets.maxOf { it.first }
    }

    companion object {
        /** Further apart than any answer takes. */
        const val OTHER_CLOCK_MS = 60_000L

        /** How long an answer's clock is gone by: the two clocks drift apart slowly. */
        const val CLOCK_FOR_MS = 10 * 60_000L

        private const val CLOCK_ANSWERS = 20
    }
}

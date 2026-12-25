package com.rudnam.samfran.core.data

import com.rudnam.samfran.core.model.WatchSession
import com.rudnam.samfran.core.model.WatchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchInboxTest {
    private fun state(seq: Long, rev: Long, nowMs: Long) = WatchState(
        WatchSession(
            seq = seq, rev = rev, videoId = "video$seq", title = "", channel = "", playing = false, positionMs = 0, atMs = 0,
            paused = false, finished = false, startedBy = "Fran", people = emptyList(),
        ),
        emptyList(), nowMs,
    )

    @Test
    fun `a late answer doesn't bring back the video before`() {
        val inbox = WatchInbox()
        inbox.take(state(seq = 6, rev = 9, nowMs = 100_500), elapsedMs = 600)
        val answered = inbox.take(state(seq = 5, rev = 8, nowMs = 100_200), elapsedMs = 700)
        assertEquals(6L, answered.session?.seq)
        assertEquals(6L, inbox.state.value?.session?.seq)
    }

    @Test
    fun `a late answer doesn't bring back a session that ended`() {
        val inbox = WatchInbox()
        inbox.take(WatchState(null, emptyList(), 100_500), elapsedMs = 600)
        inbox.take(state(seq = 5, rev = 8, nowMs = 100_200), elapsedMs = 700)
        assertNull(inbox.state.value?.session)
    }

    @Test
    fun `a server started again counts videos from one, and is followed`() {
        val inbox = WatchInbox()
        inbox.take(state(seq = 6, rev = 90, nowMs = 100_000), elapsedMs = 0)
        inbox.take(state(seq = 1, rev = 1, nowMs = 130_000), elapsedMs = 30_000)
        assertEquals(1L, inbox.state.value?.session?.seq)
    }

    @Test
    fun `a slow answer doesn't set the clock back`() {
        val inbox = WatchInbox()
        inbox.take(state(1, 1, nowMs = 100_000), elapsedMs = 50) // 50 ms on its way
        inbox.take(state(1, 2, nowMs = 110_000), elapsedMs = 13_000) // 3 s
        assertEquals(99_950L, inbox.offset)
        inbox.take(state(1, 3, nowMs = 120_000), elapsedMs = 20_010) // a faster one is closer
        assertEquals(99_990L, inbox.offset)
    }

    @Test
    fun `an old measure of the clock is let go, and another clock taken at once`() {
        val inbox = WatchInbox()
        inbox.take(state(1, 1, nowMs = 100_000), elapsedMs = 0)
        inbox.take(state(1, 2, nowMs = 799_900), elapsedMs = 700_000)
        assertEquals(99_900L, inbox.offset)
        inbox.take(state(1, 3, nowMs = 5_000), elapsedMs = 701_000)
        assertEquals(-696_000L, inbox.offset)
    }
}

package com.rudnam.samfran.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchNotesTest {
    private fun session(did: WatchDid? = null, paused: Boolean = false, why: WatchWait? = null, ready: Boolean = true, seq: Long = 1) = WatchSession(
        seq = seq, rev = 1, videoId = "abcdefghijk", title = "Night trains", channel = "", playing = !paused && why == null && ready,
        positionMs = 0, atMs = 0, paused = paused, finished = false, startedBy = "Fran",
        people = listOf(
            WatchPerson("Fran", me = true, joined = true, invited = false, ready = ready),
            WatchPerson("Sam", me = false, joined = true, invited = false, ready = why == null, why = why),
        ),
        did = did,
    )

    private fun did(id: Long, what: WatchDid.What, me: Boolean = false, from: Long = 0, to: Long = 0) =
        WatchDid(id, if (me) "Fran" else "Sam", me, what, fromMs = from, positionMs = to)

    /** Looking since long ago, with nothing said. */
    private fun notes() = WatchNotes().also { it.step(session(), 0) }

    @Test
    fun `her pause is said once it holds, for a moment`() {
        val notes = notes()
        val pause = did(1, WatchDid.What.Paused)
        val s = session(pause, paused = true)
        assertNull(notes.step(s, 10_000))
        assertNull(notes.step(s, 11_000))
        assertEquals(WatchNote.Did(pause), notes.step(s, 12_000))
        assertNull(notes.step(s, 15_000))
    }

    @Test
    fun `scrubbing says only where it ended up`() {
        val notes = notes()
        assertNull(notes.step(session(did(1, WatchDid.What.Paused), paused = true), 10_000))
        assertNull(notes.step(session(did(2, WatchDid.What.Moved, from = 60_000, to = 300_000)), 11_000))
        assertNull(notes.step(session(did(3, WatchDid.What.Moved, from = 60_000, to = 420_000)), 12_000))
        val end = did(4, WatchDid.What.Moved, from = 60_000, to = 500_000)
        assertNull(notes.step(session(end), 13_000))
        assertNull(notes.step(session(end), 14_000))
        assertEquals(WatchNote.Did(end), notes.step(session(end), 15_000))
        assertNull(notes.step(session(end), 18_000))
    }

    @Test
    fun `a small move, or a pause at once played again, says nothing`() {
        val notes = notes()
        val tap = session(did(1, WatchDid.What.Moved, from = 60_000, to = 70_000))
        val paused = did(2, WatchDid.What.Paused)
        for (t in 10_000L..16_000L step 1_000) assertNull(notes.step(tap, t))
        assertNull(notes.step(session(paused, paused = true), 20_000))
        for (t in 21_000L..26_000L step 1_000) assertNull(notes.step(session(paused), t))
    }

    @Test
    fun `my own taps, and what was done before looking, say nothing`() {
        assertNull(WatchNotes().step(session(did(7, WatchDid.What.Joined)), 10_000))
        assertNull(notes().step(session(did(1, WatchDid.What.Skipped, me = true)), 10_000))
    }

    @Test
    fun `an ad is said for as long as it's waited for`() {
        val notes = notes()
        val waiting = WatchNote.Waiting("Sam", WatchWait.Ad)
        for (t in 10_000L..40_000L step 5_000) assertEquals(waiting, notes.step(session(why = WatchWait.Ad), t))
        assertNull(notes.step(session(), 41_000))
        // My own phone isn't ready either: it isn't only hers.
        assertNull(notes.step(session(why = WatchWait.Ad, ready = false), 50_000))
    }

    @Test
    fun `a new video's loading is said only when it's slow`() {
        val notes = notes()
        val loading = session(why = WatchWait.Loading, seq = 2)
        assertNull(notes.step(loading, 10_000))
        assertNull(notes.step(loading, 12_000))
        assertEquals(WatchNote.Waiting("Sam", WatchWait.Loading), notes.step(loading, 13_000))
    }

    @Test
    fun `an added video is said over a wait, which then comes back`() {
        val notes = notes()
        val queued = did(1, WatchDid.What.Queued)
        assertEquals(WatchNote.Did(queued), notes.step(session(queued, why = WatchWait.Ad), 10_000))
        assertEquals(WatchNote.Waiting("Sam", WatchWait.Ad), notes.step(session(queued, why = WatchWait.Ad), 15_000))
    }

    @Test
    fun `swiped away, it stays away until the next wait`() {
        val notes = notes()
        val ad = session(why = WatchWait.Ad)
        notes.dismiss(notes.step(ad, 10_000)!!)
        assertNull(notes.step(ad, 11_000))
        notes.step(session(), 20_000)
        assertEquals(WatchNote.Waiting("Sam", WatchWait.Ad), notes.step(ad, 30_000))
    }
}

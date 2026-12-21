package com.rudnam.samfran.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTest {
    @Test
    fun `reads the video from what YouTube shares`() {
        assertEquals("dQw4w9WgXcQ", YouTube.videoId("https://youtu.be/dQw4w9WgXcQ?si=AbCdEf123"))
        assertEquals("dQw4w9WgXcQ", YouTube.videoId("Watch this\nhttps://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", YouTube.videoId("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertEquals("abcdefghijk", YouTube.videoId("https://youtube.com/shorts/abcdefghijk?feature=share"))
        assertEquals("abcdefghijk", YouTube.videoId("https://www.youtube.com/live/abcdefghijk"))
    }

    @Test
    fun `other links are no video`() {
        assertNull(YouTube.videoId("https://maps.app.goo.gl/AbC123"))
        assertNull(YouTube.videoId("https://www.youtube.com/@somechannel"))
        assertNull(YouTube.videoId("https://youtu.be/short"))
        assertNull(YouTube.videoId(null))
    }

    @Test
    fun `opens at the second`() {
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk&t=190s", YouTube.watchUrl("abcdefghijk", 190_400))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", YouTube.watchUrl("abcdefghijk", 300))
    }

    @Test
    fun `play times`() {
        assertEquals("3:10", formatPlayTime(190_000))
        assertEquals("0:00", formatPlayTime(0))
        assertEquals("1:02:05", formatPlayTime(3_725_000))
    }
}

class WatchSyncTest {
    private fun session(
        seq: Long = 1,
        rev: Long = 1,
        playing: Boolean = false,
        paused: Boolean = false,
        position: Long = 190_000,
        at: Long = 0,
        title: String = "Night trains",
        finished: Boolean = false,
    ) = WatchSession(
        seq = seq, rev = rev, videoId = "abcdefghijk", title = title, channel = "", playing = playing,
        positionMs = position, atMs = at, paused = paused, finished = finished, startedBy = "Fran",
        people = listOf(WatchPerson("Fran", me = true, joined = true, invited = false, ready = false)),
    )

    private fun player(title: String? = "Night trains", playing: Boolean = false, position: Long = 190_000, buffering: Boolean = false, duration: Long = 1_122_000) =
        PlayerSnapshot(title = title, playing = playing, buffering = buffering, stopped = false, positionMs = position, durationMs = duration)

    @Test
    fun `a new video opens in YouTube where the session is`() {
        val sync = WatchSync()
        val actions = sync.step(session(title = "Other"), player(title = "Something else"), serverNowMs = 0, nowMs = 0)
        assertEquals(listOf(WatchAction.Open("abcdefghijk", 190_000)), actions)
    }

    @Test
    fun `once loaded it waits paused, and says it's ready`() {
        val sync = WatchSync()
        sync.step(session(), player(title = "Before"), 0, 0)
        val actions = sync.step(session(), player(playing = true, position = 1_000), 0, 3_000)
        assertEquals(listOf(WatchAction.Pause, WatchAction.Seek(190_000), WatchAction.Ready(1, true)), actions)
    }

    @Test
    fun `the video she's watching isn't opened again`() {
        val sync = WatchSync()
        val actions = sync.step(session(), player(playing = true, position = 190_500), 0, 0)
        assertEquals(listOf(WatchAction.Pause, WatchAction.Ready(1, true)), actions)
    }

    @Test
    fun `plays when the session does, and keeps up`() {
        val sync = WatchSync()
        sync.step(session(), player(), 0, 0)
        sync.step(session(), player(), 0, 3_000)
        val playing = session(rev = 2, playing = true, at = 10_000)
        assertEquals(listOf(WatchAction.Play), sync.step(playing, player(), serverNowMs = 10_000, nowMs = 10_000))
        // Ten seconds on, two seconds behind: moved to where it should be.
        val actions = sync.step(playing, player(playing = true, position = 198_000), serverNowMs = 20_000, nowMs = 20_000)
        assertEquals(listOf(WatchAction.Seek(200_000)), actions)
    }

    @Test
    fun `her own pause is told to the server`() {
        val sync = WatchSync()
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(playing = true, position = 190_000), 10_000, 10_000)
        sync.step(playing, player(playing = true, position = 195_000), 15_000, 15_000)
        val actions = sync.step(playing, player(playing = false, position = 196_000), 16_000, 16_000)
        assertEquals(listOf(WatchAction.Report(1, false, 196_000)), actions)
    }

    @Test
    fun `her skip ahead is told as a move, still playing`() {
        val sync = WatchSync()
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(playing = true, position = 190_000), 10_000, 10_000)
        sync.step(playing, player(playing = true, position = 195_000), 15_000, 15_000)
        val actions = sync.step(playing, player(playing = true, position = 300_000), 16_000, 16_000)
        assertEquals(listOf(WatchAction.Report(1, true, 300_000)), actions)
    }

    @Test
    fun `what YouTube does just after a command isn't taken as hers`() {
        val sync = WatchSync()
        sync.step(session(), player(), 0, 0)
        sync.step(session(), player(), 0, 3_000)
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(), 10_000, 10_000) // Play
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(playing = false), 10_500, 10_500))
    }

    @Test
    fun `YouTube not following Play isn't taken as her pause`() {
        // Shared while paused; the session starts playing once the other phone is ready.
        val sync = WatchSync()
        sync.step(session(), player(), 0, 0)
        sync.step(session(), player(), 0, 3_000)
        val playing = session(rev = 2, playing = true, at = 10_000)
        assertEquals(listOf(WatchAction.Play), sync.step(playing, player(), 10_000, 10_000))
        // YouTube, in the background, stays paused: no pause is told to the other phone, Play is sent again...
        val again = sync.step(playing, player(), 12_500, 12_500)
        assertEquals(listOf(WatchAction.Play), again.filterNot { it is WatchAction.Seek })
        // ...and then the video is opened, which brings YouTube to the front.
        val opened = sync.step(playing, player(), 15_000, 15_000)
        assertEquals(listOf(WatchAction.Open("abcdefghijk", 195_000)), opened)
    }

    @Test
    fun `a slow Play that lands late isn't taken as hers`() {
        val sync = WatchSync()
        sync.step(session(), player(), 0, 0)
        sync.step(session(), player(), 0, 3_000)
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(), 10_000, 10_000) // Play
        sync.step(playing, player(), 12_500, 12_500) // still paused: Play again
        assertTrue(sync.step(playing, player(playing = true, position = 193_000), 13_000, 13_000).none { it is WatchAction.Report })
    }

    @Test
    fun `loading again in the middle makes the other phone wait`() {
        val sync = WatchSync()
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(playing = true), 10_000, 10_000)
        sync.step(playing, player(playing = true, position = 195_000), 15_000, 15_000)
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(buffering = true, position = 195_500), 15_500, 15_500))
        assertEquals(listOf(WatchAction.Ready(1, false)), sync.step(playing, player(buffering = true, position = 195_500), 17_000, 17_000))
        val waiting = session(rev = 3, playing = false, position = 196_000)
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(waiting, player(position = 196_000), 18_000, 18_000))
    }

    @Test
    fun `at the end it asks for the next video once`() {
        val sync = WatchSync()
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(playing = true), 10_000, 10_000)
        val end = player(playing = false, position = 1_121_500)
        assertEquals(listOf(WatchAction.Next(1)), sync.step(playing, end, 900_000, 900_000))
        assertEquals(emptyList<WatchAction>(), sync.step(playing, end, 901_000, 901_000))
    }

    @Test
    fun `YouTube's autoplay is stopped and the queue moves on`() {
        val sync = WatchSync()
        val playing = session(rev = 2, playing = true, at = 10_000)
        sync.step(playing, player(playing = true), 10_000, 10_000)
        val actions = sync.step(playing, player(title = "Something YouTube picked", playing = true, position = 2_000), 900_000, 900_000)
        assertTrue(WatchAction.Next(1) in actions)
        assertTrue(WatchAction.Pause in actions)
    }

    @Test
    fun `waiting for someone, she isn't playing alone`() {
        val s = session(rev = 2, playing = false, paused = false)
        val sync = WatchSync()
        sync.step(s, player(), 0, 0)
        assertEquals(listOf(WatchAction.Pause), sync.step(s, player(playing = true), 5_000, 5_000))
    }

    @Test
    fun `where a playing video is now`() {
        val s = session(playing = true, position = 1_000, at = 5_000)
        assertEquals(4_000, s.positionAt(8_000))
        assertEquals(1_000, session(position = 1_000).positionAt(8_000))
    }
}

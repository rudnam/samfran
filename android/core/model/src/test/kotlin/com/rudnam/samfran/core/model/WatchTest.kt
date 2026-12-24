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
        assertEquals("6:12 / 16:20", formatPlayTime(372_000, 980_000))
        assertEquals("6:12", formatPlayTime(372_000, 0))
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
        ready: Boolean = true,
    ) = WatchSession(
        seq = seq, rev = rev, videoId = "abcdefghijk", title = title, channel = "", playing = playing,
        positionMs = position, atMs = at, paused = paused, finished = finished, startedBy = "Fran",
        people = listOf(WatchPerson("Fran", me = true, joined = true, invited = false, ready = ready)),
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

    /** Ready and paused at 190s; the session starts playing at [at]. */
    private fun startedSync(at: Long = 10_000): WatchSync {
        val sync = WatchSync()
        sync.step(session(), player(), 0, 0)
        sync.step(session(), player(), 0, 3_000)
        return sync
    }

    /** Already playing along with the session since 10s, looked at each second up to [until]. */
    private fun playingSync(until: Long = 15_000): WatchSync {
        val sync = WatchSync()
        val s = session(rev = 2, playing = true, at = 10_000)
        var t = 10_000L
        while (t <= until) {
            sync.step(s, player(playing = true, position = 190_000 + (t - 10_000)), t, t)
            t += 1_000
        }
        return sync
    }

    private val playing = session(rev = 2, playing = true, at = 10_000)

    @Test
    fun `plays when the session does, and keeps up`() {
        val sync = startedSync()
        assertEquals(listOf(WatchAction.Play), sync.step(playing, player(), serverNowMs = 10_000, nowMs = 10_000))
        // Ten seconds on, two seconds behind: moved to where it should be.
        val actions = sync.step(playing, player(playing = true, position = 198_000), serverNowMs = 20_000, nowMs = 20_000)
        assertEquals(listOf(WatchAction.Seek(200_000)), actions)
    }

    @Test
    fun `her own pause is told once it holds`() {
        val sync = playingSync()
        // Paused: not told at once, and not played again meanwhile.
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(playing = false, position = 196_000), 16_000, 16_000))
        assertEquals(listOf(WatchAction.Report(1, false, 196_000)), sync.step(playing, player(playing = false, position = 196_000), 16_700, 16_700))
    }

    @Test
    fun `scrubbing's moment of pause isn't told, the move is`() {
        val sync = playingSync()
        sync.step(playing, player(playing = false, position = 196_000), 16_000, 16_000)
        val actions = sync.step(playing, player(playing = true, position = 400_000), 16_300, 16_300)
        assertEquals(listOf(WatchAction.Report(1, true, 400_000)), actions)
    }

    @Test
    fun `her skip ahead is told as a move, still playing`() {
        val sync = playingSync()
        val actions = sync.step(playing, player(playing = true, position = 216_000), 16_000, 16_000)
        assertEquals(listOf(WatchAction.Report(1, true, 216_000)), actions)
    }

    @Test
    fun `double taps in a row are each told, and not undone`() {
        val sync = playingSync()
        assertEquals(listOf(WatchAction.Report(1, true, 216_000)), sync.step(playing, player(playing = true, position = 216_000), 16_000, 16_000))
        // The server hasn't answered yet: the session still says 196s.
        assertEquals(listOf(WatchAction.Report(1, true, 226_500)), sync.step(playing, player(playing = true, position = 226_500), 16_500, 16_500))
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(playing = true, position = 227_500), 17_500, 17_500))
        // Its answer: where she is.
        val moved = session(rev = 4, playing = true, position = 226_500, at = 16_500)
        assertEquals(emptyList<WatchAction>(), sync.step(moved, player(playing = true, position = 228_500), 18_500, 18_500))
    }

    @Test
    fun `a tap as the other phone's change comes in is still hers`() {
        val sync = playingSync()
        val actions = sync.step(session(rev = 3, playing = true, at = 10_000), player(playing = true, position = 236_000), 16_000, 16_000)
        assertEquals(listOf(WatchAction.Report(1, true, 236_000)), actions)
    }

    @Test
    fun `the other person's pause and move are followed`() {
        val sync = playingSync()
        val paused = session(rev = 3, playing = false, paused = true, position = 300_000, at = 16_000)
        assertEquals(listOf(WatchAction.Pause, WatchAction.Seek(300_000)), sync.step(paused, player(playing = true, position = 196_000), 16_000, 16_000))
    }

    @Test
    fun `her pause just after a command is hers`() {
        val sync = startedSync()
        sync.step(playing, player(), 10_000, 10_000) // Play
        sync.step(playing, player(playing = true, position = 190_000), 10_500, 10_500)
        sync.step(playing, player(playing = false, position = 190_500), 11_000, 11_000)
        assertEquals(listOf(WatchAction.Report(1, false, 190_500)), sync.step(playing, player(playing = false, position = 190_500), 11_700, 11_700))
    }

    @Test
    fun `what YouTube does just after a command isn't taken as hers`() {
        val sync = startedSync()
        sync.step(playing, player(), 10_000, 10_000) // Play
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(playing = false), 10_500, 10_500))
    }

    @Test
    fun `YouTube not following Play isn't taken as her pause`() {
        // Shared while paused; the session starts playing once the other phone is ready.
        val sync = startedSync()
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
        val sync = startedSync()
        sync.step(playing, player(), 10_000, 10_000) // Play
        sync.step(playing, player(), 12_500, 12_500) // still paused: Play again
        assertTrue(sync.step(playing, player(playing = true, position = 193_000), 13_000, 13_000).none { it is WatchAction.Report })
    }

    @Test
    fun `a small drift is corrected now and then, not over and over`() {
        val sync = playingSync()
        // YouTube lands 1.6s off each time.
        assertEquals(listOf(WatchAction.Seek(196_000)), sync.step(playing, player(playing = true, position = 194_400), 16_000, 16_000))
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(playing = true, position = 197_400), 19_000, 19_000))
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(playing = true, position = 200_400), 22_000, 22_000))
        assertEquals(listOf(WatchAction.Seek(204_000)), sync.step(playing, player(playing = true, position = 202_400), 24_000, 24_000))
    }

    @Test
    fun `loading for a moment doesn't stop the other phone, loading long does`() {
        val sync = playingSync()
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(buffering = true, position = 195_500), 15_500, 15_500))
        assertEquals(emptyList<WatchAction>(), sync.step(playing, player(buffering = true, position = 195_500), 17_000, 17_000))
        assertEquals(listOf(WatchAction.Ready(1, false, WatchWait.Loading)), sync.step(playing, player(buffering = true, position = 195_500), 19_000, 19_000))
        val waiting = session(rev = 3, playing = false, position = 195_500)
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(waiting, player(position = 195_500), 20_000, 20_000))
    }

    @Test
    fun `an ad makes the other phone wait, and isn't a move`() {
        val sync = playingSync()
        // YouTube on an ad: the same title, the ad's 15 seconds, near its start.
        val ad = player(playing = true, position = 1_000, duration = 15_000)
        assertEquals(listOf(WatchAction.Ready(1, false, WatchWait.Ad)), sync.step(playing, ad, 16_000, 16_000))
        val heard = playing.copy(people = session(ready = false).people)
        assertEquals(emptyList<WatchAction>(), sync.step(heard, player(playing = true, position = 14_500, duration = 15_000), 29_500, 29_500))
        // The length shown stays the video's.
        assertEquals(1_122_000, sync.lengthMs)
        // Back on the video: ready again, and the jump back isn't told as hers.
        val waiting = session(rev = 3, playing = false, position = 206_000)
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(waiting, player(playing = true, position = 206_000), 31_000, 31_000))
        assertTrue(sync.step(waiting, player(playing = true, position = 207_000), 32_000, 32_000).none { it is WatchAction.Report })
    }

    @Test
    fun `an ad's end isn't the video's end`() {
        val sync = playingSync()
        sync.step(playing, player(playing = true, position = 1_000, duration = 15_000), 16_000, 16_000)
        val actions = sync.step(playing, player(playing = true, position = 14_800, duration = 15_000), 30_000, 30_000)
        assertTrue(actions.none { it is WatchAction.Next })
    }

    @Test
    fun `at the end it asks for the next video once`() {
        val sync = playingSync()
        val end = player(playing = false, position = 1_121_500)
        assertEquals(listOf(WatchAction.Next(1)), sync.step(playing, end, 940_000, 940_000))
        assertEquals(emptyList<WatchAction>(), sync.step(playing, end, 941_000, 941_000))
    }

    @Test
    fun `YouTube's autoplay at the end is stopped and the queue moves on`() {
        val sync = playingSync()
        sync.step(playing, player(playing = true, position = 1_110_000), 930_000, 930_000)
        val actions = sync.step(playing, player(title = "Something YouTube picked", playing = true, position = 2_000), 945_000, 945_000)
        assertTrue(WatchAction.Next(1) in actions)
        assertTrue(WatchAction.Pause in actions)
    }

    @Test
    fun `another video she opens mid-way makes the other wait, and is left alone`() {
        val sync = playingSync()
        val elsewhere = player(title = "A cooking video", playing = true, position = 30_000, duration = 600_000)
        assertEquals(
            listOf(WatchAction.Ready(1, false, WatchWait.Elsewhere), WatchAction.Elsewhere("A cooking video", null, 600_000, 30_000, 16_000)),
            sync.step(playing, elsewhere, 16_000, 16_000),
        )
        // Not the end of the session's video, and her other video isn't paused.
        assertEquals(emptyList<WatchAction>(), sync.step(playing.copy(people = session(ready = false).people), elsewhere.copy(positionMs = 40_000), 26_000, 26_000))
        val waiting = session(rev = 3, playing = false, position = 206_000)
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(waiting, player(position = 206_000), 40_000, 40_000))
    }

    @Test
    fun `each other video she opens is offered once, when YouTube says its length`() {
        val sync = playingSync()
        val first = player(title = "A cooking video", playing = true, position = 1_000, duration = 0).copy(artist = "Kitchen")
        assertEquals(listOf(WatchAction.Ready(1, false, WatchWait.Elsewhere)), sync.step(playing, first, 16_000, 16_000))
        assertEquals(
            listOf(WatchAction.Elsewhere("A cooking video", "Kitchen", 600_000, 2_000, 17_000)),
            sync.step(playing, first.copy(positionMs = 2_000, durationMs = 600_000), 17_000, 17_000),
        )
        assertEquals(emptyList<WatchAction>(), sync.step(playing, first.copy(positionMs = 3_000, durationMs = 600_000), 18_000, 18_000))
        val second = player(title = "A travel video", playing = true, position = 0, duration = 300_000)
        assertEquals(listOf(WatchAction.Elsewhere("A travel video", null, 300_000, 0, 19_000)), sync.step(playing, second, 19_000, 19_000))
    }

    @Test
    fun `an ad isn't offered`() {
        val sync = playingSync()
        sync.step(playing, player(playing = true, position = 196_000), 16_000, 16_000)
        val ad = player(playing = true, position = 2_000, duration = 15_000)
        assertTrue(sync.step(playing, ad, 17_000, 17_000).none { it is WatchAction.Elsewhere })
    }

    @Test
    fun `YouTube's translated title is learnt, and followed`() {
        val sync = WatchSync()
        assertEquals(listOf(WatchAction.Open("abcdefghijk", 190_000)), sync.step(session(), player(title = "Something else"), 0, 0))
        // YouTube shows the video under the phone's language.
        val actions = sync.step(session(), player(title = "夜行列車", playing = true, position = 190_000), 0, 3_000)
        assertEquals(listOf(WatchAction.Pause, WatchAction.Ready(1, true)), actions)
        val playing = session(rev = 2, playing = true, at = 4_000)
        assertEquals(listOf(WatchAction.Play), sync.step(playing, player(title = "夜行列車", position = 190_000), 4_000, 6_000))
        // Under that title it's the video, not another she opened.
        assertTrue(sync.step(playing, player(title = "夜行列車", playing = true, position = 194_000), 8_000, 10_000).none { it is WatchAction.Ready })
    }

    @Test
    fun `the same video already on YouTube under another title is taken where it was opened`() {
        val sync = WatchSync()
        sync.step(session(), player(title = "夜行列車", position = 50_000), 0, 0) // Open
        assertEquals(emptyList<WatchAction>(), sync.step(session(), player(title = "夜行列車", position = 50_000), 0, 3_000))
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(session(), player(title = "夜行列車", position = 190_000), 0, 4_000))
    }

    @Test
    fun `waiting for someone, her play is told, and she isn't playing alone`() {
        val s = session(rev = 2, playing = false, paused = false)
        val sync = WatchSync()
        sync.step(s, player(), 0, 0)
        // Told, so the server can play without a phone stuck for long...
        assertEquals(listOf(WatchAction.Report(1, true, 190_000)), sync.step(s, player(playing = true), 5_000, 5_000))
        // ...and while it still waits, paused again.
        assertEquals(listOf(WatchAction.Pause), sync.step(s.copy(rev = 3), player(playing = true), 5_500, 5_500))
    }

    /** A short video or an ad of [length] from its start, looked at each second for [seconds]. */
    private fun fromStart(sync: WatchSync, length: Long, seconds: Int): List<WatchAction> {
        sync.step(session(position = 0), player(position = 0, duration = length), 0, 0)
        val s = session(rev = 2, playing = true, position = 0, at = 1_000)
        return (1..seconds).flatMap { i ->
            val t = i * 1_000L
            sync.step(s, player(playing = t - 1_000 < length, position = (t - 1_000).coerceAtMost(length), duration = length), t, t)
        }
    }

    @Test
    fun `the end of an ad before the video isn't the video's end`() {
        val sync = WatchSync()
        assertTrue(fromStart(sync, length = 15_000, seconds = 16).none { it is WatchAction.Next })
        // The video itself, once the ad is over.
        val s = session(rev = 2, playing = true, position = 0, at = 1_000)
        assertTrue(sync.step(s, player(playing = true, position = 0), 17_000, 17_000).none { it is WatchAction.Next })
        assertEquals(1_122_000, sync.lengthMs)
    }

    @Test
    fun `a video as short as an ad still ends, a moment later`() {
        assertEquals(1, fromStart(WatchSync(), length = 15_000, seconds = 19).count { it is WatchAction.Next })
    }

    @Test
    fun `the next video is asked for again when the asking is lost`() {
        val sync = playingSync()
        val end = player(playing = false, position = 1_121_500)
        assertEquals(listOf(WatchAction.Next(1)), sync.step(playing, end, 940_000, 940_000))
        assertEquals(listOf(WatchAction.Next(1)), sync.step(playing, end, 945_000, 945_000))
        // Nothing queued: it has ended, and isn't asked again.
        val finished = session(rev = 3, position = 1_121_500, finished = true)
        assertEquals(emptyList<WatchAction>(), sync.step(finished, end, 951_000, 951_000))
    }

    @Test
    fun `played again after it ended, the other phone follows, and its end moves on again`() {
        val sync = playingSync()
        val end = player(playing = false, position = 1_121_500)
        sync.step(playing, end, 940_000, 940_000)
        sync.step(session(rev = 3, position = 1_121_500, finished = true), end, 941_000, 941_000)
        // The other person plays it from the start.
        val again = session(rev = 4, playing = true, position = 0, at = 950_000)
        assertEquals(listOf(WatchAction.Play, WatchAction.Seek(0)), sync.step(again, end, 950_000, 950_000))
        sync.step(again, player(playing = true, position = 1_000), 951_000, 951_000)
        assertEquals(listOf(WatchAction.Next(1)), sync.step(again, end, 2_071_500, 2_071_500))
    }

    @Test
    fun `played again after YouTube went on to another video, it's opened again`() {
        val sync = playingSync()
        sync.step(playing, player(playing = true, position = 1_110_000), 930_000, 930_000)
        val picked = player(title = "Something YouTube picked", position = 2_000)
        sync.step(playing, picked, 945_000, 945_000)
        val again = session(rev = 4, playing = true, position = 0, at = 960_000)
        assertEquals(listOf(WatchAction.Open("abcdefghijk", 0)), sync.step(again, picked, 960_000, 960_000))
    }

    @Test
    fun `being ready is told again while the server hasn't heard it`() {
        val sync = WatchSync()
        val unheard = session(ready = false)
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(unheard, player(), 0, 0))
        assertEquals(emptyList<WatchAction>(), sync.step(unheard, player(), 3_000, 3_000))
        assertEquals(listOf(WatchAction.Ready(1, true)), sync.step(unheard, player(), 5_000, 5_000))
        assertEquals(emptyList<WatchAction>(), sync.step(session(rev = 2), player(), 11_000, 11_000))
    }

    @Test
    fun `not being ready is told again too, and why`() {
        val sync = playingSync()
        val ad = player(playing = true, position = 1_000, duration = 60_000)
        assertEquals(listOf(WatchAction.Ready(1, false, WatchWait.Ad)), sync.step(playing, ad, 16_000, 16_000))
        assertEquals(listOf(WatchAction.Ready(1, false, WatchWait.Ad)), sync.step(playing, ad.copy(positionMs = 6_000), 21_000, 21_000))
    }

    @Test
    fun `where a playing video is now`() {
        val s = session(playing = true, position = 1_000, at = 5_000)
        assertEquals(4_000, s.positionAt(8_000))
        assertEquals(1_000, session(position = 1_000).positionAt(8_000))
    }
}

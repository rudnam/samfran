package com.rudnam.samfran.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ScreenTimeTest {
    private val ig = "com.instagram.android"
    private val tt = "com.zhiliaoapp.musically"
    private val maps = "com.google.android.apps.maps"
    private val locked = setOf(ig, tt)
    private fun min(m: Long) = m * 60_000

    @Test
    fun `time in front, until it leaves, another app comes, or the screen goes off`() {
        val events = listOf(
            AppEvent.Front(ig, min(10)),
            AppEvent.Back(ig, min(15)), // 5
            AppEvent.Front(tt, min(20)),
            AppEvent.Front(maps, min(27)), // 7: another app came without tiktok saying it left
            AppEvent.Front(ig, min(30)),
            AppEvent.ScreenOff(min(32)), // 2
            AppEvent.Back(ig, min(33)),
        )
        assertEquals(mapOf(ig to min(7), tt to min(7)), foregroundMillis(events, locked, 0, min(60)))
    }

    @Test
    fun `clipped to the window, and still in front at its end`() {
        val events = listOf(
            AppEvent.Front(ig, min(50)), // in front when the day began
            AppEvent.Back(ig, min(70)),
            AppEvent.Front(tt, min(100)), // still in front
        )
        assertEquals(mapOf(ig to min(10), tt to min(20)), foregroundMillis(events, locked, min(60), min(120)))
        // Events after the window don't count.
        assertEquals(mapOf(ig to min(5)), foregroundMillis(events, locked, min(60), min(65)))
    }

    @Test
    fun `an activity moving within the app doesn't restart it`() {
        val events = listOf(AppEvent.Front(ig, min(0)), AppEvent.Front(ig, min(3)), AppEvent.Back(ig, min(4)))
        assertEquals(mapOf(ig to min(4)), foregroundMillis(events, locked, 0, min(10)))
    }

    private fun use(mine: Boolean, day: String, label: String, minutes: Int) =
        LockUsage(mine, if (mine) "Fran" else "Sam", "pkg.$label", label, LocalDate.parse(day), minutes)

    @Test
    fun `a week, Monday to Sunday, and last week's total`() {
        val page = LockPage(
            locks = emptyList(), requests = emptyList(), partner = "Sam",
            usage = listOf(
                use(true, "2026-11-15", "Instagram", 90), // the week before last week: not counted
                use(true, "2026-11-16", "Instagram", 30),
                use(true, "2026-11-22", "TikTok", 10),
                use(true, "2026-11-23", "Instagram", 20),
                use(true, "2026-11-23", "TikTok", 45),
                use(true, "2026-11-25", "Instagram", 0),
                use(false, "2026-11-25", "YouTube", 60),
            ),
        )
        val week = page.screenWeek(mine = true, LocalDate.parse("2026-11-25"))
        assertEquals(LocalDate.parse("2026-11-23"), week.days.first().day)
        assertEquals(7, week.days.size)
        assertEquals(listOf("TikTok" to 45, "Instagram" to 20), week.days[0].apps)
        assertEquals(65, week.total)
        assertEquals(65, week.most)
        assertEquals(40, week.lastWeek)
        assertEquals(emptyList<Pair<String, Int>>(), week.days[2].apps)

        assertEquals(60, page.screenWeek(mine = false, LocalDate.parse("2026-11-25")).total)
        assertTrue(page.hasScreenTime(mine = true, since = LocalDate.parse("2026-11-16")))
        assertFalse(page.hasScreenTime(mine = true, since = LocalDate.parse("2026-11-24")))

        val lock = AppLock(1, "pkg.TikTok", "TikTok", true, "Fran", Instant.EPOCH, null)
        assertEquals(45, page.minutesOn(lock, LocalDate.parse("2026-11-23")))
        assertEquals(0, page.minutesOn(lock, LocalDate.parse("2026-11-24")))
    }
}

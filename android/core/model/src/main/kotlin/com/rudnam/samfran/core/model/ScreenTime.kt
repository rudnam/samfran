package com.rudnam.samfran.core.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Screen time in locked apps (internal/applock/usage.go): the minutes one
 * locked app was in front on one of its phone's days.
 */
data class LockUsage(
    /** It's this person's phone; otherwise the other's. */
    val mine: Boolean,
    /** Whose phone it is. */
    val owner: String,
    val packageName: String,
    val label: String,
    /** The phone's calendar day. */
    val day: LocalDate,
    val minutes: Int,
)

/** What the phone's usage events say about an app, for counting its time in front. */
sealed interface AppEvent {
    val at: Long

    /** [packageName] came to the front. */
    data class Front(val packageName: String, override val at: Long) : AppEvent

    /** [packageName] left the front. */
    data class Back(val packageName: String, override val at: Long) : AppEvent

    /** The screen went off or locked: nothing is in front. */
    data class ScreenOff(override val at: Long) : AppEvent
}

/**
 * How long each of [packages] was in front between [from] and [to] (epoch
 * milliseconds), from the phone's usage events in time order. Only one app
 * is in front at a time: another coming to the front ends one that never
 * said it left. One still in front at [to] counts until then; events before
 * [from] only say what was in front when it began.
 */
fun foregroundMillis(events: List<AppEvent>, packages: Set<String>, from: Long, to: Long): Map<String, Long> {
    val total = mutableMapOf<String, Long>()
    var front: String? = null
    var since = 0L
    fun end(at: Long) {
        val app = front ?: return
        val start = maxOf(since, from)
        val stop = minOf(at, to)
        if (stop > start) total[app] = (total[app] ?: 0L) + (stop - start)
        front = null
    }
    for (e in events) {
        if (e.at > to) break
        when (e) {
            is AppEvent.Front -> {
                if (e.packageName == front) continue
                end(e.at)
                if (e.packageName in packages) {
                    front = e.packageName
                    since = e.at
                }
            }
            is AppEvent.Back -> if (e.packageName == front) end(e.at)
            is AppEvent.ScreenOff -> end(e.at)
        }
    }
    end(to)
    return total
}

/** One day of a person's screen time in their locked apps. */
data class ScreenDay(val day: LocalDate, val minutes: Int, val apps: List<Pair<String, Int>>)

/** A person's screen time this week (Monday to Sunday) and last week's total. */
data class ScreenWeek(val days: List<ScreenDay>, val lastWeek: Int) {
    val total: Int get() = days.sumOf { it.minutes }
    val most: Int get() = days.maxOfOrNull { it.minutes } ?: 0
}

/** This person's ([mine]) or the other's screen time for the week holding [today]. */
fun LockPage.screenWeek(mine: Boolean, today: LocalDate): ScreenWeek {
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val theirs = usage.filter { it.mine == mine }
    val days = (0L until 7L).map { i ->
        val day = monday.plusDays(i)
        val apps = theirs.filter { it.day == day && it.minutes > 0 }.sortedByDescending { it.minutes }.map { it.label to it.minutes }
        ScreenDay(day, apps.sumOf { it.second }, apps)
    }
    val lastMonday = monday.minusDays(7)
    val lastWeek = theirs.filter { !it.day.isBefore(lastMonday) && it.day.isBefore(monday) }.sumOf { it.minutes }
    return ScreenWeek(days, lastWeek)
}

/** Minutes [lock]'s app was in front on [day]. */
fun LockPage.minutesOn(lock: AppLock, day: LocalDate): Int =
    usage.firstOrNull { it.mine == lock.mine && it.packageName == lock.packageName && it.day == day }?.minutes ?: 0

/** Whether this person ([mine]) or the other has any screen time to show from [since] on. */
fun LockPage.hasScreenTime(mine: Boolean, since: LocalDate): Boolean = usage.any { it.mine == mine && !it.day.isBefore(since) && it.minutes > 0 }

/** One locked app's minutes in front on one of this phone's days, as a check-in sends them. */
data class UsageDay(val day: LocalDate, val packageName: String, val minutes: Int)

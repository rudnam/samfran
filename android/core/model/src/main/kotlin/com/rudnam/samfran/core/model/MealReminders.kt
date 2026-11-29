package com.rudnam.samfran.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class MealKind(val api: String) {
    Breakfast("breakfast"),
    Lunch("lunch"),
    Dinner("dinner"),
}

enum class MealRuleMode(val api: String) {
    Fixed("fixed"),
    Off("off"),
    ;

    companion object {
        fun fromApi(s: String?): MealRuleMode = entries.firstOrNull { it.api == s } ?: Off
    }
}

data class MealRule(
    val mode: MealRuleMode,
    /** 24h "HH:MM" when [mode] is [MealRuleMode.Fixed]. */
    val time: String = "12:00",
)

data class DayMeals(
    val breakfast: MealRule,
    val lunch: MealRule,
    val dinner: MealRule,
) {
    operator fun get(meal: MealKind): MealRule = when (meal) {
        MealKind.Breakfast -> breakfast
        MealKind.Lunch -> lunch
        MealKind.Dinner -> dinner
    }

    fun with(meal: MealKind, rule: MealRule): DayMeals = when (meal) {
        MealKind.Breakfast -> copy(breakfast = rule)
        MealKind.Lunch -> copy(lunch = rule)
        MealKind.Dinner -> copy(dinner = rule)
    }
}

val MEAL_DAY_KEYS = listOf("Early", "Middle", "Late", "Night", "Off")

fun defaultMealReminders(): Map<String, DayMeals> = mapOf(
    "Early" to DayMeals(
        breakfast = MealRule(MealRuleMode.Fixed, time = "05:00"),
        lunch = MealRule(MealRuleMode.Fixed, time = "11:00"),
        dinner = MealRule(MealRuleMode.Fixed, time = "18:00"),
    ),
    "Middle" to DayMeals(
        breakfast = MealRule(MealRuleMode.Fixed, time = "08:00"),
        lunch = MealRule(MealRuleMode.Fixed, time = "13:00"),
        dinner = MealRule(MealRuleMode.Fixed, time = "19:00"),
    ),
    "Late" to DayMeals(
        breakfast = MealRule(MealRuleMode.Fixed, time = "10:00"),
        lunch = MealRule(MealRuleMode.Fixed, time = "15:00"),
        dinner = MealRule(MealRuleMode.Fixed, time = "00:00"),
    ),
    "Night" to DayMeals(
        breakfast = MealRule(MealRuleMode.Fixed, time = "20:00"),
        lunch = MealRule(MealRuleMode.Fixed, time = "03:00"),
        dinner = MealRule(MealRuleMode.Fixed, time = "08:00"),
    ),
    "Off" to DayMeals(
        breakfast = MealRule(MealRuleMode.Fixed, time = "08:00"),
        lunch = MealRule(MealRuleMode.Fixed, time = "13:00"),
        dinner = MealRule(MealRuleMode.Fixed, time = "19:00"),
    ),
)

data class ScheduledMeal(
    val at: Instant,
    val meal: MealKind,
    /** Shift key ("Early", "Middle", "Late", "Night", "Off"). */
    val shiftKey: String,
)

private val REPRESENTATIVE_START = mapOf(
    "Early" to 7,
    "Middle" to 9,
    "Late" to 13,
    "Night" to 22,
    "Off" to null,
)

private fun parseLocalTime(s: String): LocalTime? = runCatching { LocalTime.parse(s) }.getOrNull()

private fun resolveDayMeals(
    date: LocalDate,
    shiftStart: ZonedDateTime?,
    dayMeals: DayMeals,
    zone: ZoneId,
): List<Pair<MealKind, ZonedDateTime>> {
    val result = mutableListOf<Pair<MealKind, ZonedDateTime>>()
    var cursor: ZonedDateTime? = null
    for (meal in MealKind.entries) {
        val rule = dayMeals[meal]
        if (rule.mode != MealRuleMode.Fixed) continue
        val local = parseLocalTime(rule.time) ?: continue
        var candidate = ZonedDateTime.of(date, local, zone)
        val c = cursor
        if (c != null) {
            while (!candidate.isAfter(c)) {
                candidate = candidate.plusDays(1)
            }
        } else if (shiftStart != null && candidate.isBefore(shiftStart.minusHours(6))) {
            candidate = candidate.plusDays(1)
        }
        cursor = candidate
        result += meal to candidate
    }
    return result
}

/**
 * How long after a day's last meal the next day's meals start. A shift's
 * meals can carry over into the next morning (a night shift's dinner at
 * 08:00 after it ends); that morning is the shift's, so the next day's
 * meals before then are left out, rather than a day off's breakfast at
 * 08:00 coming at the same time as the night shift's dinner.
 */
val MEAL_GAP: Duration = Duration.ofHours(3)

/**
 * Computes upcoming meal reminders in chronological order from [days],
 * filtering to times strictly after [now]. Each day's meals follow its kind
 * of shift; a day's meals that would come before the previous day's last
 * meal, or less than [MEAL_GAP] after it, are left out.
 */
fun computeMealReminders(
    days: List<ShiftDay>,
    schedule: Map<String, DayMeals>,
    zone: ZoneId,
    now: Instant,
): List<ScheduledMeal> {
    val defaults = defaultMealReminders()
    val out = mutableListOf<ScheduledMeal>()
    // The previous day's last meal, and that day.
    var lastMeal: Instant? = null
    var lastDate: LocalDate? = null
    for (day in days.sortedBy { it.date }) {
        val key = when (day.kind) {
            ShiftKind.Work -> day.label.takeIf { it in MEAL_DAY_KEYS }
            ShiftKind.Off, ShiftKind.Leave, ShiftKind.Training, ShiftKind.Other -> "Off"
        }
        val dayMeals = key?.let { schedule[it] ?: defaults[it] }
        if (key == null || dayMeals == null) {
            lastMeal = null
            continue
        }
        val after = lastMeal?.takeIf { lastDate == day.date.minusDays(1) }?.plus(MEAL_GAP)
        val shiftStart = day.start?.atZoneSameInstant(zone)
        var last: Instant? = null
        for ((meal, at) in resolveDayMeals(day.date, shiftStart, dayMeals, zone)) {
            val instant = at.toInstant()
            if (after != null && instant.isBefore(after)) continue
            last = instant
            if (instant.isAfter(now)) {
                out += ScheduledMeal(at = instant, meal = meal, shiftKey = key)
            }
        }
        lastMeal = last
        lastDate = day.date
    }
    return out.sortedBy { it.at }
}

/** Returns which meals roll over to the next calendar day in the UI preview. */
fun nextDayMeals(shiftKey: String, dayMeals: DayMeals): Set<MealKind> {
    val baseDate = LocalDate.of(2026, 1, 1)
    val zone = ZoneId.of("UTC")
    val startHour = REPRESENTATIVE_START[shiftKey]
    val start = startHour?.let { ZonedDateTime.of(baseDate, LocalTime.of(it, 0), zone) }
    return resolveDayMeals(baseDate, start, dayMeals, zone)
        .filter { (_, at) -> at.toLocalDate().isAfter(baseDate) }
        .map { (meal, _) -> meal }
        .toSet()
}

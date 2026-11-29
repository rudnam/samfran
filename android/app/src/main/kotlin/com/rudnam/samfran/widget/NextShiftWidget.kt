package com.rudnam.samfran.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.ColorFilter
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.glance.currentState
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import com.rudnam.samfran.R
import com.rudnam.samfran.core.model.ShiftCodes
import com.rudnam.samfran.core.model.ShiftDay
import com.rudnam.samfran.core.ui.Dates
import java.time.format.TextStyle as DateTextStyle

/**
 * The Next shift widget: the shift on now or the next one (when, what kind,
 * the times, who's on it too), and the days ahead as the Shifts calendar's
 * coloured squares, a 締め申請通知 day with its red dot, as many as fit:
 * beside the shift when it's one row high, under it when taller. Tapping it
 * opens the Shifts tab. The whole card (when it's big enough) has the Shifts
 * tab's "Everyone there" button: it shows everyone there during the shift
 * too, for that widget, until it's tapped again.
 *
 * Drawn at the size it really is ([SizeMode.Exact]), so how many days fit
 * follows the launcher's cells rather than the nearest of a few fixed sizes.
 */
class NextShiftWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = Widgets.shiftState(context)
        provideContent { NextShiftContent(state, everyone = currentState(everyoneKey) ?: false) }
    }

    companion object {
        /** From this height, the days go under the shift rather than beside it. */
        val TWO_ROWS = 100.dp

        /** From this size, the full card: whose shift it is, the code, who else is on, then the days. */
        val FULL = DpSize(140.dp, 165.dp)

        /** The frame's padding on each side (WidgetFrame). */
        val SIDE = 14.dp
    }
}

/** Each Next shift widget's own "Everyone there" (Glance's state for it): off until its button is tapped. */
internal val everyoneKey = booleanPreferencesKey("everyone")

/** The "Everyone there" button: on or off, for that widget. */
class ToggleEveryone : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { prefs: MutablePreferences -> prefs[everyoneKey] = !(prefs[everyoneKey] ?: false) }
        NextShiftWidget().update(context, glanceId)
    }
}

class NextShiftWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = NextShiftWidget()
}

/** How many days of [each] fit in [room], up to the seven [ShiftWidgetState.Shifts.week] holds; none if fewer than three. */
internal fun daysThatFit(room: Dp, each: Dp): Int = (room.value / each.value).toInt().coerceAtMost(7).takeIf { it >= 3 } ?: 0

@Composable
internal fun NextShiftContent(state: ShiftWidgetState, everyone: Boolean = false) {
    val context = LocalContext.current
    val size = LocalSize.current
    val oneRow = size.height < NextShiftWidget.TWO_ROWS
    val inner = size.width - NextShiftWidget.SIDE * 2
    WidgetFrame(actionStartActivity(Widgets.shiftsLink(context)), oneRow = oneRow) {
        when (state) {
            ShiftWidgetState.Empty -> Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                WidgetText(context.getString(R.string.widget_next_shift), 13.sp, WidgetColors.muted, bold = true)
                WidgetText(context.getString(R.string.widget_open_app), 14.sp, maxLines = 2)
            }
            is ShiftWidgetState.Shifts -> when {
                // One row: the shift on the left, whole (it needs about 150dp), the days that fit beside it.
                oneRow -> CompactShift(context, state, days = daysThatFit(inner - 150.dp, 27.dp), labels = size.height >= 60.dp)
                size.width >= NextShiftWidget.FULL.width && size.height >= NextShiftWidget.FULL.height ->
                    FullShift(context, state, days = daysThatFit(inner, 30.dp), everyone = everyone, height = size.height, chip = size.width >= 200.dp)
                else -> TightShift(context, state, days = daysThatFit(inner, 27.dp), square = if (size.height < 120.dp) 22.dp else 26.dp, chip = size.width >= 170.dp)
            }
        }
    }
}

/** "Tomorrow · Late", "Now · Late", "Wed 4 · Early". */
private fun headline(context: Context, state: ShiftWidgetState.Shifts, next: ShiftDay): String {
    val locale = context.resources.configuration.locales[0]
    val day = when {
        state.onNow -> context.getString(R.string.widget_now)
        next.date == state.today -> context.getString(R.string.widget_today)
        next.date == state.today.plusDays(1) -> context.getString(R.string.widget_tomorrow)
        else -> Dates.day(next.date, locale)
    }
    return "$day · ${next.workplaceLabel}"
}

/** "13:00–22:00", or "until 22:00" while it's on. */
private fun times(context: Context, state: ShiftWidgetState.Shifts, next: ShiftDay): String {
    val end = next.end
    return if (state.onNow && end != null) context.getString(R.string.widget_until, "${end.hour}:%02d".format(end.minute)) else next.times
}

@Composable
private fun CompactShift(context: Context, state: ShiftWidgetState.Shifts, days: Int, labels: Boolean) {
    val next = state.next
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            if (next == null) {
                WidgetText(context.getString(R.string.widget_no_shifts), 14.sp, WidgetColors.muted, maxLines = 2)
            } else {
                WidgetColors.dot(next.tone)?.let {
                    Dot(it, 10.dp)
                    Spacer(GlanceModifier.width(8.dp))
                }
                Column {
                    WidgetText(headline(context, state, next), 14.sp, bold = true)
                    times(context, state, next).takeIf { it.isNotEmpty() }?.let { WidgetText(it, 12.sp, WidgetColors.muted) }
                }
            }
        }
        if (days > 0) {
            Spacer(GlanceModifier.width(6.dp))
            Days(context, state, days, square = 22.dp, labels = labels, fill = false)
        }
    }
}

/**
 * Two cells high, or narrow: the shift in two lines (when and what, with the
 * code beside it if there's room; the times), and the days under it.
 */
@Composable
private fun TightShift(context: Context, state: ShiftWidgetState.Shifts, days: Int, square: Dp, chip: Boolean) {
    val next = state.next
    Column(GlanceModifier.fillMaxSize(), verticalAlignment = if (days > 0) Alignment.Top else Alignment.CenterVertically) {
        if (next == null) {
            WidgetText(context.getString(R.string.widget_no_shifts), 14.sp, WidgetColors.muted, maxLines = 2)
        } else {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WidgetColors.dot(next.tone)?.let {
                    Dot(it, 9.dp)
                    Spacer(GlanceModifier.width(6.dp))
                }
                WidgetText(headline(context, state, next), 15.sp, bold = true, modifier = GlanceModifier.defaultWeight())
                if (chip) CodeChip(ShiftCodes.shown(next.code))
            }
            times(context, state, next).takeIf { it.isNotEmpty() }?.let { WidgetText(it, 13.sp) }
        }
        if (days > 0) {
            Spacer(GlanceModifier.defaultWeight())
            Days(context, state, days, square = square, labels = true, fill = true)
        }
    }
}

/**
 * Who's at work with them, in the lines there's [room] for: those on the
 * same shift ("With A, B"); with [everyone], also the others there during
 * it, each with their code, on a line of their own ("Also C 13G · D 22G")
 * when there's room for two, else after them on the one ("With A · C 13G ·
 * D 22G", cut short with "…" when it's long).
 */
internal fun coworkerLines(context: Context, next: ShiftDay, everyone: Boolean, room: Int): List<String> {
    val others = if (everyone) next.others.map { "${it.name} ${ShiftCodes.shown(it.code)}" } else emptyList()
    val withLine = next.with.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.widget_with, it.joinToString(", ")) }
    return when {
        room <= 0 -> emptyList()
        others.isEmpty() -> listOfNotNull(withLine)
        withLine == null -> listOf(context.getString(R.string.widget_also, others.joinToString(" · ")))
        room >= 2 -> listOf(withLine, context.getString(R.string.widget_also, others.joinToString(" · ")))
        else -> listOf(context.getString(R.string.widget_with, (next.with + others).joinToString(" · ")))
    }
}

@Composable
private fun FullShift(context: Context, state: ShiftWidgetState.Shifts, days: Int, everyone: Boolean, height: Dp, chip: Boolean) {
    val next = state.next
    val title = when {
        state.onNow && state.person.isNotEmpty() -> context.getString(R.string.widget_shift_of, state.person)
        state.onNow -> context.getString(R.string.widget_shift)
        state.person.isNotEmpty() -> context.getString(R.string.widget_next_shift_of, state.person)
        else -> context.getString(R.string.widget_next_shift)
    }
    Column(GlanceModifier.fillMaxSize(), verticalAlignment = if (days > 0) Alignment.Top else Alignment.CenterVertically) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WidgetText(title, 12.sp, WidgetColors.accentInk, bold = true, modifier = GlanceModifier.defaultWeight())
            if (next != null) {
                Spacer(GlanceModifier.width(6.dp))
                EveryoneButton(context, everyone)
                // Narrow, the code would crowd the title: the headline says what the shift is.
                if (chip) {
                    Spacer(GlanceModifier.width(6.dp))
                    CodeChip(ShiftCodes.shown(next.code))
                }
            }
        }
        Spacer(GlanceModifier.height(4.dp))
        if (next == null) {
            WidgetText(context.getString(R.string.widget_no_shifts), 15.sp, maxLines = 2)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WidgetColors.dot(next.tone)?.let {
                    Dot(it, 10.dp)
                    Spacer(GlanceModifier.width(7.dp))
                }
                WidgetText(headline(context, state, next), 17.sp, bold = true)
            }
            times(context, state, next).takeIf { it.isNotEmpty() }?.let { WidgetText(it, 15.sp) }
            // Lines of names there's room for (18dp each), leaving a gap above the days: the frame's
            // padding (24), the top row (22, then 4), the headline (22) and times (20), the days (42), the gap (12).
            val used = 24.dp + 26.dp + 42.dp + (if (days > 0) 54.dp else 0.dp)
            val room = ((height - used).value / 18).toInt().coerceIn(0, 2)
            coworkerLines(context, next, everyone, room).forEach { WidgetText(it, 12.sp, WidgetColors.muted) }
        }
        if (days > 0) {
            Spacer(GlanceModifier.defaultWeight())
            Days(context, state, days, square = 28.dp, labels = true, fill = true)
        }
    }
}

/** A weekday over its square: "Su", "Mo", "Tu" in English (one letter leaves T and S twice), 日, 月, 火 in Japanese. */
private fun weekday(day: java.time.DayOfWeek, locale: java.util.Locale): String =
    if (locale.language == "ja") day.getDisplayName(DateTextStyle.NARROW, locale) else day.getDisplayName(DateTextStyle.SHORT, locale).take(2)

/** "Everyone there", as in the Shifts tab: two people, filled in the accent when on. Tapping it shows or hides the others there. */
@Composable
private fun EveryoneButton(context: Context, on: Boolean) {
    Box(
        GlanceModifier.size(22.dp).cornerRadius(7.dp).background(if (on) WidgetColors.accent else WidgetColors.sunken)
            .clickable(actionRunCallback<ToggleEveryone>())
            .semantics { contentDescription = context.getString(R.string.widget_everyone) },
        contentAlignment = Alignment.Center,
    ) {
        Image(ImageProvider(R.drawable.widget_people), contentDescription = null, modifier = GlanceModifier.size(14.dp),
            colorFilter = ColorFilter.tint(if (on) WidgetColors.accentText else WidgetColors.muted))
    }
}

/** The code as on the sheet ("13F"), on the sunken ground. */
@Composable
private fun CodeChip(code: String) {
    Box(GlanceModifier.cornerRadius(6.dp).background(WidgetColors.sunken).padding(horizontal = 6.dp, vertical = 1.dp)) {
        WidgetText(code, 11.sp, WidgetColors.muted, bold = true)
    }
}

/**
 * Today and the [count] - 1 days after it, each a weekday over the day's
 * square, a 締め申請通知 day's with the calendar's red dot in its corner;
 * today's in the accent. [fill]: spread across the width; otherwise
 * packed at their own width (beside the shift, one row high). Without
 * [labels] (too low for them) just the squares.
 */
@Composable
private fun Days(context: Context, state: ShiftWidgetState.Shifts, count: Int, square: Dp, labels: Boolean, fill: Boolean) {
    val locale = context.resources.configuration.locales[0]
    val small = square < 26.dp
    Row(if (fill) GlanceModifier.fillMaxWidth() else GlanceModifier, verticalAlignment = Alignment.CenterVertically) {
        state.week.take(count).forEach { w ->
            val cell = if (fill) GlanceModifier.defaultWeight() else GlanceModifier.width(square + 4.dp)
            Column(cell, horizontalAlignment = Alignment.CenterHorizontally) {
                val today = w.date == state.today
                if (labels) {
                    WidgetText(
                        weekday(w.date.dayOfWeek, locale),
                        if (small) 9.sp else 10.sp,
                        if (today) WidgetColors.accentInk else WidgetColors.muted,
                        bold = today,
                    )
                    Spacer(GlanceModifier.height(if (small) 1.dp else 2.dp))
                }
                val (bg, ink) = WidgetColors.square(w.day?.tone)
                Box(GlanceModifier.size(square).cornerRadius(if (small) 6.dp else 8.dp).background(bg), contentAlignment = Alignment.Center) {
                    WidgetText(w.day?.mark.orEmpty(), if (small) 10.sp else 11.sp, ink, bold = true)
                    if (w.closing) {
                        Box(GlanceModifier.fillMaxSize().padding(3.dp), contentAlignment = Alignment.TopEnd) {
                            Dot(WidgetColors.danger, if (small) 5.dp else 6.dp)
                        }
                    }
                }
            }
        }
    }
}

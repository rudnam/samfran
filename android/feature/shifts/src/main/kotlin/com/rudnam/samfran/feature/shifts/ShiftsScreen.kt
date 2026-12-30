package com.rudnam.samfran.feature.shifts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.YearMonth
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.designsystem.component.CardTitle
import com.rudnam.samfran.core.designsystem.component.CodeChip
import com.rudnam.samfran.core.designsystem.component.Dot
import com.rudnam.samfran.core.designsystem.component.EmptyState
import com.rudnam.samfran.core.designsystem.component.ErrorText
import com.rudnam.samfran.core.designsystem.component.Eyebrow
import com.rudnam.samfran.core.designsystem.component.Hint
import com.rudnam.samfran.core.designsystem.component.LinkButton
import com.rudnam.samfran.core.designsystem.component.PageTitle
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SamFranCard
import com.rudnam.samfran.core.designsystem.component.SecondaryButton
import com.rudnam.samfran.core.designsystem.component.Segmented
import com.rudnam.samfran.core.designsystem.component.Skeleton
import com.rudnam.samfran.core.designsystem.icon.LineIcon
import com.rudnam.samfran.core.designsystem.icon.SamFranIcons
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.ShiftCodes
import com.rudnam.samfran.core.ui.Dates
import com.rudnam.samfran.core.ui.TabPage
import com.rudnam.samfran.core.ui.copyText
import com.rudnam.samfran.core.ui.currentLocale
import com.rudnam.samfran.core.ui.problem
import com.rudnam.samfran.feature.shifts.navigation.ShiftEditRoute
import com.rudnam.samfran.feature.shifts.navigation.ShiftCalendarLinkRoute
import com.rudnam.samfran.feature.shifts.navigation.ShiftSettingsRoute
import com.rudnam.samfran.feature.shifts.navigation.ShiftsNavigation

@Composable
internal fun ShiftsDestination(navigation: ShiftsNavigation, viewModel: ShiftsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val read by viewModel.readMonth.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(read) {
        read?.let {
            viewModel.readOpened()
            navigation.navigate(ShiftEditRoute(it.toString(), fromPhoto = true))
        }
    }
    ShiftsScreen(
        state,
        viewModel,
        onSettings = { navigation.navigate(ShiftSettingsRoute) },
        onEdit = { state.shown?.let { navigation.navigate(ShiftEditRoute(it.toString())) } },
        onTakePhoto = { viewModel.askPhoto(SheetPhotos.Source.Camera) },
        onChoosePhoto = { viewModel.askPhoto(SheetPhotos.Source.Picker) },
        onCalendar = { navigation.navigate(ShiftCalendarLinkRoute) },
        onCopyCalendar = { path, google -> viewModel.address(path).let { context.copyText(if (google) googleCalendarUrl(it) else it) } },
    )
}

/** Sam's shifts (web/src/features/shifts/ShiftsPage.tsx): the month, the next shift, reading a photo of the sheet, and fixing days by hand. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShiftsScreen(
    state: ShiftsUiState,
    actions: ShiftsActions,
    onSettings: () -> Unit,
    onEdit: () -> Unit,
    onTakePhoto: () -> Unit,
    onChoosePhoto: () -> Unit,
    onCalendar: () -> Unit = {},
    /** Copies the calendar link (its path on the server): as Google Calendar's address, or plain for other calendars. */
    onCopyCalendar: (path: String, google: Boolean) -> Unit = { _, _ -> },
) {
    val colors = SamFranTheme.colors
    val locale = currentLocale
    val data = state.data
    val me = data?.settings?.personName?.takeIf(String::isNotBlank) ?: stringResource(R.string.you)
    PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = { actions.refresh() }) {
        TabPage {
            item(key = "head") {
                Row(verticalAlignment = Alignment.Top) {
                    val who = data?.settings?.personName.orEmpty()
                    PageTitle(
                        if (who.isNotBlank()) stringResource(R.string.whose_shifts, who) else stringResource(R.string.shifts),
                        Modifier.weight(1f),
                    )
                    IconButton(onClick = onSettings) { LineIcon(SamFranIcons.settings, stringResource(R.string.settings)) }
                }
            }
            state.next?.let { next ->
                item(key = "next") {
                    // Yellow, and a tap opens its day, as on the website.
                    val yellow = SamFranTheme.colors.tileYellow
                    SamFranCard(
                        color = yellow.bg,
                        onClick = {
                            if (state.shown != YearMonth.from(next.date)) actions.showMonth(YearMonth.from(next.date))
                            actions.pick(next.date)
                        },
                        padding = PaddingValues(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Dot(next.tone.dot(), size = 12)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Eyebrow(stringResource(R.string.next_shift), color = yellow.ink)
                                Text(
                                    listOf(Dates.day(next.date, locale), next.workplaceLabel, next.times).filter(String::isNotEmpty).joinToString(" · "),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            CodeChip(ShiftCodes.shown(next.code))
                            LineIcon(SamFranIcons.chevronRight, null, tint = yellow.ink.copy(alpha = 0.6f))
                        }
                    }
                }
            }
            state.problem?.let { p -> item(key = "problem") { ErrorText(problemText(p)) } }
            item(key = "month") {
                SamFranCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val shown = state.shown
                        IconButton(onClick = { shown?.let { actions.showMonth(it.minusMonths(1)) } }, enabled = shown != null) {
                            LineIcon(SamFranIcons.chevronLeft, stringResource(R.string.previous_month))
                        }
                        Text(shown?.let { Dates.month(it, locale) }.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        IconButton(onClick = { shown?.let { actions.showMonth(it.plusMonths(1)) } }, enabled = shown != null) {
                            LineIcon(SamFranIcons.chevronRight, stringResource(R.string.next_month))
                        }
                    }
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Segmented(
                            listOf(stringResource(R.string.calendar), stringResource(R.string.list)),
                            selected = if (state.asList) 1 else 0,
                            onSelect = { actions.setList(it == 1) },
                            modifier = Modifier.weight(1f),
                        )
                        EveryoneToggle(state.everyone, actions::setEveryone)
                    }
                    when {
                        data == null -> Skeleton(rows = 4)
                        data.days.isEmpty() -> EmptyState(stringResource(R.string.no_shifts), stringResource(R.string.no_shifts_hint))
                        state.asList -> Column {
                            data.days.forEachIndexed { i, d ->
                                if (i > 0) HorizontalDivider(color = colors.divider)
                                DayLine(d.date, d, Modifier.padding(vertical = 8.dp), me, state.everyone)
                            }
                        }
                        else -> ShiftCalendar(data.month, data.days, state.today, state.picked, actions::pick, data.closing, me, state.everyone)
                    }
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // A month with shifts is mostly fixed or looked at, so editing it
                    // comes first; an empty one is filled in, best from a photo.
                    val filled = state.data?.days?.isNotEmpty() == true
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.progress?.let { ReadingCard(it) }
                        val shown = state.shown
                        if (filled && shown != null) {
                            SecondaryButton(stringResource(R.string.edit_month, Dates.month(shown, locale)), onEdit, Modifier.fillMaxWidth(), icon = SamFranIcons.edit)
                        }
                        if (state.canRead && !state.reading) {
                            var menu by remember { mutableStateOf(false) }
                            Box(Modifier.fillMaxWidth()) {
                                if (filled) {
                                    SecondaryButton(stringResource(R.string.read_new_sheet), { menu = true }, Modifier.fillMaxWidth(), enabled = !state.needsName, icon = SamFranIcons.camera)
                                } else {
                                    PrimaryButton(stringResource(R.string.read_photo), { menu = true }, Modifier.fillMaxWidth(), enabled = !state.needsName)
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.take_photo)) },
                                        leadingIcon = { LineIcon(SamFranIcons.camera, null) },
                                        onClick = {
                                            menu = false
                                            onTakePhoto()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.choose_photo)) },
                                        leadingIcon = { LineIcon(SamFranIcons.list, null) },
                                        onClick = {
                                            menu = false
                                            onChoosePhoto()
                                        },
                                    )
                                }
                            }
                        }
                        if (state.data != null && !filled) {
                            SecondaryButton(stringResource(R.string.enter_by_hand), onEdit, Modifier.fillMaxWidth(), enabled = shown != null, icon = SamFranIcons.edit)
                        }
                        // Once it's on there's nothing to do after each new month, so it's only a quiet line: it copies
                        // the Open Google Calendar address (or the plain link, for any other calendar) to send.
                        val feedPath = state.data?.settings?.feedPath.orEmpty()
                        if (feedPath.isNotEmpty()) {
                            // Which was just copied: Google Calendar's address, the plain link, or neither.
                            var copied by remember(feedPath) { mutableStateOf<Boolean?>(null) }
                            LaunchedEffect(copied) {
                                if (copied != null) {
                                    kotlinx.coroutines.delay(2500)
                                    copied = null
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LinkButton(stringResource(if (copied == true) R.string.copied else R.string.share_via_google_calendar), {
                                    onCopyCalendar(feedPath, true)
                                    copied = true
                                }, quiet = true)
                                Text("·", color = colors.muted)
                                LinkButton(stringResource(if (copied == false) R.string.copied else R.string.other_calendars), {
                                    onCopyCalendar(feedPath, false)
                                    copied = false
                                }, quiet = true)
                            }
                        } else if (state.data != null) {
                            SecondaryButton(stringResource(R.string.add_to_google_calendar), onCalendar, Modifier.fillMaxWidth(), icon = SamFranIcons.calendar)
                        }
                    }
                    if (state.needsName && state.canRead) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Hint(stringResource(R.string.needs_name), Modifier.weight(1f))
                            LinkButton(stringResource(R.string.settings), onSettings)
                        }
                    }
                }
            }
        }
    }
}

/** A problem with the month or the photo, in words. */
@Composable
internal fun problemText(p: Outcome<Any>): String =
    if (p is Outcome.Refused && p.message == ShiftsViewModel.PHOTO_UNREADABLE) stringResource(R.string.photo_unreadable) else p.problem().orEmpty()


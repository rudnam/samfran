package com.rudnam.samfran.feature.us

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rudnam.samfran.core.designsystem.component.CardTitle
import com.rudnam.samfran.core.designsystem.component.Dot
import com.rudnam.samfran.core.designsystem.component.ErrorText
import com.rudnam.samfran.core.designsystem.component.Hint
import com.rudnam.samfran.core.designsystem.component.LinkButton
import com.rudnam.samfran.core.designsystem.component.PageTitle
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SamFranCard
import com.rudnam.samfran.core.designsystem.component.Segmented
import com.rudnam.samfran.core.designsystem.component.SettingRow
import com.rudnam.samfran.core.designsystem.icon.LineIcon
import com.rudnam.samfran.core.designsystem.icon.SamFranIcons
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.QueueItem
import com.rudnam.samfran.core.model.WatchSession
import com.rudnam.samfran.core.model.formatPlayTime
import com.rudnam.samfran.core.ui.SubPage
import com.rudnam.samfran.core.ui.colors
import com.rudnam.samfran.core.ui.problem
import com.rudnam.samfran.feature.us.navigation.UsNavigation

@Composable
internal fun WatchDestination(navigation: UsNavigation, share: String?, join: Boolean, viewModel: WatchViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(share, join) {
        viewModel.opened(share, join)
        // The playing notification and invitations need notifications allowed.
        val allowed = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.resumed() }
    WatchScreen(state, viewModel, onBack = navigation::back)
}

/**
 * Watch together: what this phone must allow first, what's playing for both
 * of you, and what plays next. A video shared from YouTube opens a sheet:
 * watch it with the other person, or save it for later.
 */
@Composable
fun WatchScreen(state: WatchUiState, actions: WatchActions, onBack: () -> Unit) {
    val colors = SamFranTheme.colors
    val partner = state.space?.partner?.name ?: stringResource(R.string.someone)
    val session = state.watch?.session?.takeIf { !it.finished || it.me?.joined == true }
    val queue = state.watch?.queue.orEmpty()
    SubPage(onBack = onBack, title = stringResource(R.string.together)) {
        PageTitle(stringResource(R.string.together))
        state.problem?.problem()?.let { ErrorText(it) }

        if (!state.canControl || !state.canOpen) {
            SamFranCard {
                CardTitle(stringResource(R.string.together_setup))
                Hint(stringResource(R.string.together_setup_hint))
                AccessRow(stringResource(R.string.together_control), stringResource(R.string.together_control_hint), state.canControl, actions::openControlSettings)
                AccessRow(stringResource(R.string.together_open), stringResource(R.string.together_open_hint), state.canOpen, actions::openOverlaySettings)
            }
        }

        if (session != null) {
            NowCard(session, partner, state, actions, hasNext = queue.isNotEmpty())
        } else if (state.watch != null) {
            Hint(stringResource(R.string.together_idle, partner))
        }

        if (queue.isNotEmpty()) {
            SamFranCard {
                CardTitle(stringResource(R.string.together_up_next))
                queue.forEachIndexed { i, item ->
                    if (i > 0) HorizontalDivider(color = colors.divider)
                    QueueRow(item, first = i == 0, state, actions)
                }
            }
        }
        Hint(stringResource(R.string.together_hint))
    }

    if (state.shared != null) ShareSheet(state.shared, session?.takeIf { it.me?.joined == true }, queue.size, partner, state, actions)
}

@Composable
private fun AccessRow(title: String, detail: String, done: Boolean, onAllow: () -> Unit) {
    SettingRow(title, detail = detail, onClick = if (done) null else onAllow) {
        if (done) LineIcon(SamFranIcons.check, null, tint = SamFranTheme.colors.accentInk) else LinkButton(stringResource(R.string.allow), onAllow)
    }
}

/** What's playing for both of you, where it is, and Join, Skip or Leave. */
@Composable
private fun NowCard(session: WatchSession, partner: String, state: WatchUiState, actions: WatchActions, hasNext: Boolean) {
    val colors = SamFranTheme.colors
    val me = session.me
    val position = session.positionAt(state.serverNowMs)
    SamFranCard(color = colors.highlight) {
        CardTitle(stringResource(R.string.together_now))
        Text(session.title.ifEmpty { stringResource(R.string.together_video) }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val status = when {
            session.finished -> stringResource(R.string.together_finished)
            session.waitingFor.isNotEmpty() -> stringResource(R.string.together_waiting, session.waitingFor.joinToString { it.name })
            session.paused -> stringResource(R.string.together_paused, formatPlayTime(position))
            else -> stringResource(R.string.together_playing, formatPlayTime(position))
        }
        Hint(listOf(session.channel, status).filter { it.isNotEmpty() }.joinToString(" · "))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            session.people.forEach { p ->
                val tone = state.space?.toneOf(p.name)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tone != null) Dot(tone.colors().solid, size = 8)
                    Hint(
                        when {
                            p.invited -> stringResource(R.string.together_person_invited, p.name)
                            p.joined -> p.name
                            else -> stringResource(R.string.together_person_away, p.name)
                        },
                    )
                }
            }
        }
        when {
            me?.invited == true -> Row(verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(stringResource(R.string.together_join), actions::join, Modifier.weight(1f), enabled = !state.busy && state.canControl)
                LinkButton(stringResource(R.string.together_not_now), actions::decline, enabled = !state.busy, quiet = true)
            }
            me?.joined != true -> PrimaryButton(stringResource(R.string.together_join), actions::join, Modifier.fillMaxWidth(), enabled = !state.busy && state.canControl)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f))
                if (hasNext) LinkButton(stringResource(R.string.together_skip), actions::skip, enabled = !state.busy)
                LinkButton(stringResource(R.string.together_leave), actions::leave, enabled = !state.busy, quiet = true)
            }
        }
        if (me?.joined != true && !state.canControl) Hint(stringResource(R.string.together_allow_first))
    }
}

@Composable
private fun QueueRow(item: QueueItem, first: Boolean, state: WatchUiState, actions: WatchActions) {
    val colors = SamFranTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tone = item.addedBy.takeIf { it.isNotEmpty() }?.let { state.space?.toneOf(it) }
        Dot(tone?.colors()?.solid ?: colors.divider, size = 8)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title.ifEmpty { stringResource(R.string.together_video) }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.channel.isNotEmpty()) Hint(item.channel)
        }
        IconButton(onClick = { actions.playQueued(item.id) }, enabled = !state.busy) {
            LineIcon(SamFranIcons.play, stringResource(R.string.together_play_now), tint = colors.muted)
        }
        if (!first) {
            IconButton(onClick = { actions.moveUp(item.id) }, enabled = !state.busy) {
                LineIcon(SamFranIcons.up, stringResource(R.string.together_move_up), tint = colors.muted)
            }
        }
        IconButton(onClick = { actions.remove(item.id) }, enabled = !state.busy) {
            LineIcon(SamFranIcons.close, stringResource(R.string.together_remove), tint = colors.muted)
        }
    }
}

/**
 * A video shared from YouTube. Not watching: watch it with the other person
 * (from where this phone is in it, or the start), or save it. Watching: add
 * it to what plays next, or play it now.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSheet(videoId: String, watching: WatchSession?, queued: Int, partner: String, state: WatchUiState, actions: WatchActions) {
    val colors = SamFranTheme.colors
    ModalBottomSheet(onDismissRequest = actions::dismissShared, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val here = state.nowPlaying
            // While watching, YouTube is on the video playing for both of you, not the shared one.
            Text(here?.title?.takeIf { watching == null } ?: stringResource(R.string.together_video), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (watching != null) {
                Hint(stringResource(R.string.together_now_with, partner, watching.title.ifEmpty { stringResource(R.string.together_video) }))
                Hint(if (queued == 0) stringResource(R.string.together_plays_next) else stringResource(R.string.together_after, queued))
                PrimaryButton(stringResource(R.string.together_add), actions::queueShared, Modifier.fillMaxWidth(), enabled = !state.busy, big = true)
                LinkButton(stringResource(R.string.together_play_now), { actions.watchShared(0) }, Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy, quiet = true)
            } else {
                // Where this phone is in the video, when YouTube is still on it.
                val at = here?.positionMs?.takeIf { it > 5_000 }
                var from by rememberSaveable(videoId) { mutableIntStateOf(0) }
                if (at != null) {
                    Segmented(
                        listOf(stringResource(R.string.together_from_here, formatPlayTime(at)), stringResource(R.string.together_from_start)),
                        selected = from,
                        onSelect = { from = it },
                    )
                }
                PrimaryButton(
                    stringResource(R.string.together_watch_with, partner),
                    { actions.watchShared(if (at != null && from == 0) at else 0) },
                    Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                    big = true,
                )
                LinkButton(stringResource(R.string.together_save), actions::queueShared, Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy, quiet = true)
            }
            state.problem?.problem()?.let { ErrorText(it) }
        }
    }
}

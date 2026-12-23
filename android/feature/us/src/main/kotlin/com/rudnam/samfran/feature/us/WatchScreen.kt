package com.rudnam.samfran.feature.us

import android.Manifest
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.rudnam.samfran.core.designsystem.component.CardTitle
import com.rudnam.samfran.core.designsystem.component.Dot
import com.rudnam.samfran.core.designsystem.component.ErrorText
import com.rudnam.samfran.core.designsystem.component.Hint
import com.rudnam.samfran.core.designsystem.component.LinkButton
import com.rudnam.samfran.core.designsystem.component.PageTitle
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SamFranCard
import com.rudnam.samfran.core.designsystem.component.SettingRow
import com.rudnam.samfran.core.designsystem.icon.LineIcon
import com.rudnam.samfran.core.designsystem.icon.SamFranIcons
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.QueueItem
import com.rudnam.samfran.core.model.WatchSession
import com.rudnam.samfran.core.model.YouTube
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
    val playing = stringResource(R.string.together_playing_both)
    LaunchedEffect(viewModel) {
        viewModel.playedForBoth.collect { Toast.makeText(context, playing, Toast.LENGTH_SHORT).show() }
    }
    WatchScreen(
        state,
        viewModel,
        onBack = navigation::back,
        onPaste = {
            context.getSystemService(ClipboardManager::class.java)?.primaryClip
                ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        },
    )
}

/**
 * Watch together: what this phone must allow first, what's playing for both
 * of you, and what plays next. A video shared from YouTube opens a sheet:
 * watch it with the other person, or save it for later.
 */
@Composable
fun WatchScreen(state: WatchUiState, actions: WatchActions, onBack: () -> Unit, onPaste: () -> String? = { null }) {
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

        // While watching, a share plays at once: a link copied from YouTube is how to add one for later.
        val watching = session?.me?.joined == true
        if (queue.isNotEmpty() || watching) {
            SamFranCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CardTitle(stringResource(R.string.together_up_next), Modifier.weight(1f))
                    if (queue.isNotEmpty()) Text(queue.size.toString(), style = MaterialTheme.typography.titleMedium, color = colors.muted)
                }
                queue.forEachIndexed { i, item ->
                    if (i > 0) HorizontalDivider(color = colors.divider)
                    QueueRow(item, first = i == 0, state, actions)
                }
                if (watching) {
                    LinkButton(stringResource(R.string.together_paste), { actions.queueLink(onPaste()) }, enabled = !state.busy)
                    if (state.noLink) Hint(stringResource(R.string.together_paste_none))
                }
            }
        }
        Hint(stringResource(if (watching) R.string.together_hint_watching else R.string.together_hint))
    }

    if (state.shared != null) ShareSheet(partner, state, actions)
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
    // Only while watching is it this phone's YouTube that says the length.
    val length = if (me?.joined == true) state.lengthMs else 0
    SamFranCard(color = colors.highlight) {
        CardTitle(stringResource(R.string.together_now))
        Text(session.title.ifEmpty { stringResource(R.string.together_video) }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val status = when {
            session.finished -> stringResource(R.string.together_finished)
            session.waitingFor.isNotEmpty() -> stringResource(R.string.together_waiting, session.waitingFor.joinToString { it.name })
            session.paused -> stringResource(R.string.together_paused, formatPlayTime(position, length))
            else -> stringResource(R.string.together_playing, formatPlayTime(position, length))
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

/** A queued video: its picture (a tap plays it now), what it is and who added it, and moving or removing it. */
@Composable
private fun QueueRow(item: QueueItem, first: Boolean, state: WatchUiState, actions: WatchActions) {
    val colors = SamFranTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(10.dp)).background(colors.sunken)
                .clickable(enabled = !state.busy, role = Role.Button) { actions.playQueued(item.id) },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(model = YouTube.thumbnail(item.videoId), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            Box(Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                LineIcon(SamFranIcons.play, stringResource(R.string.together_play_now), tint = Color.White, size = 16.dp)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title.ifEmpty { stringResource(R.string.together_video) }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.channel.isNotEmpty()) Text(item.channel, style = MaterialTheme.typography.bodySmall, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.addedBy.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dot(state.space?.toneOf(item.addedBy)?.colors()?.solid ?: colors.divider, size = 8)
                    Hint(item.addedBy)
                }
            }
        }
        Row {
            if (!first) {
                IconButton(onClick = { actions.moveUp(item.id) }, Modifier.size(40.dp), enabled = !state.busy) {
                    LineIcon(SamFranIcons.up, stringResource(R.string.together_move_up), tint = colors.muted)
                }
            }
            IconButton(onClick = { actions.remove(item.id) }, Modifier.size(40.dp), enabled = !state.busy) {
                LineIcon(SamFranIcons.close, stringResource(R.string.together_remove), tint = colors.muted)
            }
        }
    }
}

/**
 * A video shared from YouTube while not watching, named by its title: watch
 * it with the other person, or save it. (While watching, a share plays at once.)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSheet(partner: String, state: WatchUiState, actions: WatchActions) {
    val colors = SamFranTheme.colors
    ModalBottomSheet(onDismissRequest = actions::dismissShared, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val video = state.sharedVideo
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (video == null) {
                    // A bar where the title goes, while YouTube is asked.
                    Box(Modifier.fillMaxWidth(0.7f).height(20.dp).clip(RoundedCornerShape(6.dp)).background(colors.sunken))
                } else {
                    Text(video.title.ifEmpty { stringResource(R.string.together) }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (video.channel.isNotEmpty()) Hint(video.channel)
                }
            }
            PrimaryButton(stringResource(R.string.together_watch_with, partner), actions::watchShared, Modifier.fillMaxWidth(), enabled = !state.busy, big = true)
            LinkButton(stringResource(R.string.together_save), actions::queueShared, Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy, quiet = true)
            state.problem?.problem()?.let { ErrorText(it) }
        }
    }
}

package com.rudnam.samfran.feature.food

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.rudnam.samfran.core.designsystem.component.CardTitle
import com.rudnam.samfran.core.designsystem.component.ErrorText
import com.rudnam.samfran.core.designsystem.component.Hint
import com.rudnam.samfran.core.designsystem.component.LinkButton
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SamFranCard
import com.rudnam.samfran.core.designsystem.component.SecondaryButton
import com.rudnam.samfran.core.designsystem.component.Skeleton
import com.rudnam.samfran.core.designsystem.icon.LineIcon
import com.rudnam.samfran.core.designsystem.icon.SamFranIcons
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.Comment
import com.rudnam.samfran.core.model.Tone
import com.rudnam.samfran.core.ui.Avatar
import com.rudnam.samfran.core.ui.DateField
import com.rudnam.samfran.core.ui.Dates
import com.rudnam.samfran.core.ui.StarPicker
import com.rudnam.samfran.core.ui.Stars
import com.rudnam.samfran.core.ui.SubPage
import com.rudnam.samfran.core.ui.currentLocale
import com.rudnam.samfran.core.ui.openWeb
import com.rudnam.samfran.core.ui.problem
import com.rudnam.samfran.feature.food.navigation.FoodNavigation

@Composable
internal fun PlaceDestination(navigation: FoodNavigation, snackbar: SnackbarHostState, viewModel: PlaceViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(state.deleted) { if (state.deleted) navigation.back() }
    PlaceScreen(
        state,
        viewModel,
        onBack = navigation::back,
        onEdit = { state.place?.let { navigation.editPlace(it.id) } },
        onMap = { state.place?.let { context.openWeb(it.mapLink) } },
    )
}

/** One place (web/src/features/restaurants/RestaurantDetail.tsx): whether you've been, each visit with its photos, ratings, notes and comments. */
@Composable
fun PlaceScreen(state: PlaceUiState, actions: PlaceActions, onBack: () -> Unit, onEdit: () -> Unit, onMap: () -> Unit) {
    val colors = SamFranTheme.colors
    val locale = currentLocale
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var repositioning by rememberSaveable { mutableStateOf(false) }
    var draftX by rememberSaveable { mutableFloatStateOf(50f) }
    var draftY by rememberSaveable { mutableFloatStateOf(50f) }
    var coverBoxSize by remember { mutableStateOf(IntSize.Zero) }
    // Edit is the button beside Open in Maps, as on the website, not a second pencil up here.
    SubPage(
        onBack = onBack,
        scrollEnabled = !repositioning,
        actions = {
            val cover = state.place?.cover
            if (cover != null && !repositioning) {
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }, enabled = !state.busy) {
                        LineIcon(SamFranIcons.more, stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = colors.surface) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.adjust_cover)) },
                            onClick = {
                                menu = false
                                state.place?.let { p ->
                                    draftX = p.coverX.toFloat()
                                    draftY = p.coverY.toFloat()
                                    repositioning = true
                                }
                            },
                        )
                    }
                }
            }
        },
    ) {
        val place = state.place
        if (place == null) {
            if (state.loaded) state.problem?.problem()?.let { ErrorText(it) } ?: ErrorText(stringResource(R.string.place_gone)) else Skeleton(rows = 5)
            return@SubPage
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // The cover, big across the top: the original as it was taken, over its thumbnail until it's in.
            place.cover?.let { thumb ->
                val coverPhoto = place.visits.orEmpty().flatMap { it.photos }.firstOrNull { it.id == place.coverPhotoId }
                val original = coverPhoto?.url
                val displayX = if (repositioning) draftX else place.coverX.toFloat()
                val displayY = if (repositioning) draftY else place.coverY.toFloat()
                val coverAlignment = BiasAlignment(displayX / 50f - 1f, displayY / 50f - 1f)
                val coverShape = RoundedCornerShape(20.dp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f)
                        .clip(coverShape)
                        .then(if (repositioning) Modifier.border(2.dp, colors.accentInk, coverShape) else Modifier)
                        .background(colors.sunken)
                        .onSizeChanged { coverBoxSize = it }
                        .then(
                            if (repositioning) {
                                Modifier.pointerInput(repositioning, coverPhoto?.width, coverPhoto?.height) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val cw = coverBoxSize.width.toFloat().coerceAtLeast(1f)
                                        val ch = coverBoxSize.height.toFloat().coerceAtLeast(1f)
                                        val imgW = (coverPhoto?.width ?: 0).toFloat()
                                        val imgH = (coverPhoto?.height ?: 0).toFloat()
                                        val (overflowX, overflowY) = if (imgW > 0f && imgH > 0f) {
                                            val scale = max(cw / imgW, ch / imgH)
                                            (imgW * scale - cw) to (imgH * scale - ch)
                                        } else {
                                            cw to ch
                                        }
                                        if (overflowX > 1f) {
                                            draftX = (draftX - (dragAmount.x / overflowX) * 100f).coerceIn(0f, 100f)
                                        }
                                        if (overflowY > 1f) {
                                            draftY = (draftY - (dragAmount.y / overflowY) * 100f).coerceIn(0f, 100f)
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    AsyncImage(
                        model = thumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = coverAlignment,
                        modifier = Modifier.matchParentSize(),
                    )
                    if (original != null) {
                        AsyncImage(
                            model = original,
                            contentDescription = stringResource(R.string.is_cover),
                            contentScale = ContentScale.Crop,
                            alignment = coverAlignment,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    if (repositioning) {
                        Text(
                            stringResource(R.string.drag_to_adjust),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFF4EFE8),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp)
                                .clip(CircleShape)
                                .background(Color(0xB80D0B09))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                if (repositioning) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PrimaryButton(
                            stringResource(R.string.save),
                            onClick = {
                                actions.setCoverPosition(draftX.roundToInt(), draftY.roundToInt())
                                repositioning = false
                            },
                            enabled = !state.busy,
                        )
                        SecondaryButton(
                            stringResource(R.string.cancel),
                            onClick = { repositioning = false },
                            enabled = !state.busy,
                        )
                        LinkButton(
                            stringResource(R.string.center_cover),
                            onClick = {
                                draftX = 50f
                                draftY = 50f
                            },
                            enabled = !state.busy && (draftX.roundToInt() != 50 || draftY.roundToInt() != 50),
                            quiet = true,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Text(place.name, style = MaterialTheme.typography.displaySmall)
            // Its category, then its kind and area, as the website's page says them.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CategoryTile(place.category, size = 40.dp)
                val line = listOf(stringResource(place.category.title), place.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
                Text(line, style = MaterialTheme.typography.bodyLarge, color = colors.muted)
            }
            val beenOn = state.beenOn
            if (beenOn != null) {
                val date = Dates.short(beenOn, locale, state.today)
                Text(
                    if (place.visitCount > 1) stringResource(R.string.been_times, place.visitCount, date) else stringResource(R.string.been_on, date),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                )
            }
            if (beenOn == null && state.picking == null) {
                PrimaryButton(stringResource(R.string.mark_as_been), actions::startPicking, Modifier.fillMaxWidth(), enabled = !state.busy)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.open_in_maps), onMap, icon = SamFranIcons.map)
                SecondaryButton(stringResource(R.string.edit), onEdit, icon = SamFranIcons.edit)
            }
        }
        state.picking?.let { picking ->
            SamFranCard {
                DateField(label = stringResource(R.string.when_did_you_go), date = picking, max = state.today, onChange = actions::setPicking)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton(stringResource(R.string.save), actions::saveBeen, enabled = !state.busy)
                    SecondaryButton(stringResource(R.string.cancel), actions::cancelPicking, enabled = !state.busy)
                }
            }
        }
        state.problem?.problem()?.let { ErrorText(it) }

        if (state.beenOn != null) Visits(state, actions)

        SamFranCard {
            CardTitle(stringResource(R.string.ratings))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.you), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                StarPicker(place.myStars, actions::rate, enabled = !state.busy)
            }
            val theirs = place.ratings.firstOrNull { !it.me }
            val partner = theirs?.name ?: state.space?.partner?.name
            if (partner != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(partner, state.space?.toneOf(partner) ?: Tone.B)
                    Spacer(Modifier.width(10.dp))
                    Text(partner, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (theirs != null) Stars(theirs.stars) else Hint(stringResource(R.string.not_rated_yet))
                }
            }
        }

        if (place.notes.isNotBlank()) {
            SamFranCard(spacing = 8) {
                CardTitle(stringResource(R.string.notes))
                Text(place.notes, style = MaterialTheme.typography.bodyLarge)
            }
        }

        Comments(state, actions)

        LinkButton(stringResource(R.string.delete_this_place), { confirmDelete = true }, enabled = !state.busy, danger = true)
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_place_title, state.place?.name.orEmpty())) },
            text = { Text(stringResource(R.string.delete_place_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.delete()
                }) { Text(stringResource(R.string.delete), color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = colors.surface,
        )
    }
}

/** What the two of you said about it, oldest first, and a box to add to it (web/src/features/restaurants/Comments.tsx). */
@Composable
private fun Comments(state: PlaceUiState, actions: PlaceActions) {
    val colors = SamFranTheme.colors
    val locale = currentLocale
    val comments = state.place?.comments.orEmpty()
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    SamFranCard {
        CardTitle(stringResource(R.string.comments))
        if (comments.isEmpty()) {
            Hint(stringResource(R.string.no_comments))
        } else {
            comments.forEach { c: Comment ->
                CommentRow(c, state.space, state.busy) { deleting = c.id }
            }
        }
        OutlinedTextField(
            value = state.draft,
            onValueChange = actions::setDraft,
            placeholder = { Text(stringResource(R.string.add_comment)) },
            minLines = 2,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PrimaryButton(stringResource(R.string.post), actions::postComment, enabled = !state.busy && state.draft.isNotBlank())
        }
    }

    deleting?.let { id ->
        DeleteCommentDialog(
            onConfirm = {
                deleting = null
                actions.deleteComment(id)
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
internal fun CommentRow(c: Comment, space: com.rudnam.samfran.core.model.Space?, busy: Boolean, onDelete: () -> Unit) {
    val colors = SamFranTheme.colors
    val locale = currentLocale
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Avatar(c.by, space?.toneOf(c.by) ?: Tone.B)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (c.me) stringResource(R.string.you) else c.by, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(Dates.moment(c.createdAt, locale), style = MaterialTheme.typography.bodySmall, color = colors.muted, modifier = Modifier.weight(1f))
                if (c.me) {
                    Text(
                        stringResource(R.string.delete),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !busy, role = Role.Button, onClick = onDelete)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Text(c.body, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun DeleteCommentDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = SamFranTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_comment_title)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete), color = colors.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        containerColor = colors.surface,
    )
}

package com.rudnam.samfran.feature.places.wrapped

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.Wrapped
import com.rudnam.samfran.core.ui.currentLocale
import com.rudnam.samfran.core.ui.problem
import com.rudnam.samfran.feature.places.R
import com.rudnam.samfran.feature.places.navigation.PlacesNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun WrappedDestination(navigation: PlacesNavigation, viewModel: WrappedViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val year = state.year
    if (year == null) {
        Opening(state, onRetry = viewModel::load, onClose = navigation::back)
    } else {
        WrappedStory(year, state.space, state.song, onClose = navigation::back)
    }
}

/** While the year and its song come; or what went wrong. */
@Composable
private fun Opening(state: WrappedUiState, onRetry: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Wr.Night).windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        val problem = state.problem
        if (problem == null) {
            CircularProgressIndicator(color = Wr.Glow, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
        } else {
            Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(problem.problem() ?: stringResource(R.string.wr_failed), style = body(16.sp, Wr.Sand), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                TextButton(onClick = onRetry) { Text(stringResource(R.string.wr_retry), style = body(15.sp, Wr.Glow, FontWeight.Bold)) }
            }
        }
        CloseButton(onClose, Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

/** With animations switched off on the phone, each page shows as it ends. */
private fun animationsOff(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private data class SavedToast(val messageRes: Int, val uri: Uri? = null, val mime: String = "", val error: Boolean = false)

private enum class ExportKind { Image, Video }

private data class ExportStageContent(
    val shareCard: Boolean = false,
    val frame: ExportFrame? = null,
)

/**
 * The year as a story, one page at a time, to [song]: tap the right of the
 * screen for the next page and the left to see one again; hold to pause.
 * [startAt] and [frozenAt] are for screenshots: a page, at a moment, still.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WrappedStory(
    w: Wrapped,
    space: Space?,
    song: File?,
    onClose: () -> Unit,
    startAt: Int = 0,
    frozenAt: Long? = null,
) {
    val context = LocalContext.current
    val locale = currentLocale
    val leaves = remember(w) { w.leaves() }
    var page by rememberSaveable { mutableIntStateOf(startAt.coerceIn(0, leaves.lastIndex)) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var held by remember { mutableStateOf(false) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var saveSheetOpen by remember { mutableStateOf(false) }
    var exportKind by remember { mutableStateOf<ExportKind?>(null) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var exportWidth by remember { mutableIntStateOf(1080) }
    var stageContent by remember { mutableStateOf<ExportStageContent?>(null) }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    var toast by remember { mutableStateOf<SavedToast?>(null) }
    // Watching again starts the song again too.
    var round by remember { mutableIntStateOf(0) }
    val still = remember { frozenAt != null || animationsOff(context) }
    val resumed by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val playing = !held && !saveSheetOpen && exportKind == null && resumed.isAtLeast(Lifecycle.State.RESUMED) && frozenAt == null
    val leaf = leaves[page]
    val length = leaf.length(w)

    fun go(to: Int) {
        page = to.coerceIn(0, leaves.lastIndex)
        elapsed = 0L
    }

    // Dismiss confirmation toast after a few seconds.
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(4_500)
            toast = null
        }
    }

    // The clock: runs while playing; at a page's end, the next.
    LaunchedEffect(page, playing, round) {
        if (!playing) return@LaunchedEffect
        var last = withFrameMillisCompat()
        while (true) {
            val now = withFrameMillisCompat()
            elapsed += now - last
            last = now
            if (length != null && elapsed >= length && page < leaves.lastIndex) {
                go(page + 1)
                return@LaunchedEffect
            }
        }
    }

    // The status bar's icons, dark on the light pages.
    val view = LocalView.current
    DisposableEffect(leaf) {
        val window = context.activity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = leaf.light
        onDispose { if (before != null) controller.isAppearanceLightStatusBars = before }
    }

    Song(song, w.music?.startMs ?: 0, playing, muted, round)

    // Sharing: a Full HD card of the year, drawn off screen and saved as a picture.
    val card = rememberGraphicsLayer()
    val exportLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()

    fun shareUri(uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val share: () -> Unit = {
        scope.launch {
            val bitmap = card.toImageBitmap().asAndroidBitmap()
            val file = withContext(Dispatchers.IO) {
                File(context.cacheDir, "photos/our-${w.year}.png").apply {
                    parentFile?.mkdirs()
                    outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            shareUri(uri, "image/png")
        }
    }

    fun startSaveImage(targetLeaf: Leaf) {
        saveSheetOpen = false
        toast = null
        exportJob?.cancel()
        exportJob = scope.launch {
            exportKind = ExportKind.Image
            exportProgress = 0f
            exportWidth = 1080
            try {
                preloadWrappedPhotos(context, w)
                stageContent = if (targetLeaf == Leaf.Outro) {
                    ExportStageContent(shareCard = true)
                } else {
                    ExportStageContent(frame = ExportFrame(targetLeaf, THE_END))
                }
                // Wait two frames so layout and preloaded images settle before capture.
                withFrameNanos { }
                withFrameNanos { }
                val bmp = exportLayer.toImageBitmap().asAndroidBitmap()
                val suffix = if (targetLeaf == Leaf.Outro) "card" else targetLeaf.name.lowercase()
                val uri = saveWrappedImage(context, bmp, "samfran-${w.year}-$suffix.png")
                toast = if (uri != null) {
                    SavedToast(R.string.wr_saved_pictures, uri, "image/png")
                } else {
                    SavedToast(R.string.wr_save_failed, error = true)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                toast = SavedToast(R.string.wr_save_failed, error = true)
            } finally {
                stageContent = null
                exportKind = null
            }
        }
    }

    fun startSaveVideo(fullStory: Boolean, targetLeaf: Leaf) {
        saveSheetOpen = false
        toast = null
        exportJob?.cancel()
        exportJob = scope.launch {
            exportKind = ExportKind.Video
            exportProgress = 0f
            val cache = File(context.cacheDir, "wrapped").apply { mkdirs() }
            val videoTemp = File(cache, "export-video.mp4").apply { delete() }
            var encoder: WrappedVideoEncoder? = null
            var finalFile: File? = null
            try {
                preloadWrappedPhotos(context, w)
                val enc = withContext(Dispatchers.Default) { WrappedVideoEncoder.open(videoTemp) }
                encoder = enc
                exportWidth = enc.width
                val timeline = if (fullStory) WrappedTimeline.fullStory(w) else WrappedTimeline.singlePage(w, targetLeaf)
                val total = timeline.frames.size.coerceAtLeast(1)
                for (i in timeline.frames.indices) {
                    stageContent = ExportStageContent(frame = timeline.frames[i])
                    withFrameNanos { }
                    if (i == 0) withFrameNanos { }
                    val bmp = exportLayer.toImageBitmap().asAndroidBitmap()
                    withContext(Dispatchers.Default) { enc.encodeFrame(bmp) }
                    exportProgress = 0.90f * (i + 1) / total
                }
                withContext(Dispatchers.Default) { enc.finish() }
                encoder = null

                exportProgress = 0.94f
                val muxed = if (fullStory && song != null) {
                    muxSongIntoVideo(videoTemp, song, w.music?.startMs ?: 0, timeline.totalDurationMs, cache)
                } else {
                    videoTemp
                }
                finalFile = muxed
                exportProgress = 0.98f
                val fileName = if (fullStory) "samfran-${w.year}.mp4" else "samfran-${w.year}-${targetLeaf.name.lowercase()}.mp4"
                val uri = saveWrappedVideoToGallery(context, muxed, fileName)
                toast = if (uri != null) {
                    SavedToast(R.string.wr_saved_movies, uri, "video/mp4")
                } else {
                    SavedToast(R.string.wr_save_failed, error = true)
                }
            } catch (c: CancellationException) {
                encoder?.abort()
                throw c
            } catch (_: Throwable) {
                encoder?.abort()
                toast = SavedToast(R.string.wr_save_failed, error = true)
            } finally {
                stageContent = null
                exportKind = null
                videoTemp.delete()
                if (finalFile != null && finalFile !== videoTemp) finalFile.delete()
            }
        }
    }

    val openSave: () -> Unit = { saveSheetOpen = true }
    val leafContext = LeafContext(
        w = w,
        space = space,
        locale = locale,
        onShare = share,
        onAgain = {
            round++
            go(0)
        },
        onSave = openSave,
    )
    val exportLeafContext = remember(w, space, locale) {
        LeafContext(w = w, space = space, locale = locale, onShare = {}, onAgain = {}, onSave = {}, forExport = true)
    }

    BackHandler(onBack = {
        when {
            exportKind != null -> exportJob?.cancel()
            saveSheetOpen -> saveSheetOpen = false
            else -> onClose()
        }
    })
    Box(Modifier.fillMaxSize().background(Wr.Night)) {
        // Off-screen Full HD stage for image & video export, behind the story and never shown.
        stageContent?.let { stage ->
            CompositionLocalProvider(LocalDensity provides Density(exportWidth / 360f, fontScale = 1f)) {
                Box(
                    Modifier
                        .requiredSize(360.dp, 640.dp)
                        .drawWithContent { exportLayer.record { this@drawWithContent.drawContent() } },
                ) {
                    if (stage.shareCard) {
                        ShareCard(w, space, locale)
                    } else if (stage.frame != null) {
                        val f = stage.frame
                        if (f.outgoing != null) {
                            Box(Modifier.fillMaxSize()) {
                                LeafContent(f.outgoing, exportLeafContext) { f.outgoingTimeMs }
                            }
                            Box(Modifier.fillMaxSize().alpha(f.alpha)) {
                                LeafContent(f.leaf, exportLeafContext) { f.timeMs }
                            }
                        } else {
                            LeafContent(f.leaf, exportLeafContext) { f.timeMs }
                        }
                    }
                }
            }
        }
        // The Full HD card to share, behind the story and never shown.
        if (leaf == Leaf.Outro) {
            CompositionLocalProvider(LocalDensity provides Density(3f, fontScale = 1f)) {
                Box(
                    Modifier
                        .requiredSize(360.dp, 640.dp)
                        .drawWithContent { card.record { this@drawWithContent.drawContent() } },
                ) { ShareCard(w, space, locale) }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(leaves.size) {
                    detectTapGestures(
                        onPress = {
                            held = true
                            tryAwaitRelease()
                            held = false
                        },
                        onTap = { at -> if (at.x < size.width / 3f) go(page - 1) else if (page < leaves.lastIndex) go(page + 1) },
                    )
                },
        ) {
            Crossfade(page, animationSpec = tween(240), label = "page") { p ->
                val time: Time = if (still) ({ frozenAt ?: THE_END }) else if (p == page) ({ elapsed }) else ({ leaves[p].length(w) ?: THE_END })
                LeafContent(leaves[p], leafContext, time)
            }
        }
        Chrome(
            count = leaves.size,
            page = page,
            done = { if (length == null) 1f else (elapsed.toFloat() / length).coerceIn(0f, 1f) },
            dark = leaf.light,
            muted = muted,
            hasSong = song != null,
            onSave = openSave,
            onMute = { muted = !muted },
            onClose = onClose,
        )
        toast?.let { t ->
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xEE241F1C))
                    .border(1.dp, if (t.error) Color(0x66FF8A7A) else Wr.Glow.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(t.messageRes),
                    style = body(14.sp, if (t.error) Color(0xFFFF9C8F) else Wr.Paper, FontWeight.SemiBold),
                    modifier = Modifier.weight(1f),
                )
                if (t.uri != null) {
                    TextButton(onClick = { shareUri(t.uri, t.mime) }) {
                        Text(stringResource(R.string.wr_share_saved), style = body(14.sp, Wr.Glow, FontWeight.Bold))
                    }
                }
            }
        }
        exportKind?.let { kind ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .pointerInput(Unit) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .padding(horizontal = 32.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF1F1916))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(24.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        stringResource(if (kind == ExportKind.Video) R.string.wr_saving_video else R.string.wr_saving_image),
                        style = body(17.sp, Wr.Paper, FontWeight.ExtraBold),
                    )
                    if (kind == ExportKind.Video) {
                        LinearProgressIndicator(
                            progress = { exportProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = Wr.Glow,
                            trackColor = Color.White.copy(alpha = 0.15f),
                        )
                        Text("${(exportProgress * 100).roundToInt()}%", style = body(13.sp, Wr.Sand, FontWeight.SemiBold))
                    } else {
                        CircularProgressIndicator(color = Wr.Glow, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
                    }
                    TextButton(onClick = { exportJob?.cancel() }) {
                        Text(stringResource(R.string.cancel), style = body(14.sp, Wr.Sand, FontWeight.Bold))
                    }
                }
            }
        }
    }
    if (saveSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { saveSheetOpen = false },
            containerColor = Color(0xFF1F1916),
            contentColor = Wr.Paper,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.wr_save_title, w.year), style = display(22.sp, Wr.Paper, -0.02f), modifier = Modifier.padding(bottom = 4.dp))
                SaveOptionRow(
                    title = stringResource(if (leaf == Leaf.Outro) R.string.wr_save_card else R.string.wr_save_page_image),
                    subtitle = stringResource(R.string.wr_save_image_sub),
                    accent = false,
                    onClick = { startSaveImage(leaf) },
                )
                SaveOptionRow(
                    title = stringResource(R.string.wr_save_page_video),
                    subtitle = stringResource(R.string.wr_save_video_sub),
                    accent = false,
                    onClick = { startSaveVideo(fullStory = false, targetLeaf = leaf) },
                )
                SaveOptionRow(
                    title = stringResource(R.string.wr_save_story_video),
                    subtitle = stringResource(if (song != null) R.string.wr_save_video_song_sub else R.string.wr_save_video_sub),
                    accent = true,
                    onClick = { startSaveVideo(fullStory = true, targetLeaf = leaf) },
                )
            }
        }
    }
}

@Composable
private fun SaveOptionRow(title: String, subtitle: String, accent: Boolean, onClick: () -> Unit) {
    val bg = if (accent) Wr.Glow.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f)
    val borderColor = if (accent) Wr.Glow.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = body(15.sp, Wr.Paper, FontWeight.Bold))
        Text(subtitle, style = body(12.sp, Wr.Sand))
    }
}

/** One frame's time, in milliseconds. */
private suspend fun withFrameMillisCompat(): Long = androidx.compose.runtime.withFrameMillis { it }

/** The bars along the top (one a page, filling as it plays), save, the sound and the way out. */
@Composable
private fun Chrome(
    count: Int,
    page: Int,
    done: () -> Float,
    dark: Boolean,
    muted: Boolean,
    hasSong: Boolean,
    onSave: () -> Unit,
    onMute: () -> Unit,
    onClose: () -> Unit,
) {
    val ink = if (dark) Wr.Ink else Color.White
    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(count) { i ->
                Canvas(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))) {
                    drawRect(ink.copy(alpha = 0.28f))
                    val f = when {
                        i < page -> 1f
                        i > page -> 0f
                        else -> done()
                    }
                    if (f > 0f) drawRect(ink, size = size.copy(width = size.width * f))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            SaveButton(ink, onSave)
            if (hasSong) SoundButton(muted, ink, onMute)
            CloseButton(onClose, tint = ink)
        }
    }
}

/** A download arrow for saving the page or story. */
@Composable
private fun SaveButton(tint: Color, onClick: () -> Unit) {
    val label = stringResource(R.string.wr_save)
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val u = size.width / 18f
            val s = 1.9f * u
            drawLine(tint, Offset(9f * u, 2f * u), Offset(9f * u, 12.5f * u), s, StrokeCap.Round)
            val arrow = androidx.compose.ui.graphics.Path().apply {
                moveTo(5f * u, 8.8f * u)
                lineTo(9f * u, 13f * u)
                lineTo(13f * u, 8.8f * u)
            }
            drawPath(arrow, tint, style = androidx.compose.ui.graphics.drawscope.Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(tint, Offset(3f * u, 16f * u), Offset(15f * u, 16f * u), s, StrokeCap.Round)
        }
    }
}

@Composable
private fun CloseButton(onClose: () -> Unit, modifier: Modifier = Modifier, tint: Color = Color.White) {
    val label = stringResource(R.string.close)
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val s = 2.dp.toPx()
            drawLine(tint, Offset.Zero, Offset(size.width, size.height), s, StrokeCap.Round)
            drawLine(tint, Offset(size.width, 0f), Offset(0f, size.height), s, StrokeCap.Round)
        }
    }
}

/** A speaker; crossed out when the song is off. */
@Composable
private fun SoundButton(muted: Boolean, tint: Color, onClick: () -> Unit) {
    val label = stringResource(if (muted) R.string.wr_unmute else R.string.wr_mute)
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val u = size.width / 20f
            val body = androidx.compose.ui.graphics.Path().apply {
                moveTo(2 * u, 7.5f * u); lineTo(6 * u, 7.5f * u); lineTo(10.5f * u, 3.5f * u); lineTo(10.5f * u, 16.5f * u); lineTo(6 * u, 12.5f * u); lineTo(2 * u, 12.5f * u); close()
            }
            drawPath(body, tint)
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8f * u, cap = StrokeCap.Round)
            if (muted) {
                drawLine(tint, Offset(13.5f * u, 7.5f * u), Offset(18.5f * u, 12.5f * u), 1.8f * u, StrokeCap.Round)
                drawLine(tint, Offset(18.5f * u, 7.5f * u), Offset(13.5f * u, 12.5f * u), 1.8f * u, StrokeCap.Round)
            } else {
                drawArc(tint, -50f, 100f, false, Offset(7f * u, 6f * u), androidx.compose.ui.geometry.Size(8f * u, 8f * u), style = stroke)
                drawArc(tint, -55f, 110f, false, Offset(5f * u, 3f * u), androidx.compose.ui.geometry.Size(14f * u, 14f * u), style = stroke)
            }
        }
    }
}

/**
 * The year's song, from its chosen start, fading in; it pauses with the
 * story and starts again with [round] (Watch again).
 */
@Composable
private fun Song(file: File?, startMs: Int, playing: Boolean, muted: Boolean, round: Int) {
    if (file == null) return
    var player by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(file) {
        onDispose {
            player?.release()
            player = null
        }
    }
    LaunchedEffect(file) {
        val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val mp = MediaPlayer()
            runCatching {
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                mp.setDataSource(file.path)
                mp.prepare()
                mp.setVolume(0f, 0f)
                mp
            }.onFailure {
                mp.release()
            }.getOrNull()
        }
        player = prepared
    }
    val active = player ?: return
    var volume by remember { mutableStateOf(0f) }
    var from by remember { mutableIntStateOf(-1) }
    LaunchedEffect(active, playing, round) {
        if (playing) active.start() else if (active.isPlaying) active.pause()
    }
    // From the start (again, for Watch again), fading in over two seconds; in and out with the sound button.
    LaunchedEffect(active, muted, round) {
        if (from != round) {
            active.seekTo(startMs)
            volume = 0f
            from = round
        }
        val target = if (muted) 0f else 1f
        while (volume != target) {
            volume = if (volume < target) (volume + 0.025f).coerceAtMost(target) else (volume - 0.08f).coerceAtLeast(target)
            delay(50)
        }
    }
    LaunchedEffect(active) {
        snapshotFlow { volume }.collect { v -> active.setVolume(v * v, v * v) }
    }
}

/** The picture shared: the year in numbers, over the map as it ends. */
@Composable
private fun ShareCard(w: Wrapped, space: Space?, locale: java.util.Locale) {
    val end: Time = { THE_END }
    Column(Modifier.fillMaxSize().background(Wr.Ground)) {
        Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            space?.members?.takeIf { it.size == 2 }?.sortedBy { it.me }?.let { (a, b) ->
                Text("${a.name} & ${b.name}".uppercase(), style = kicker(Color(0xFFFFB37A)))
            }
            Text(stringResource(R.string.wr_card_title, w.year), style = display(44.sp, Color(0xFFF4EFFF), -0.035f))
        }
        val stops = remember(w) { w.located }
        if (stops.size >= 2) {
            RouteMap(stops, end, MAP_START_SHARE, locale, Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp))
        } else {
            Spacer(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, bottom = 32.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CardStat(w.places.toString(), stringResource(R.string.wr_places_label), Modifier.weight(1f))
            CardStat(w.cities.toString(), androidx.compose.ui.res.pluralStringResource(R.plurals.wr_cities_label, w.cities), Modifier.weight(1f))
            CardStat(w.photos.toString(), stringResource(R.string.wr_photos).lowercase(locale), Modifier.weight(1f))
        }
    }
}

private const val MAP_START_SHARE = 0

@Composable
private fun CardStat(big: String, sub: String, modifier: Modifier) {
    Column(modifier) {
        Text(big, style = display(30.sp, Color(0xFFF4EFFF)))
        Text(sub, style = body(12.sp, Wr.Lilac))
    }
}


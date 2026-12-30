package com.rudnam.samfran.feature.places.wrapped

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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

/**
 * The year as a story, one page at a time, to [song]: tap the right of the
 * screen for the next page and the left to see one again; hold to pause.
 * [startAt] and [frozenAt] are for screenshots: a page, at a moment, still.
 */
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
    // Watching again starts the song again too.
    var round by remember { mutableIntStateOf(0) }
    val still = remember { frozenAt != null || animationsOff(context) }
    val resumed by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val playing = !held && resumed.isAtLeast(Lifecycle.State.RESUMED) && frozenAt == null
    val leaf = leaves[page]
    val length = leaf.length(w)

    fun go(to: Int) {
        page = to.coerceIn(0, leaves.lastIndex)
        elapsed = 0L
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

    // Sharing: a card of the year, drawn off screen and saved as a picture.
    val card = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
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
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    val leafContext = LeafContext(w, space, locale, onShare = share, onAgain = {
        round++
        go(0)
    })

    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Wr.Night)) {
        // The card to share, behind the story and never shown.
        if (leaf == Leaf.Outro) {
            Box(
                Modifier
                    .size(360.dp, 640.dp)
                    .drawWithContent { card.record { this@drawWithContent.drawContent() } },
            ) { ShareCard(w, space, locale) }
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
            onMute = { muted = !muted },
            onClose = onClose,
        )
    }
}

/** One frame's time, in milliseconds. */
private suspend fun withFrameMillisCompat(): Long = androidx.compose.runtime.withFrameMillis { it }

/** The bars along the top (one a page, filling as it plays), the sound and the way out. */
@Composable
private fun Chrome(count: Int, page: Int, done: () -> Float, dark: Boolean, muted: Boolean, hasSong: Boolean, onMute: () -> Unit, onClose: () -> Unit) {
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
            if (hasSong) SoundButton(muted, ink, onMute)
            CloseButton(onClose, tint = ink)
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


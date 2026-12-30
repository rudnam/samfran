package com.rudnam.samfran

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.rudnam.samfran.core.data.SpaceRepository
import com.rudnam.samfran.core.data.WatchPlayer
import com.rudnam.samfran.core.data.WatchRepository
import com.rudnam.samfran.core.data.valueOrNull
import com.rudnam.samfran.core.model.PlayerSnapshot
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.WatchAction
import com.rudnam.samfran.core.model.WatchDid
import com.rudnam.samfran.core.model.WatchNote
import com.rudnam.samfran.core.model.WatchNotes
import com.rudnam.samfran.core.model.WatchSession
import com.rudnam.samfran.core.model.WatchState
import com.rudnam.samfran.core.model.WatchSync
import com.rudnam.samfran.core.model.WatchWait
import com.rudnam.samfran.core.model.YouTube
import com.rudnam.samfran.core.model.formatPlayTime
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watch together: while this person is in the session, a foreground service
 * (its notification shows what's playing) keeps this phone's YouTube in step
 * with it. It reads and steers YouTube through YouTube's media session, which
 * Android lets an app with notification access do ([YouTubeListener]), and
 * leaves the deciding to [WatchSync]. It hears the session from the server's
 * stream ([WatchRepository.live]) and looks again every second. It stops by
 * itself when this person leaves or the session ends.
 */
@AndroidEntryPoint
class WatchService : Service() {
    @Inject lateinit var watch: WatchRepository

    @Inject lateinit var spaces: SpaceRepository

    /** For the colour of whoever the pop-up is about. */
    private var space: Space? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sync = WatchSync()
    private val notes = WatchNotes()
    private val popup by lazy { WatchPopup(this, toneOf = { space?.toneOf(it) }, onDismiss = notes::dismiss) }

    /** The last video added that a notification told of, on a phone that can't show the pop-up. */
    private var notifiedOf = 0L
    private var running = false
    private var foreground = false
    private var controller: MediaController? = null
    private var sessions: MediaSessionManager? = null

    /** Since when this phone hasn't seen YouTube's player (0: it has), to say so. */
    private var blindSince = 0L

    /** The video asked to be opened by a tap, when it couldn't open by itself. */
    private var askedToOpen = 0L

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = tick()
        override fun onMetadataChanged(metadata: MediaMetadata?) = tick()
        override fun onSessionDestroyed() {
            controller?.unregisterCallback(this)
            controller = null
        }
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> attach(list.orEmpty()) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foreground) {
            ensureChannels(this)
            val n = notification(watch.state.value)
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIFICATION, n)
            foreground = true
        }
        if (!running) {
            running = true
            listen()
            // The stream keeps the state fresh; every answer updates it too.
            scope.launch { watch.live.collect { tick() } }
            scope.launch { spaces.space.collect { space = it } }
            scope.launch {
                while (isActive) {
                    tick()
                    delay(1_000)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun listen() {
        val manager = getSystemService(MediaSessionManager::class.java)
        val component = ComponentName(this, YouTubeListener::class.java)
        try {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, component, Handler(Looper.getMainLooper()))
            attach(manager.getActiveSessions(component))
            sessions = manager
        } catch (e: SecurityException) {
            // No notification access: YouTube opens at the right place, but isn't kept in step.
        }
    }

    private fun attach(list: List<MediaController>) {
        val youtube = list.firstOrNull { it.packageName == YouTube.PACKAGE }
        if (youtube?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(callback)
        controller = youtube
        youtube?.registerCallback(callback, Handler(Looper.getMainLooper()))
        tick()
    }

    private fun tick() {
        val state = watch.state.value
        val s = state?.session
        if (s == null || s.me?.joined != true) {
            stopSelf()
            return
        }
        // Not seeing YouTube: try again (notification access may have come since, or YouTube opened).
        if (sessions == null) {
            listen()
        } else if (controller == null) {
            runCatching { attach(sessions!!.getActiveSessions(ComponentName(this, YouTubeListener::class.java))) }
        }
        val now = SystemClock.elapsedRealtime()
        blindSince = if (controller != null) 0 else if (blindSince == 0L) now else blindSince
        val actions = sync.step(s, controller?.let(::snapshot), watch.serverNow(), now)
        actions.forEach { perform(it, s) }
        length.value = sync.lengthMs
        say(notes.step(s, now))
        val key = listOf(s.seq, s.videoId, s.title, s.playing, s.partner?.name, s.partner?.ready, s.partner?.joined, controller != null, state.queue.size)
        if (key != lastNotificationKey) {
            lastNotificationKey = key
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(state))
        }
    }

    private var lastNotificationKey: List<Any?>? = null

    /**
     * What the other person did, or why this phone waits, over YouTube. The
     * pop-up needs "display over other apps"; without it only a video added
     * to the queue is told, by a silent notification.
     */
    private fun say(note: WatchNote?) {
        if (Settings.canDrawOverlays(this)) {
            popup.show(note)
            return
        }
        val did = (note as? WatchNote.Did)?.did ?: return
        if (did.what != WatchDid.What.Queued || did.id == notifiedOf) return
        notifiedOf = did.id
        scope.launch { WatchNotifications.queued(this@WatchService, mapOf("who" to did.who, "title" to did.title, "video_id" to did.videoId), silent = true) }
    }

    private fun perform(action: WatchAction, s: WatchSession) {
        val controls = controller?.transportControls
        when (action) {
            is WatchAction.Open -> open(action.videoId, action.positionMs, s)
            WatchAction.Play -> controls?.play()
            WatchAction.Pause -> controls?.pause()
            is WatchAction.Seek -> controls?.seekTo(action.positionMs)
            is WatchAction.Report -> scope.launch { watch.control(action.seq, action.playing, action.positionMs) }
            is WatchAction.Ready -> scope.launch { watch.ready(action.seq, action.ready, action.why) }
            is WatchAction.Next -> scope.launch { watch.next(action.seq, skipped = false) }
            is WatchAction.Elsewhere -> scope.launch { offer(action) }
        }
    }

    /**
     * She opened another video in YouTube: once the server finds which it is,
     * a notification offers to play it for both. Nothing when it can't be
     * sure (it never guesses), or finding isn't set up.
     */
    private suspend fun offer(e: WatchAction.Elsewhere) {
        val video = watch.find(e.title, e.channel, e.durationMs).valueOrNull ?: return
        ensureChannels(this)
        val play = WatchActionReceiver.playForBoth(this, video.videoId, e.positionMs, e.atMs, e.durationMs)
        val n = Notification.Builder(this, CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_bear)
            .setContentTitle(getString(R.string.watch_play_for_both_ask))
            .setContentText(video.title.ifEmpty { e.title })
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setTimeoutAfter(OFFER_MS)
            .setContentIntent(play)
            .addAction(Notification.Action.Builder(null, getString(R.string.watch_play_for_both), play).build())
            .build()
        getSystemService(NotificationManager::class.java).notify(OFFER_NOTIFICATION, n)
    }

    /**
     * Opens the video in YouTube. Android lets an app in the background open
     * another app's screen only with "display over other apps"; without it,
     * a notification asks for a tap.
     */
    private fun open(videoId: String, positionMs: Long, s: WatchSession) {
        val intent = youtube(videoId, positionMs)
        if (inFront() || Settings.canDrawOverlays(this)) {
            runCatching { startActivity(intent) }
            return
        }
        if (askedToOpen == s.seq) return
        askedToOpen = s.seq
        ensureChannels(this)
        val tap = PendingIntent.getActivity(this, 60, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_bear)
            .setContentTitle(getString(R.string.watch_tap_to_play, s.title.ifEmpty { getString(R.string.watch_youtube_video) }))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .build()
        getSystemService(NotificationManager::class.java).notify(TAP_NOTIFICATION, n)
    }

    private fun inFront(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun notification(state: WatchState?): Notification {
        val s = state?.session
        val partner = s?.partner?.name.orEmpty()
        val video = s?.title?.ifEmpty { getString(R.string.watch_youtube_video) }.orEmpty()
        val waitingForPartner = s?.waitingFor?.any { !it.me } == true
        val title = when {
            s == null -> getString(R.string.watch_title_alone)
            waitingForPartner -> getString(R.string.watch_waiting_for, partner)
            partner.isNotEmpty() -> getString(R.string.watch_with, partner)
            else -> getString(R.string.watch_title_alone)
        }
        val blind = blindSince != 0L && SystemClock.elapsedRealtime() - blindSince > BLIND_MS
        val body = when {
            s == null -> ""
            blind && sessions == null -> getString(R.string.watch_no_access)
            blind -> getString(R.string.watch_no_youtube)
            waitingForPartner && s.partner?.invited == true -> getString(R.string.watch_asked_to_join, partner)
            waitingForPartner && s.partner?.why == WatchWait.Ad -> getString(R.string.watch_note_ad, partner)
            waitingForPartner && s.partner?.why == WatchWait.Elsewhere -> getString(R.string.watch_note_elsewhere, partner)
            waitingForPartner -> getString(R.string.watch_partner_loading, partner, formatPlayTime(s.positionMs))
            else -> video
        }
        val time = if (s == null || blind) null else formatPlayTime(s.positionAt(watch.serverNow()), sync.lengthMs)
        val queue = state?.queue.orEmpty()
        val upNext = if (queue.isEmpty()) {
            emptyList()
        } else {
            listOf(getString(R.string.watch_up_next, queue.size)) +
                queue.take(NEXT_SHOWN).mapIndexed { i, it -> "${i + 1}. " + it.title.ifEmpty { getString(R.string.watch_youtube_video) }.oneLine() }
        }
        val text = (listOfNotNull(body.ifEmpty { null }, time) + upNext).joinToString("\n")
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bear)
            .setContentTitle(title)
            .setContentText(listOfNotNull(time, body.ifEmpty { null }).joinToString(" · "))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(ShiftPrompt.open(this, 61, "watch"))
        val duration = sync.lengthMs
        if (s != null && !blind && duration > 0) b.setProgress(duration.toInt(), s.positionAt(watch.serverNow()).coerceIn(0, duration).toInt(), false)
        if (s != null && state.queue.isNotEmpty()) {
            b.addAction(Notification.Action.Builder(null, getString(R.string.watch_skip), WatchActionReceiver.intent(this, WatchActionReceiver.SKIP, s.seq)).build())
        }
        b.addAction(Notification.Action.Builder(null, getString(R.string.watch_queue), ShiftPrompt.open(this, 61, "watch")).build())
        b.addAction(Notification.Action.Builder(null, getString(R.string.watch_leave), WatchActionReceiver.intent(this, WatchActionReceiver.LEAVE, 0)).build())
        return b.build()
    }

    override fun onDestroy() {
        controller?.unregisterCallback(callback)
        sessions?.removeOnActiveSessionsChangedListener(sessionsChanged)
        scope.cancel()
        popup.close()
        length.value = 0
        getSystemService(NotificationManager::class.java).cancel(TAP_NOTIFICATION)
        getSystemService(NotificationManager::class.java).cancel(OFFER_NOTIFICATION)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION = 7_401
        private const val TAP_NOTIFICATION = 7_402
        const val INVITE_NOTIFICATION = 7_403
        const val OFFER_NOTIFICATION = 7_404
        const val QUEUE_NOTIFICATION = 7_405

        /** The playing video's length, for the Watch together page; 0 when not known. */
        val length = MutableStateFlow(0L)

        /** How many of the queue the notification lists. */
        private const val NEXT_SHOWN = 3

        /** Short enough not to wrap in a notification. */
        private fun String.oneLine() = if (length <= 40) this else take(39).trimEnd() + "…"

        /** How long "Play for both?" stays up. */
        private const val OFFER_MS = 60_000L

        /** How long without seeing YouTube before the notification says so. */
        const val BLIND_MS = 5_000L
        const val CHANNEL = "watch"
        const val CHANNEL_INVITES = "watch_invites"
        const val CHANNEL_QUEUE = "watch_queue"

        fun ensureChannels(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.channel_watch), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_INVITES, c.getString(R.string.channel_watch_invites), NotificationManager.IMPORTANCE_HIGH))
            // A sound, without coming up over what's on screen.
            nm.createNotificationChannel(NotificationChannel(CHANNEL_QUEUE, c.getString(R.string.channel_watch_queue), NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun youtube(videoId: String, positionMs: Long): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(YouTube.watchUrl(videoId, positionMs)))
                .setPackage(YouTube.PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** What YouTube's player says now. */
        fun snapshot(c: MediaController): PlayerSnapshot {
            val st = c.playbackState
            val md = c.metadata
            val state = st?.state ?: PlaybackState.STATE_NONE
            val playing = state == PlaybackState.STATE_PLAYING
            val position = when {
                st == null -> 0L
                playing -> st.position + ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
                else -> st.position
            }
            return PlayerSnapshot(
                title = md?.getString(MediaMetadata.METADATA_KEY_TITLE),
                playing = playing,
                buffering = state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING,
                stopped = state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE || state == PlaybackState.STATE_ERROR,
                positionMs = position.coerceAtLeast(0),
                durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0,
                artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            )
        }
    }
}

/**
 * Notification access, which Android asks for to let an app see and steer
 * other apps' players (YouTube's). It reads no notifications.
 */
class YouTubeListener : NotificationListenerService()

/** Skip and Leave on the session's notification, Not now on an invitation, and Play for both. */
@AndroidEntryPoint
class WatchActionReceiver : BroadcastReceiver() {
    @Inject lateinit var watch: WatchRepository

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    SKIP -> watch.next(intent.getLongExtra(EXTRA_SEQ, 0), skipped = true)
                    LEAVE -> watch.leave()
                    PLAY_FOR_BOTH -> {
                        context.getSystemService(NotificationManager::class.java).cancel(WatchService.OFFER_NOTIFICATION)
                        // Where her video is now: where it was when offered, as it has played on since.
                        val at = intent.getLongExtra(EXTRA_POSITION, 0) + SystemClock.elapsedRealtime() - intent.getLongExtra(EXTRA_AT, 0)
                        val duration = intent.getLongExtra(EXTRA_DURATION, 0)
                        watch.start(intent.getStringExtra(EXTRA_VIDEO).orEmpty(), if (duration > 0) at.coerceAtMost(duration) else at)
                    }
                    DECLINE -> {
                        context.getSystemService(NotificationManager::class.java).cancel(WatchService.INVITE_NOTIFICATION)
                        watch.decline()
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val SKIP = "com.rudnam.samfran.watch.SKIP"
        const val LEAVE = "com.rudnam.samfran.watch.LEAVE"
        const val DECLINE = "com.rudnam.samfran.watch.DECLINE"
        const val PLAY_FOR_BOTH = "com.rudnam.samfran.watch.PLAY_FOR_BOTH"
        private const val EXTRA_SEQ = "seq"
        private const val EXTRA_VIDEO = "video_id"
        private const val EXTRA_POSITION = "position_ms"
        private const val EXTRA_AT = "at"
        private const val EXTRA_DURATION = "duration_ms"

        fun playForBoth(c: Context, videoId: String, positionMs: Long, atElapsed: Long, durationMs: Long): PendingIntent = PendingIntent.getBroadcast(
            c, PLAY_FOR_BOTH.hashCode(),
            Intent(c, WatchActionReceiver::class.java).setAction(PLAY_FOR_BOTH)
                .putExtra(EXTRA_VIDEO, videoId).putExtra(EXTRA_POSITION, positionMs)
                .putExtra(EXTRA_AT, atElapsed).putExtra(EXTRA_DURATION, durationMs),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun intent(c: Context, action: String, seq: Long): PendingIntent = PendingIntent.getBroadcast(
            c, action.hashCode(),
            Intent(c, WatchActionReceiver::class.java).setAction(action).putExtra(EXTRA_SEQ, seq),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** The other person asks to watch together (push type watch_invite), or queued a video (watch_queued). */
object WatchNotifications {
    private const val EXTRA_TITLES = "com.rudnam.samfran.watch.titles"

    /** Lines a grown notification shows; it still counts the rest. */
    private const val TITLES_SHOWN = 6

    /**
     * A video added to the queue. While the last one's notification is still
     * up, this joins it ("Sam added 3 videos"), without another sound.
     */
    suspend fun queued(c: Context, data: Map<String, String>, silent: Boolean = false) {
        WatchService.ensureChannels(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        val picture = data["video_id"]?.takeIf { it.isNotEmpty() }?.let { thumbnail(c, it) }
        val who = data["who"].orEmpty()
        val title = data["title"].orEmpty().ifEmpty { c.getString(R.string.watch_youtube_video) }
        val before = nm.activeNotifications.firstOrNull { it.id == WatchService.QUEUE_NOTIFICATION }
            ?.notification?.extras?.getStringArrayList(EXTRA_TITLES).orEmpty()
        val titles = ArrayList(listOf(title) + before)
        val b = Notification.Builder(c, if (silent) WatchService.CHANNEL else WatchService.CHANNEL_QUEUE)
            .setSmallIcon(R.drawable.ic_stat_bear)
            .setContentTitle(if (titles.size == 1) c.getString(R.string.watch_queued, who) else c.getString(R.string.watch_queued_many, who, titles.size))
            .setContentText(title)
            .setCategory(Notification.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(ShiftPrompt.open(c, 63, "watch"))
            .addExtras(Bundle().apply { putStringArrayList(EXTRA_TITLES, titles) })
        if (titles.size > 1) b.setStyle(Notification.InboxStyle().also { s -> titles.take(TITLES_SHOWN).forEach(s::addLine) })
        picture?.let(b::setLargeIcon)
        nm.notify(WatchService.QUEUE_NOTIFICATION, b.build())
    }

    /** The video's picture, or null when it doesn't come soon. */
    private suspend fun thumbnail(c: Context, videoId: String): Bitmap? = withTimeoutOrNull(5_000) {
        val request = ImageRequest.Builder(c).data(YouTube.thumbnail(videoId)).allowHardware(false).build()
        (SingletonImageLoader.get(c).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    fun invite(c: Context, data: Map<String, String>) {
        WatchService.ensureChannels(c)
        val who = data["who"].orEmpty()
        val title = data["title"].orEmpty().ifEmpty { c.getString(R.string.watch_youtube_video) }
        val position = data["position_ms"]?.toLongOrNull() ?: 0
        val text = if (position > 0) c.getString(R.string.watch_invite_from, title, formatPlayTime(position)) else title
        val n = Notification.Builder(c, WatchService.CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_bear)
            .setContentTitle(c.getString(R.string.watch_invite, who))
            .setContentText(text)
            .setCategory(Notification.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            // As long as the server waits for an answer (watch.InviteFor).
            .setTimeoutAfter(2 * 60 * 1000L)
            .setContentIntent(ShiftPrompt.open(c, 62, "watch?join=1"))
            .addAction(Notification.Action.Builder(null, c.getString(R.string.watch_join), ShiftPrompt.open(c, 62, "watch?join=1")).build())
            .addAction(Notification.Action.Builder(null, c.getString(R.string.watch_not_now), WatchActionReceiver.intent(c, WatchActionReceiver.DECLINE, 0)).build())
            .build()
        c.getSystemService(NotificationManager::class.java).notify(WatchService.INVITE_NOTIFICATION, n)
    }
}

@Singleton
class AndroidWatchPlayer @Inject constructor(@ApplicationContext private val context: Context) : WatchPlayer {
    private val control = MutableStateFlow(false)
    private val overlay = MutableStateFlow(false)
    override val lengthMs: StateFlow<Long> = WatchService.length
    override val canControl: StateFlow<Boolean> = control
    override val canOpen: StateFlow<Boolean> = overlay

    init {
        check()
    }

    override fun check() {
        control.value = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        overlay.value = Settings.canDrawOverlays(context)
    }

    override fun openControlSettings() {
        val component = ComponentName(context, YouTubeListener::class.java).flattenToString()
        val detail = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
        } else {
            null
        }
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        // Some phones don't have the page for one app: the list instead.
        runCatching { context.startActivity((detail ?: list).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            runCatching { context.startActivity(list.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    override fun openOverlaySettings() {
        val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }.onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    override fun showYouTube() {
        val i = context.packageManager.getLaunchIntentForPackage(YouTube.PACKAGE)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
        runCatching { context.startActivity(i) }
    }

    override fun queueSeen() = context.getSystemService(NotificationManager::class.java).cancel(WatchService.QUEUE_NOTIFICATION)

    override fun begin() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java)) }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal interface WatchModule {
    @Binds fun watchPlayer(impl: AndroidWatchPlayer): WatchPlayer
}

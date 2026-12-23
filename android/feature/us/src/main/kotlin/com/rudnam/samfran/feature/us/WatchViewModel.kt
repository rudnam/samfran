package com.rudnam.samfran.feature.us

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.SpaceRepository
import com.rudnam.samfran.core.data.WatchPlayer
import com.rudnam.samfran.core.data.WatchRepository
import com.rudnam.samfran.core.model.SharedVideo
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.WatchState
import com.rudnam.samfran.core.model.YouTube
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WatchUiState(
    val watch: WatchState? = null,
    val space: Space? = null,
    /** This phone lets SamFran see and control YouTube (notification access). */
    val canControl: Boolean = false,
    /** This phone lets SamFran open YouTube from the background (display over other apps). */
    val canOpen: Boolean = false,
    /** The playing video's length; 0 when this phone's YouTube hasn't said. */
    val lengthMs: Long = 0,
    /** A video shared from YouTube, waiting for Watch or Save. */
    val shared: String? = null,
    /** The shared video's title and channel; null while YouTube is asked. */
    val sharedVideo: SharedVideo? = null,
    val busy: Boolean = false,
    /** Paste a link found none on the clipboard. */
    val noLink: Boolean = false,
    val problem: Outcome<Any>? = null,
    /** The server's clock, for where a playing video is. */
    val serverNowMs: Long = 0,
)

interface WatchActions {
    fun openControlSettings()
    fun openOverlaySettings()
    /** Plays the shared video for both of you, from the start. */
    fun watchShared()
    fun queueShared()
    /** Adds the YouTube video a copied link is for to Up next. */
    fun queueLink(text: String?)
    fun dismissShared()
    fun join()
    fun decline()
    fun leave()
    fun skip()
    fun playQueued(id: Long)
    fun moveUp(id: Long)
    fun remove(id: Long)
}

/** Us › Watch together: the session, the queue, and a video shared from YouTube. */
@HiltViewModel
class WatchViewModel @Inject constructor(
    private val watch: WatchRepository,
    private val player: WatchPlayer,
    spaces: SpaceRepository,
) : ViewModel(), WatchActions {
    private val local = MutableStateFlow(WatchUiState())

    private val played = Channel<Unit>(Channel.BUFFERED)

    /** A shared video started for both at once (while watching). */
    val playedForBoth: Flow<Unit> = played.receiveAsFlow()

    val state: StateFlow<WatchUiState> = combine(
        local,
        watch.state,
        spaces.space,
        combine(player.canControl, player.canOpen, ::Pair),
        player.lengthMs,
    ) { s, w, space, (control, open), length ->
        s.copy(watch = w ?: s.watch, space = space, canControl = control, canOpen = open, lengthMs = length)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        viewModelScope.launch { watch.live.collect { } }
        viewModelScope.launch {
            val r = watch.refresh()
            if (r !is Outcome.Done) local.update { it.copy(problem = r) }
        }
        // The progress bar moves while the page is open.
        viewModelScope.launch {
            while (isActive) {
                local.update { it.copy(serverNowMs = watch.serverNow()) }
                delay(1_000)
            }
        }
    }

    /** Opened from a share or an invitation's Join. */
    fun opened(share: String?, join: Boolean) {
        if (share != null) viewModelScope.launch {
            // Watching already: it plays for both at once, and YouTube comes back to the front with it.
            val now = watch.state.value ?: (watch.refresh() as? Outcome.Done)?.value
            if (now?.session?.me?.joined == true) {
                run({ watch.start(share, 0) }) {
                    player.begin()
                    played.trySend(Unit)
                }
                return@launch
            }
            local.update { it.copy(shared = share, sharedVideo = null) }
            launch {
                // Not found or offline: named "Watch together" rather than left loading.
                val v = (watch.video(share) as? Outcome.Done)?.value ?: SharedVideo(share, "", "")
                local.update { if (it.shared == share) it.copy(sharedVideo = v) else it }
            }
        }
        if (join) join()
    }

    /** The page came back into view: Settings may have changed what's allowed. */
    fun resumed() {
        player.check()
        player.queueSeen()
        viewModelScope.launch { watch.refresh() }
        if (watch.state.value?.session?.me?.joined == true) player.begin()
    }

    private fun run(block: suspend () -> Outcome<Any>, after: () -> Unit = {}) {
        if (local.value.busy) return
        local.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            val r = block()
            local.update { it.copy(busy = false, problem = r.takeIf { it !is Outcome.Done }) }
            if (r is Outcome.Done) after()
        }
    }

    override fun openControlSettings() = player.openControlSettings()

    override fun openOverlaySettings() = player.openOverlaySettings()

    override fun watchShared() {
        val id = local.value.shared ?: return
        run({ watch.start(id, 0) }) {
            local.update { it.copy(shared = null) }
            player.begin()
            // Back to YouTube, where it plays: left behind SamFran, YouTube may not take Play.
            player.showYouTube()
        }
    }

    override fun queueShared() {
        val id = local.value.shared ?: return
        run({ watch.queue(id) }) { local.update { it.copy(shared = null) } }
    }

    override fun queueLink(text: String?) {
        val id = YouTube.videoId(text)
        if (id == null) {
            local.update { it.copy(noLink = true) }
            return
        }
        local.update { it.copy(noLink = false) }
        run({ watch.queue(id) })
    }

    override fun dismissShared() = local.update { it.copy(shared = null) }

    override fun join() = run({ watch.join() }) { player.begin() }

    override fun decline() = run({ watch.decline() })

    override fun leave() = run({ watch.leave() })

    override fun skip() {
        val seq = state.value.watch?.session?.seq ?: return
        run({ watch.next(seq, skipped = true) })
    }

    override fun playQueued(id: Long) = run({ watch.startQueued(id) }) { player.begin() }

    override fun moveUp(id: Long) = run({ watch.moveUp(id) })

    override fun remove(id: Long) = run({ watch.unqueue(id) })
}

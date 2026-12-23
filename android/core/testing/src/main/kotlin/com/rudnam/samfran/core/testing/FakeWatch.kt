package com.rudnam.samfran.core.testing

import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.WatchRepository
import com.rudnam.samfran.core.model.SharedVideo
import com.rudnam.samfran.core.model.WatchState
import com.rudnam.samfran.core.model.WatchWait
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** Watch together with nothing playing: every call answers the state as it is. */
class FakeWatchRepository(state: WatchState = WatchState(null, emptyList(), 0)) : WatchRepository {
    override val state = MutableStateFlow<WatchState?>(state)
    override val live: Flow<WatchState> = this.state.filterNotNull()

    private fun answer(): Outcome<WatchState> = Outcome.Done(state.value!!)

    override fun serverNow() = 0L
    override suspend fun refresh() = answer()
    override suspend fun video(videoId: String): Outcome<SharedVideo> = Outcome.Done(SharedVideo(videoId, "", ""))
    override suspend fun find(title: String, channel: String?, durationMs: Long): Outcome<SharedVideo> = Outcome.Offline
    override suspend fun start(videoId: String, positionMs: Long) = answer()
    override suspend fun startQueued(id: Long) = answer()
    override suspend fun join() = answer()
    override suspend fun decline() = answer()
    override suspend fun leave() = answer()
    override suspend fun control(seq: Long, playing: Boolean, positionMs: Long) = answer()
    override suspend fun ready(seq: Long, ready: Boolean, why: WatchWait?) = answer()
    override suspend fun next(seq: Long, skipped: Boolean) = answer()
    override suspend fun queue(videoId: String) = answer()
    override suspend fun unqueue(id: Long) = answer()
    override suspend fun moveUp(id: Long) = answer()
}

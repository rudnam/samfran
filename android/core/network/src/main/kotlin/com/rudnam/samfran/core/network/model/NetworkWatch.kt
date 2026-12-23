package com.rudnam.samfran.core.network.model

import com.rudnam.samfran.core.model.QueueItem
import com.rudnam.samfran.core.model.SharedVideo
import com.rudnam.samfran.core.model.WatchDid
import com.rudnam.samfran.core.model.WatchPerson
import com.rudnam.samfran.core.model.WatchSession
import com.rudnam.samfran.core.model.WatchState
import com.rudnam.samfran.core.model.WatchWait
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Watch together (internal/watch), as GET /api/watch, its events and its other routes answer.

@Serializable
data class NetworkWatchState(
    val session: NetworkWatchSession? = null,
    val queue: List<NetworkQueueItem> = emptyList(),
    @SerialName("now_ms") val nowMs: Long = 0,
)

@Serializable
data class NetworkWatchSession(
    val seq: Long,
    val rev: Long = 0,
    @SerialName("video_id") val videoId: String,
    val title: String = "",
    val channel: String = "",
    val playing: Boolean = false,
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("at_ms") val atMs: Long = 0,
    val paused: Boolean = false,
    val finished: Boolean = false,
    @SerialName("started_by") val startedBy: String = "",
    val people: List<NetworkWatchPerson> = emptyList(),
    val did: NetworkWatchDid? = null,
)

@Serializable
data class NetworkWatchDid(
    val id: Long,
    val who: String = "",
    val me: Boolean = false,
    val what: String = "",
    @SerialName("from_ms") val fromMs: Long = 0,
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("video_id") val videoId: String = "",
    val title: String = "",
)

@Serializable
data class NetworkWatchPerson(
    val name: String = "",
    val me: Boolean = false,
    val joined: Boolean = false,
    val invited: Boolean = false,
    val ready: Boolean = false,
    val why: String = "",
)

@Serializable
data class NetworkSharedVideo(
    @SerialName("video_id") val videoId: String,
    val title: String = "",
    val channel: String = "",
)

@Serializable
data class NetworkWatchFind(
    val title: String,
    val channel: String = "",
    @SerialName("duration_ms") val durationMs: Long = 0,
)

fun NetworkSharedVideo.asModel() = SharedVideo(videoId, title, channel)

@Serializable
data class NetworkQueueItem(
    val id: Long,
    @SerialName("video_id") val videoId: String,
    val title: String = "",
    val channel: String = "",
    @SerialName("added_by") val addedBy: String = "",
)

@Serializable
data class NetworkWatchStart(
    @SerialName("video_id") val videoId: String? = null,
    @SerialName("queue_id") val queueId: Long? = null,
    @SerialName("position_ms") val positionMs: Long = 0,
)

@Serializable
data class NetworkWatchControl(val seq: Long, val playing: Boolean, @SerialName("position_ms") val positionMs: Long)

@Serializable
data class NetworkWatchReady(val seq: Long, val ready: Boolean, val why: String? = null)

@Serializable
data class NetworkWatchNext(val seq: Long, val skipped: Boolean)

@Serializable
data class NetworkVideo(@SerialName("video_id") val videoId: String)

fun NetworkWatchState.asModel() = WatchState(
    session = session?.let { s ->
        WatchSession(
            seq = s.seq, rev = s.rev, videoId = s.videoId, title = s.title, channel = s.channel, playing = s.playing,
            positionMs = s.positionMs, atMs = s.atMs, paused = s.paused, finished = s.finished, startedBy = s.startedBy,
            people = s.people.map { WatchPerson(it.name, it.me, it.joined, it.invited, it.ready, WatchWait.of(it.why)) },
            did = s.did?.let { WatchDid(it.id, it.who, it.me, WatchDid.What.of(it.what), it.fromMs, it.positionMs, it.videoId, it.title) },
        )
    },
    queue = queue.map { QueueItem(it.id, it.videoId, it.title, it.channel, it.addedBy) },
    nowMs = nowMs,
)

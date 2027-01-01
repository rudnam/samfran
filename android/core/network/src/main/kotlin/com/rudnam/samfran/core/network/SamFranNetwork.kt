package com.rudnam.samfran.core.network

import com.rudnam.samfran.core.network.model.NetworkActivity
import com.rudnam.samfran.core.network.model.NetworkAppCode
import com.rudnam.samfran.core.network.model.NetworkFeatures
import com.rudnam.samfran.core.network.model.NetworkAuthOptions
import com.rudnam.samfran.core.network.model.NetworkBusStops
import com.rudnam.samfran.core.network.model.NetworkBusStopInput
import com.rudnam.samfran.core.network.model.NetworkCredentials
import com.rudnam.samfran.core.network.model.NetworkDemo
import com.rudnam.samfran.core.network.model.NetworkDownloads
import com.rudnam.samfran.core.network.model.NetworkEmail
import com.rudnam.samfran.core.network.model.NetworkError
import com.rudnam.samfran.core.network.model.NetworkFoundStop
import com.rudnam.samfran.core.network.model.NetworkInviteLink
import com.rudnam.samfran.core.network.model.NetworkLookup
import com.rudnam.samfran.core.network.model.NetworkLookupResult
import com.rudnam.samfran.core.network.model.NetworkMcpToken
import com.rudnam.samfran.core.network.model.NetworkMe
import com.rudnam.samfran.core.network.model.NetworkName
import com.rudnam.samfran.core.network.model.NetworkReadProgress
import com.rudnam.samfran.core.network.model.NetworkReadStarted
import com.rudnam.samfran.core.network.model.NetworkBeen
import com.rudnam.samfran.core.network.model.NetworkVisitInput
import com.rudnam.samfran.core.network.model.NetworkRideDone
import com.rudnam.samfran.core.network.model.NetworkOnceDone
import com.rudnam.samfran.core.network.model.NetworkOnceStarted
import com.rudnam.samfran.core.network.model.NetworkPlace
import com.rudnam.samfran.core.network.model.NetworkPlaceInput
import com.rudnam.samfran.core.network.model.NetworkSaveShifts
import com.rudnam.samfran.core.network.model.NetworkShiftMonth
import com.rudnam.samfran.core.network.model.NetworkShiftSettings
import com.rudnam.samfran.core.network.model.NetworkShiftSettingsInput
import com.rudnam.samfran.core.network.model.NetworkSpace
import com.rudnam.samfran.core.network.model.NetworkCommentInput
import com.rudnam.samfran.core.network.model.NetworkCoverInput
import com.rudnam.samfran.core.network.model.NetworkStars
import com.rudnam.samfran.core.network.model.NetworkLockAnswer
import com.rudnam.samfran.core.network.model.NetworkLockAsk
import com.rudnam.samfran.core.network.model.NetworkLockInput
import com.rudnam.samfran.core.network.model.NetworkLockOverride
import com.rudnam.samfran.core.network.model.NetworkLockPage
import com.rudnam.samfran.core.network.model.NetworkLockRequest
import com.rudnam.samfran.core.network.model.NetworkPushToken
import com.rudnam.samfran.core.network.model.NetworkCheckIn
import com.rudnam.samfran.core.network.model.NetworkVideo
import com.rudnam.samfran.core.network.model.NetworkWatchControl
import com.rudnam.samfran.core.network.model.NetworkWatchFind
import com.rudnam.samfran.core.network.model.NetworkWatchNext
import com.rudnam.samfran.core.network.model.NetworkWatchReady
import com.rudnam.samfran.core.network.model.NetworkWatchStart
import com.rudnam.samfran.core.network.model.NetworkSharedVideo
import com.rudnam.samfran.core.network.model.NetworkWatchState
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import java.io.InputStream
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** A photo to send as it is: its kind, size and pixels, and a way to read it. */
class PhotoUpload(
    val name: String,
    val contentType: String,
    /** Bytes; -1 when not known. */
    val size: Long,
    val width: Int,
    val height: Int,
    val open: () -> java.io.InputStream,
)

/** [photo] as a request body, read as it's written, telling [onProgress] how far it's got. */
private class StreamBody(private val photo: PhotoUpload, private val onProgress: (Float) -> Unit) : okhttp3.RequestBody() {
    override fun contentType() = photo.contentType.toMediaType()
    override fun contentLength() = photo.size
    override fun writeTo(sink: okio.BufferedSink) {
        photo.open().use { input ->
            val buf = ByteArray(64 * 1024)
            var sent = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                sink.write(buf, 0, n)
                sent += n
                if (photo.size > 0) onProgress((sent.toFloat() / photo.size).coerceAtMost(1f))
            }
        }
    }
}

/** The session has ended (a 401 on a signed-in request): the app goes back to signing in. */
class SignedOutException : java.io.IOException("Not signed in")

/**
 * The server said no; [message] is its words for the user (internal/httpx).
 * [fromProxy]: the answer had no words of the server's, so it came from the
 * CDN or proxy in front of it (a server that's down or restarting).
 */
class ApiException(val status: Int, override val message: String, val fromProxy: Boolean = false) : Exception(message)

/** README.md's API table: what the app uses. Paths as the website calls them (web/src/api.ts). */
internal interface SamFranApi {
    @GET("api/me") suspend fun me(): NetworkMe
    @GET("api/auth/options") suspend fun authOptions(): NetworkAuthOptions
    @POST("api/login") suspend fun login(@Body body: NetworkCredentials): NetworkMe
    @POST("api/signup") suspend fun signup(@Body body: NetworkCredentials): NetworkMe
    @POST("api/demo") suspend fun demo(@Body body: NetworkDemo): NetworkMe
    @POST("api/auth/app-token") suspend fun appToken(@Body body: NetworkAppCode): NetworkMe
    @POST("api/logout") suspend fun logout(): Response<Unit>
    @POST("api/verify-email") suspend fun resendConfirmation(): Response<Unit>
    @POST("api/password/forgot") suspend fun forgotPassword(@Body body: NetworkEmail): Response<Unit>
    @GET("api/downloads") suspend fun downloads(@Query("since") since: Int? = null): NetworkDownloads

    @GET("api/space") suspend fun space(): NetworkSpace
    @PUT("api/space/me") suspend fun setMyName(@Body body: NetworkName): NetworkSpace
    @PUT("api/space/features") suspend fun setFeatures(@Body body: NetworkFeatures): NetworkSpace
    @POST("api/space/invite-link") suspend fun createInviteLink(): NetworkInviteLink
    @DELETE("api/space/invite-link") suspend fun cancelInviteLink(): NetworkSpace
    @DELETE("api/space/invites/{email}") suspend fun uninvite(@Path("email") email: String): NetworkSpace

    @GET("api/places") suspend fun places(): List<NetworkPlace>
    @GET("api/places/{id}") suspend fun place(@Path("id") id: Long): NetworkPlace
    @POST("api/places") suspend fun createPlace(@Body body: NetworkPlaceInput): NetworkPlace
    @PATCH("api/places/{id}") suspend fun updatePlace(@Path("id") id: Long, @Body body: NetworkPlaceInput): NetworkPlace
    @DELETE("api/places/{id}") suspend fun deletePlace(@Path("id") id: Long): Response<Unit>
    @PUT("api/places/{id}/been") suspend fun setBeen(@Path("id") id: Long, @Body body: NetworkBeen): NetworkPlace
    @DELETE("api/places/{id}/been") suspend fun clearBeen(@Path("id") id: Long): NetworkPlace
    @POST("api/places/{id}/visits") suspend fun addVisit(@Path("id") id: Long, @Body body: NetworkVisitInput): NetworkPlace
    @PATCH("api/places/{id}/visits/{visit}") suspend fun updateVisit(@Path("id") id: Long, @Path("visit") visit: Long, @Body body: NetworkVisitInput): NetworkPlace
    @DELETE("api/places/{id}/visits/{visit}") suspend fun deleteVisit(@Path("id") id: Long, @Path("visit") visit: Long): NetworkPlace
    @Multipart
    @POST("api/places/{id}/visits/{visit}/photos")
    suspend fun addPhoto(
        @Path("id") id: Long,
        @Path("visit") visit: Long,
        @Part width: MultipartBody.Part,
        @Part height: MultipartBody.Part,
        @Part thumb: MultipartBody.Part,
        @Part photo: MultipartBody.Part,
    ): NetworkPlace
    @DELETE("api/places/{id}/photos/{photo}") suspend fun deletePhoto(@Path("id") id: Long, @Path("photo") photo: Long): NetworkPlace
    @Streaming @GET suspend fun photo(@Url url: String): ResponseBody
    @PUT("api/places/{id}/cover") suspend fun setCover(@Path("id") id: Long, @Body body: NetworkCoverInput): NetworkPlace
    @POST("api/places/{id}/comments") suspend fun addComment(@Path("id") id: Long, @Body body: NetworkCommentInput): NetworkPlace
    @POST("api/places/{id}/visits/{visit}/comments") suspend fun addVisitComment(@Path("id") id: Long, @Path("visit") visit: Long, @Body body: NetworkCommentInput): NetworkPlace
    @DELETE("api/places/{id}/comments/{comment}") suspend fun deleteComment(@Path("id") id: Long, @Path("comment") comment: Long): NetworkPlace
    @PUT("api/places/{id}/rating") suspend fun rate(@Path("id") id: Long, @Body body: NetworkStars): NetworkPlace
    @POST("api/places/lookup") suspend fun lookup(@Body body: NetworkLookup): NetworkLookupResult
    @GET("api/places/search") suspend fun searchPlaces(@Query("q") q: String, @Query("lat") lat: Double?, @Query("lng") lng: Double?): List<com.rudnam.samfran.core.network.model.NetworkFoundPlace>
    @GET("api/places/suggest") suspend fun suggestPlaces(@Query("q") q: String, @Query("lat") lat: Double?, @Query("lng") lng: Double?, @Query("session") session: String): List<com.rudnam.samfran.core.network.model.NetworkFoundPlace>
    @GET("api/places/google/{id}") suspend fun placeDetails(@Path("id") id: String, @Query("session") session: String): com.rudnam.samfran.core.network.model.NetworkFoundPlace

    @GET("api/wrapped") suspend fun wrappedYears(): com.rudnam.samfran.core.network.model.NetworkWrappedYears
    @GET("api/wrapped/{year}") suspend fun wrapped(@Path("year") year: Int): com.rudnam.samfran.core.network.model.NetworkWrapped

    @GET("api/shifts") suspend fun shifts(@Query("month") month: String? = null): NetworkShiftMonth
    @PUT("api/shifts/month") suspend fun saveShifts(@Body body: NetworkSaveShifts): NetworkShiftMonth
    @GET("api/shifts/settings") suspend fun shiftSettings(): NetworkShiftSettings
    @PUT("api/shifts/settings") suspend fun saveShiftSettings(@Body body: NetworkShiftSettingsInput): NetworkShiftSettings
    @POST("api/shifts/feed") suspend fun feedOn(): NetworkShiftSettings
    @DELETE("api/shifts/feed") suspend fun feedOff(): NetworkShiftSettings

    @Multipart
    @POST("api/shifts/reads")
    suspend fun startRead(@Part photo: MultipartBody.Part): NetworkReadStarted
    @GET("api/shifts/reads/{id}") suspend fun readStatus(@Path("id") id: String): Response<ResponseBody>

    @GET("api/bus/stops") suspend fun busStops(): NetworkBusStops
    @POST("api/bus/stops") suspend fun addBusStop(@Body body: NetworkBusStopInput): NetworkBusStops
    @PUT("api/bus/stops/{id}") suspend fun changeBusStop(@Path("id") id: Long, @Body body: NetworkBusStopInput): NetworkBusStops
    @DELETE("api/bus/stops/{id}") suspend fun deleteBusStop(@Path("id") id: Long): NetworkBusStops
    @POST("api/bus/stops/{id}/use") suspend fun useBusStop(@Path("id") id: Long): NetworkBusStops
    @POST("api/bus/stops/{id}/done") suspend fun busRideDone(@Path("id") id: Long, @Body body: NetworkRideDone): NetworkBusStops
    @POST("api/bus/rides") suspend fun onceStarted(@Body body: NetworkOnceStarted): Response<Unit>
    @POST("api/bus/rides/done") suspend fun onceDone(@Body body: NetworkOnceDone): Response<Unit>
    @GET("api/bus/search") suspend fun searchStops(@Query("q") q: String, @Query("lat") lat: Double?, @Query("lng") lng: Double?): List<NetworkFoundStop>

    @GET("api/activity") suspend fun activity(@Query("bus") bus: Int? = null): List<NetworkActivity>

    @GET("api/locks") suspend fun locks(): NetworkLockPage
    @POST("api/locks") suspend fun addLock(@Body body: NetworkLockInput): NetworkLockPage
    @POST("api/locks/requests") suspend fun askLock(@Body body: NetworkLockAsk): NetworkLockRequest
    @GET("api/locks/requests/{id}") suspend fun lockRequest(@Path("id") id: Long): NetworkLockRequest
    @POST("api/locks/requests/{id}/answer") suspend fun answerLock(@Path("id") id: Long, @Body body: NetworkLockAnswer): NetworkLockRequest
    @DELETE("api/locks/requests/{id}") suspend fun cancelLockRequest(@Path("id") id: Long): NetworkLockRequest
    @POST("api/locks/{id}/override") suspend fun overrideLock(@Path("id") id: Long, @Body body: NetworkLockOverride): NetworkLockRequest
    @PUT("api/locks/check-in") suspend fun checkIn(@Body body: NetworkCheckIn): Response<Unit>
    @PUT("api/push/token") suspend fun savePushToken(@Body body: NetworkPushToken): Response<Unit>
    @HTTP(method = "DELETE", path = "api/push/token", hasBody = true) suspend fun forgetPushToken(@Body body: NetworkPushToken): Response<Unit>

    @GET("api/watch") suspend fun watch(): NetworkWatchState
    @GET("api/watch/video/{id}") suspend fun watchVideo(@Path("id") id: String): NetworkSharedVideo
    @POST("api/watch/find") suspend fun watchFind(@Body body: NetworkWatchFind): NetworkSharedVideo
    @POST("api/watch/start") suspend fun watchStart(@Body body: NetworkWatchStart): NetworkWatchState
    @POST("api/watch/join") suspend fun watchJoin(): NetworkWatchState
    @POST("api/watch/decline") suspend fun watchDecline(): NetworkWatchState
    @POST("api/watch/leave") suspend fun watchLeave(): NetworkWatchState
    @POST("api/watch/control") suspend fun watchControl(@Body body: NetworkWatchControl): NetworkWatchState
    @POST("api/watch/ready") suspend fun watchReady(@Body body: NetworkWatchReady): NetworkWatchState
    @POST("api/watch/next") suspend fun watchNext(@Body body: NetworkWatchNext): NetworkWatchState
    @POST("api/watch/queue") suspend fun queueAdd(@Body body: NetworkVideo): NetworkWatchState
    @DELETE("api/watch/queue/{id}") suspend fun queueRemove(@Path("id") id: Long): NetworkWatchState
    @POST("api/watch/queue/{id}/up") suspend fun queueUp(@Path("id") id: Long): NetworkWatchState

    @GET("api/mcp/tokens") suspend fun mcpTokens(): List<NetworkMcpToken>
    @DELETE("api/mcp/tokens/{id}") suspend fun deleteMcpToken(@Path("id") id: Long): Response<Unit>
}

/**
 * The API for the repositories. Every call fails with [ApiException] when
 * the server refuses (its message is for the user), an IOException when it
 * can't be reached, and [SignedOutException] when the session has ended.
 */
@Singleton
class SamFranNetwork @Inject constructor(retrofit: Retrofit, private val json: Json) {
    private val api = retrofit.create(SamFranApi::class.java)

    suspend fun me() = call { api.me() }
    suspend fun authOptions() = call { api.authOptions() }
    suspend fun login(email: String, password: String) = call { api.login(NetworkCredentials(email, password)) }
    suspend fun signup(email: String, password: String) = call { api.signup(NetworkCredentials(email, password)) }
    suspend fun startDemo(zone: String) = call { api.demo(NetworkDemo(zone)) }
    suspend fun appToken(code: String, verifier: String) = call { api.appToken(NetworkAppCode(code, verifier)) }
    suspend fun logout() = call { api.logout().orThrow() }
    suspend fun resendConfirmation() = call { api.resendConfirmation().orThrow() }
    suspend fun forgotPassword(email: String) = call { api.forgotPassword(NetworkEmail(email)).orThrow() }
    suspend fun downloads(since: Int? = null) = call { api.downloads(since) }

    suspend fun space() = call { api.space() }
    suspend fun setMyName(name: String) = call { api.setMyName(NetworkName(name)) }
    suspend fun setFeatures(shifts: Boolean? = null, ride: Boolean? = null, locks: Boolean? = null) = call { api.setFeatures(NetworkFeatures(shifts, ride, locks)) }
    suspend fun createInviteLink() = call { api.createInviteLink() }
    suspend fun cancelInviteLink() = call { api.cancelInviteLink() }
    suspend fun uninvite(email: String) = call { api.uninvite(email) }

    suspend fun places() = call { api.places() }
    suspend fun place(id: Long) = call { api.place(id) }
    suspend fun createPlace(input: NetworkPlaceInput) = call { api.createPlace(input) }
    suspend fun updatePlace(id: Long, input: NetworkPlaceInput) = call { api.updatePlace(id, input) }
    suspend fun deletePlace(id: Long) = call { api.deletePlace(id).orThrow() }
    suspend fun setBeen(id: Long, visitedOn: String) = call { api.setBeen(id, NetworkBeen(visitedOn)) }
    suspend fun clearBeen(id: Long) = call { api.clearBeen(id) }
    suspend fun addVisit(id: Long, visitedOn: String, note: String) = call { api.addVisit(id, NetworkVisitInput(visitedOn, note)) }
    suspend fun updateVisit(id: Long, visit: Long, visitedOn: String, note: String) = call { api.updateVisit(id, visit, NetworkVisitInput(visitedOn, note)) }
    suspend fun deleteVisit(id: Long, visit: Long) = call { api.deleteVisit(id, visit) }
    suspend fun deletePhoto(id: Long, photo: Long) = call { api.deletePhoto(id, photo) }
    suspend fun setCover(id: Long, photo: Long) = call { api.setCover(id, NetworkCoverInput(photoId = photo)) }
    suspend fun setCoverPosition(id: Long, x: Int, y: Int) = call { api.setCover(id, NetworkCoverInput(x = x, y = y)) }

    /** Reads a photo's original at [url], as it was taken, handing [write] its kind and bytes as they come. */
    suspend fun downloadPhoto(url: String, write: (contentType: String?, InputStream) -> Unit) = call {
        api.photo(url).use { write(it.contentType()?.toString(), it.byteStream()) }
    }

    /**
     * Adds a photo to a visit: [original] exactly as it was taken (read as
     * it's sent, never whole in memory), after [thumb], a small JPEG made on
     * the phone. [onProgress] hears how much has gone, 0 to 1.
     */
    suspend fun addPhoto(id: Long, visit: Long, original: PhotoUpload, thumb: ByteArray, onProgress: (Float) -> Unit = {}) = call {
        api.addPhoto(
            id,
            visit,
            MultipartBody.Part.createFormData("width", original.width.toString()),
            MultipartBody.Part.createFormData("height", original.height.toString()),
            MultipartBody.Part.createFormData("thumb", "thumb.jpg", thumb.toRequestBody("image/jpeg".toMediaType())),
            MultipartBody.Part.createFormData("photo", original.name, StreamBody(original, onProgress)),
        )
    }
    suspend fun rate(id: Long, stars: Int) = call { api.rate(id, NetworkStars(stars)) }
    suspend fun addComment(id: Long, body: String) = call { api.addComment(id, NetworkCommentInput(body)) }
    suspend fun addVisitComment(id: Long, visit: Long, body: String) = call { api.addVisitComment(id, visit, NetworkCommentInput(body)) }
    suspend fun deleteComment(id: Long, comment: Long) = call { api.deleteComment(id, comment) }
    suspend fun lookup(url: String, position: Boolean, details: Boolean = false, name: String = "") =
        call { api.lookup(NetworkLookup(url, position, details, name)) }
    suspend fun searchPlaces(q: String, lat: Double?, lng: Double?) = call { api.searchPlaces(q, lat, lng) }
    suspend fun suggestPlaces(q: String, lat: Double?, lng: Double?, session: String) = call { api.suggestPlaces(q, lat, lng, session) }
    suspend fun placeDetails(id: String, session: String) = call { api.placeDetails(id, session) }

    suspend fun wrappedYears() = call { api.wrappedYears().years }
    suspend fun wrapped(year: Int) = call { api.wrapped(year) }

    /** Downloads [url] (a full address on the server, such as the year's song) into [to], whole or not at all. */
    suspend fun download(url: String, to: java.io.File) = call {
        val part = java.io.File(to.path + ".part")
        api.photo(url).use { body -> part.outputStream().use { body.byteStream().copyTo(it) } }
        if (!part.renameTo(to)) throw IOException("couldn't keep the download")
    }

    suspend fun shifts(month: String?) = call { api.shifts(month) }
    suspend fun saveShifts(body: NetworkSaveShifts) = call { api.saveShifts(body) }
    suspend fun shiftSettings() = call { api.shiftSettings() }
    suspend fun saveShiftSettings(body: NetworkShiftSettingsInput) = call { api.saveShiftSettings(body) }
    suspend fun feed(on: Boolean) = call { if (on) api.feedOn() else api.feedOff() }

    /** How often a photo being read is asked after (tests make it short). */
    internal var readPollMs = 2_000L

    /**
     * Reads a photo of the sheet (a JPEG); nothing is saved until [saveShifts].
     * Reading takes a few minutes, longer than one request may last behind
     * the CDN, so this starts the read and asks after it until it's done,
     * telling [onProgress] how far it's got.
     */
    suspend fun readPhoto(jpeg: ByteArray, onProgress: (NetworkReadProgress) -> Unit = {}): NetworkShiftMonth = call {
        val id = api.startRead(MultipartBody.Part.createFormData("photo", "sheet.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))).id
        // The server gives up after 10 minutes (internal/shift readTimeout); this waits a little longer.
        val until = System.currentTimeMillis() + 11 * 60_000
        var failures = 0
        while (System.currentTimeMillis() < until) {
            delay(readPollMs)
            val res = try {
                api.readStatus(id)
            } catch (e: IOException) {
                // A phone moving between networks: try again a few times.
                if (++failures > 3) throw e
                continue
            }
            if (res.code() == 202) {
                val body = res.body()?.use { it.string() }
                body?.let { runCatching { json.decodeFromString<NetworkReadProgress>(it) }.getOrNull() }?.let(onProgress)
                continue
            }
            if (!res.isSuccessful) throw HttpException(res)
            return@call json.decodeFromString<NetworkShiftMonth>(res.body()!!.string())
        }
        throw ApiException(504, "the photo couldn't be read just now; try again, or enter the shifts by hand")
    }

    suspend fun busStops() = call { api.busStops() }
    suspend fun addBusStop(body: NetworkBusStopInput) = call { api.addBusStop(body) }
    suspend fun changeBusStop(id: Long, body: NetworkBusStopInput) = call { api.changeBusStop(id, body) }
    suspend fun deleteBusStop(id: Long) = call { api.deleteBusStop(id) }
    suspend fun useBusStop(id: Long) = call { api.useBusStop(id) }
    suspend fun busRideDone(id: Long, arrived: Boolean) = call { api.busRideDone(id, NetworkRideDone(arrived)) }
    suspend fun onceStarted(name: String) = call { api.onceStarted(NetworkOnceStarted(name)).orThrow() }
    suspend fun onceDone(name: String, arrived: Boolean) = call { api.onceDone(NetworkOnceDone(name, arrived)).orThrow() }
    suspend fun searchStops(q: String, lat: Double?, lng: Double?) = call { api.searchStops(q, lat, lng) }

    suspend fun activity() = call { api.activity() }

    /** The latest changes and bus alarms started, for the notification check. */
    suspend fun activityWithBus() = call { api.activity(bus = 1) }

    suspend fun locks() = call { api.locks() }
    suspend fun addLock(packageName: String, label: String) = call { api.addLock(NetworkLockInput(packageName, label)) }
    suspend fun askLock(lockId: Long, kind: String, minutes: Int, message: String) = call { api.askLock(NetworkLockAsk(lockId, kind, minutes, message)) }
    suspend fun lockRequest(id: Long) = call { api.lockRequest(id) }
    /** [minutes] 0: as long as was asked. */
    suspend fun answerLock(id: Long, allow: Boolean, minutes: Int, reply: String) = call { api.answerLock(id, NetworkLockAnswer(allow, minutes, reply)) }
    suspend fun cancelLockRequest(id: Long) = call { api.cancelLockRequest(id) }
    suspend fun overrideLock(id: Long, minutes: Int, message: String) = call { api.overrideLock(id, NetworkLockOverride(minutes, message)) }
    suspend fun checkIn(body: NetworkCheckIn) = call { api.checkIn(body).orThrow() }
    suspend fun savePushToken(token: String) = call { api.savePushToken(NetworkPushToken(token)).orThrow() }
    suspend fun forgetPushToken(token: String) = call { api.forgetPushToken(NetworkPushToken(token)).orThrow() }

    suspend fun watch() = call { api.watch() }
    suspend fun watchVideo(id: String) = call { api.watchVideo(id) }
    suspend fun watchFind(title: String, channel: String, durationMs: Long) = call { api.watchFind(NetworkWatchFind(title, channel, durationMs)) }
    suspend fun watchStart(videoId: String, positionMs: Long) = call { api.watchStart(NetworkWatchStart(videoId = videoId, positionMs = positionMs)) }
    suspend fun watchStartQueued(queueId: Long) = call { api.watchStart(NetworkWatchStart(queueId = queueId)) }
    suspend fun watchJoin() = call { api.watchJoin() }
    suspend fun watchDecline() = call { api.watchDecline() }
    suspend fun watchLeave() = call { api.watchLeave() }
    suspend fun watchControl(seq: Long, playing: Boolean, positionMs: Long) = call { api.watchControl(NetworkWatchControl(seq, playing, positionMs)) }
    suspend fun watchReady(seq: Long, ready: Boolean, why: String?) = call { api.watchReady(NetworkWatchReady(seq, ready, why)) }
    suspend fun watchNext(seq: Long, skipped: Boolean) = call { api.watchNext(NetworkWatchNext(seq, skipped)) }
    suspend fun queueAdd(videoId: String) = call { api.queueAdd(NetworkVideo(videoId)) }
    suspend fun queueRemove(id: Long) = call { api.queueRemove(id) }
    suspend fun queueUp(id: Long) = call { api.queueUp(id) }

    suspend fun mcpTokens() = call { api.mcpTokens() }
    suspend fun deleteMcpToken(id: Long) = call { api.deleteMcpToken(id).orThrow() }

    private fun Response<Unit>.orThrow() {
        if (!isSuccessful) throw HttpException(this)
    }

    /** A refusal becomes an [ApiException] with the server's message for the user. */
    private suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (e: HttpException) {
        val body = e.response()?.errorBody()?.string().orEmpty()
        val message = runCatching { json.decodeFromString<NetworkError>(body).error }.getOrNull().orEmpty()
        throw ApiException(e.code(), message.ifEmpty { e.message() }, fromProxy = message.isEmpty())
    }
}

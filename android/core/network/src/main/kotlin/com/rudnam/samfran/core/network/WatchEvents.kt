package com.rudnam.samfran.core.network

import com.rudnam.samfran.core.network.model.NetworkWatchState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Watch together's live stream (GET /api/watch/events): the session and the
 * queue, each time they change. It opens the stream again whenever it ends
 * (the server closes it every few minutes) or fails, until collecting stops,
 * and fails only with [SignedOutException].
 */
@Singleton
class WatchEvents @Inject constructor(client: OkHttpClient, private val server: Server, private val json: Json) {
    // The server writes at least every 15 s.
    private val client = client.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()

    fun stream(): Flow<NetworkWatchState> = flow {
        var wait = 1_000L
        while (coroutineContext.isActive) {
            val call = client.newCall(Request.Builder().url(server.base + "/api/watch/events").header("Accept", "text/event-stream").build())
            // Reading blocks: stopping collecting cuts the connection.
            val cancel = coroutineContext.job.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { response ->
                    if (response.isSuccessful) {
                        wait = 1_000L
                        val source = response.body.source()
                        val data = StringBuilder()
                        while (true) {
                            val line = source.readUtf8Line() ?: break
                            when {
                                line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
                                line.isEmpty() && data.isNotEmpty() -> {
                                    emit(json.decodeFromString<NetworkWatchState>(data.toString()))
                                    data.clear()
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            } catch (e: SignedOutException) {
                throw e
            } catch (e: IOException) {
                // Offline or cut off: again in a moment.
            } catch (e: kotlinx.serialization.SerializationException) {
                // An answer this build can't read: again in a moment.
            } finally {
                cancel.dispose()
            }
            delay(wait)
            wait = (wait * 2).coerceAtMost(30_000L)
        }
    }.flowOn(Dispatchers.IO)
}

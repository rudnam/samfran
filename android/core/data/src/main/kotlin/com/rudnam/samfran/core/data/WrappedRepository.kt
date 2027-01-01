package com.rudnam.samfran.core.data

import android.content.Context
import com.rudnam.samfran.core.common.Dispatcher
import com.rudnam.samfran.core.common.SamFranDispatchers
import com.rudnam.samfran.core.datastore.UserPreferencesRepository
import com.rudnam.samfran.core.model.Wrapped
import com.rudnam.samfran.core.model.WrappedMusic
import com.rudnam.samfran.core.network.SamFranNetwork
import com.rudnam.samfran.core.network.model.asModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** A year of places, told on New Year's Day (the Places tab's recap). */
interface WrappedRepository {
    /** Calendar years with at least one visit in the space, newest first. */
    suspend fun years(): Outcome<List<Int>>

    suspend fun year(year: Int): Outcome<Wrapped>

    /** The year's song on the phone, downloaded once; null when it can't be had (offline). */
    suspend fun song(music: WrappedMusic): File?

    /** The newest year whose recap opened by itself on this phone; 0 for none. */
    val opened: Flow<Int>

    suspend fun setOpened(year: Int)
}

@Singleton
internal class ServerWrappedRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val network: SamFranNetwork,
    private val preferences: UserPreferencesRepository,
    @Dispatcher(SamFranDispatchers.IO) private val io: CoroutineDispatcher,
) : WrappedRepository {
    override suspend fun years(): Outcome<List<Int>> = outcome(io) { network.wrappedYears() }

    override suspend fun year(year: Int): Outcome<Wrapped> = outcome(io) { network.wrapped(year).asModel() }

    override suspend fun song(music: WrappedMusic): File? {
        val dir = File(context.cacheDir, "wrapped")
        val file = File(dir, "song-${music.version}")
        if (file.exists()) return file
        return outcome(io) {
            dir.mkdirs()
            // An older song (replaced on the server) goes.
            dir.listFiles()?.forEach { it.delete() }
            network.download(music.url, file)
            file
        }.valueOrNull
    }

    override val opened: Flow<Int> = preferences.preferences.map { it.wrappedOpened }

    override suspend fun setOpened(year: Int) = preferences.setWrappedOpened(year)
}

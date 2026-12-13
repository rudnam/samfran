package com.rudnam.samfran.core.data

import com.rudnam.samfran.core.common.ApplicationScope
import com.rudnam.samfran.core.common.Dispatcher
import com.rudnam.samfran.core.common.SamFranDispatchers
import com.rudnam.samfran.core.model.Place
import com.rudnam.samfran.core.model.PlaceFields
import com.rudnam.samfran.core.network.PhotoUpload
import com.rudnam.samfran.core.network.SamFranNetwork
import com.rudnam.samfran.core.network.model.NetworkNewVisit
import com.rudnam.samfran.core.network.model.NetworkPlace
import com.rudnam.samfran.core.network.model.NetworkPlaceInput
import com.rudnam.samfran.core.network.model.asModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** What a Google Maps link leads to (POST /api/places/lookup). */
data class MapLookup(
    val name: String,
    val lat: Double?,
    val lng: Double?,
    val foundByName: Boolean,
    val area: String = "",
    val category: com.rudnam.samfran.core.model.PlaceCategory? = null,
    val food: String = "",
)

/** The Places tab: places you've been (and when) and want to go, and their ratings. */
interface PlacesRepository {
    /** Every place, as last fetched; null before the first answer. */
    val all: Flow<List<Place>?>

    suspend fun refresh(): Outcome<Unit>

    /** One place with its visits; until those come, as the list knows it. */
    fun place(id: Long): Flow<Place?>

    suspend fun refresh(id: Long): Outcome<Place>

    /** A new place; [visitedOn] logs a first visit (been there), with the creator's rating if [stars] > 0. */
    suspend fun create(fields: PlaceFields, visitedOn: LocalDate?, stars: Int): Outcome<Place>

    suspend fun update(id: Long, fields: PlaceFields): Outcome<Place>

    suspend fun delete(id: Long): Outcome<Unit>

    /** Been there on [on]: the one date a place shows (a first visit, or the newest one moved). */
    suspend fun setBeen(id: Long, on: LocalDate): Outcome<Place>

    /** Not been yet: back on the want-to-go list. */
    suspend fun clearBeen(id: Long): Outcome<Place>

    /** Another time you went. */
    suspend fun addVisit(id: Long, on: LocalDate, note: String): Outcome<Place>

    /** A visit's date and note. */
    suspend fun updateVisit(id: Long, visit: Long, on: LocalDate, note: String): Outcome<Place>

    /** A visit goes, and its photos; the last one puts the place back on want to go. */
    suspend fun deleteVisit(id: Long, visit: Long): Outcome<Place>

    /** Sends a photo picked on the phone ([PickedPhoto]) to a visit, as it was taken. */
    suspend fun addPhoto(id: Long, visit: Long, photo: PickedPhoto, onProgress: (Float) -> Unit = {}): Outcome<Place>

    suspend fun deletePhoto(id: Long, photo: Long): Outcome<Place>

    /** One of the place's photos becomes the picture the list shows for it. */
    suspend fun setCover(id: Long, photo: Long): Outcome<Place>

    /** Adjusts the cover photo's focal point (0–100%). */
    suspend fun setCoverPosition(id: Long, x: Int, y: Int): Outcome<Place>

    /** The signed-in person's rating; 0 clears it. */
    suspend fun rate(id: Long, stars: Int): Outcome<Place>

    /** Says something about a place (visited or want to go). */
    suspend fun addComment(id: Long, body: String): Outcome<Place>

    /** Says something about a visit. */
    suspend fun addVisitComment(id: Long, visit: Long, body: String): Outcome<Place>

    /** Takes back one of your own comments. */
    suspend fun deleteComment(id: Long, comment: Long): Outcome<Place>

    /** The place's name (and, with [position]/[details], where it is and its details) from a Google Maps link. */
    suspend fun lookup(url: String, position: Boolean = false, details: Boolean = false, name: String = ""): Outcome<MapLookup>

    /**
     * Places to eat whose names match [query] (2+ characters), near ones first when [near] is given: from Google
     * Places when the server has a key (each has a placeId; ask [googlePlace] for the rest), else from OpenStreetMap.
     * [session] is the form's, shared with [place], so Google counts typing and picking as one.
     */
    suspend fun search(query: String, near: Pair<Double, Double>?, session: String): Outcome<List<com.rudnam.samfran.core.model.FoundPlace>>

    /** A place Google suggested, with where it is, its Maps link and its food. */
    suspend fun googlePlace(placeId: String, session: String): Outcome<com.rudnam.samfran.core.model.FoundPlace>
}

@Singleton
internal class OfflineFirstPlacesRepository @Inject constructor(
    private val network: SamFranNetwork,
    private val documents: Documents,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(SamFranDispatchers.IO) private val io: CoroutineDispatcher,
) : PlacesRepository {
    private val listSerializer = ListSerializer(NetworkPlace.serializer())

    override val all: Flow<List<Place>?> =
        documents.observe(Keys.PLACES, listSerializer) { list -> list.map { it.asModel() } }

    override suspend fun refresh(): Outcome<Unit> = outcome(io) {
        documents.put(Keys.PLACES, listSerializer, network.places())
    }

    override fun place(id: Long): Flow<Place?> = combine(
        documents.observe(Keys.place(id), NetworkPlace.serializer()) { it.asModel() },
        all,
    ) { detail, list -> detail ?: list?.firstOrNull { it.id == id } }

    override suspend fun refresh(id: Long) = changed { network.place(id) }

    override suspend fun create(fields: PlaceFields, visitedOn: LocalDate?, stars: Int) = changed {
        network.createPlace(
            fields.input().copy(
                visit = visitedOn?.let { NetworkNewVisit(it.toString()) },
                stars = stars.takeIf { visitedOn != null && it > 0 },
            ),
        )
    }

    override suspend fun update(id: Long, fields: PlaceFields) = changed { network.updatePlace(id, fields.input()) }

    override suspend fun delete(id: Long): Outcome<Unit> = outcome(io) {
        network.deletePlace(id)
        documents.delete(Keys.place(id))
        documents.get(Keys.PLACES, listSerializer)?.let { list ->
            documents.put(Keys.PLACES, listSerializer, list.filter { it.id != id })
        }
    }

    override suspend fun setBeen(id: Long, on: LocalDate) = changed { network.setBeen(id, on.toString()) }

    override suspend fun clearBeen(id: Long) = changed { network.clearBeen(id) }

    override suspend fun addVisit(id: Long, on: LocalDate, note: String) = changed { network.addVisit(id, on.toString(), note.trim()) }

    override suspend fun updateVisit(id: Long, visit: Long, on: LocalDate, note: String) = changed { network.updateVisit(id, visit, on.toString(), note.trim()) }

    override suspend fun deleteVisit(id: Long, visit: Long) = changed { network.deleteVisit(id, visit) }

    override suspend fun addPhoto(id: Long, visit: Long, photo: PickedPhoto, onProgress: (Float) -> Unit) = changed {
        network.addPhoto(id, visit, PhotoUpload(photo.name, photo.contentType, photo.size, photo.width, photo.height, photo.open), photo.thumb, onProgress)
    }

    override suspend fun deletePhoto(id: Long, photo: Long) = changed { network.deletePhoto(id, photo) }
    override suspend fun setCover(id: Long, photo: Long) = changed { network.setCover(id, photo) }
    override suspend fun setCoverPosition(id: Long, x: Int, y: Int) = changed { network.setCoverPosition(id, x, y) }

    override suspend fun rate(id: Long, stars: Int) = changed { network.rate(id, stars) }

    override suspend fun addComment(id: Long, body: String) = changed { network.addComment(id, body.trim()) }

    override suspend fun addVisitComment(id: Long, visit: Long, body: String) = changed { network.addVisitComment(id, visit, body.trim()) }

    override suspend fun deleteComment(id: Long, comment: Long) = changed { network.deleteComment(id, comment) }

    override suspend fun lookup(url: String, position: Boolean, details: Boolean, name: String) = outcome(io) {
        network.lookup(url.trim(), position, details, name.trim()).let {
            MapLookup(
                name = it.name,
                lat = it.lat,
                lng = it.lng,
                foundByName = it.foundByName,
                area = it.area,
                category = it.category.takeIf(String::isNotBlank)?.let(com.rudnam.samfran.core.model.PlaceCategory::of),
                food = it.food,
            )
        }
    }

    override suspend fun search(query: String, near: Pair<Double, Double>?, session: String) = outcome(io) {
        network.suggestPlaces(query.trim(), near?.first, near?.second, session).map { it.asModel() }
    }

    override suspend fun googlePlace(placeId: String, session: String) = outcome(io) { network.placeDetails(placeId, session).asModel() }

    /**
     * Runs a change the server answers with the place as it now is: that's
     * kept, the list shows it at once, and the list is fetched again
     * meanwhile (a visit's notes, counts).
     */
    private suspend fun changed(block: suspend () -> NetworkPlace): Outcome<Place> {
        val result = outcome(io) {
            val fresh = block()
            documents.put(Keys.place(fresh.id), NetworkPlace.serializer(), fresh)
            val list = documents.get(Keys.PLACES, listSerializer).orEmpty()
            val summary = fresh.copy(visits = null, comments = null, visitNotes = list.firstOrNull { it.id == fresh.id }?.visitNotes)
            val updated = if (list.any { it.id == fresh.id }) list.map { if (it.id == fresh.id) summary else it } else list + summary
            documents.put(Keys.PLACES, listSerializer, updated)
            fresh.asModel()
        }
        if (result is Outcome.Done) scope.launch { refresh() }
        return result
    }

    private fun PlaceFields.input() =
        NetworkPlaceInput(name.trim(), area.trim(), cuisine.trim(), category.key, mapUrl.trim(), notes.trim(), lat = lat, lng = lng)
}

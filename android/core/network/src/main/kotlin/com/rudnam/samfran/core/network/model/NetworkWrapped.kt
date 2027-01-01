package com.rudnam.samfran.core.network.model

import com.rudnam.samfran.core.model.PlaceCategory
import com.rudnam.samfran.core.model.Wrapped
import com.rudnam.samfran.core.model.WrappedDay
import com.rudnam.samfran.core.model.WrappedMusic
import com.rudnam.samfran.core.model.WrappedShot
import com.rudnam.samfran.core.model.WrappedStop
import com.rudnam.samfran.core.model.WrappedWords
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** GET /api/wrapped (internal/place/wrapped.go). */
@Serializable
data class NetworkWrappedYears(val years: List<Int> = emptyList())

/** GET /api/wrapped/{year} (internal/place/wrapped.go). */
@Serializable
data class NetworkWrapped(
    val year: Int,
    val places: Int = 0,
    val visits: Int = 0,
    val days: Int = 0,
    val cities: Int = 0,
    val categories: List<NetworkCategoryCount> = emptyList(),
    val months: List<Int> = List(12) { 0 },
    val stops: List<NetworkWrappedStop> = emptyList(),
    @SerialName("farthest_km") val farthestKm: Int = 0,
    val farthest: List<String> = emptyList(),
    @SerialName("biggest_day") val biggestDay: NetworkWrappedDay? = null,
    val photos: Int = 0,
    @SerialName("most_photos") val mostPhotos: NetworkCounted? = null,
    val collage: List<NetworkShot> = emptyList(),
    val loved: List<NetworkWrappedStop> = emptyList(),
    val words: List<NetworkWords> = emptyList(),
    val first: NetworkWrappedStop? = null,
    val last: NetworkWrappedStop? = null,
    val want: Int = 0,
    val next: List<String> = emptyList(),
    val music: NetworkMusic? = null,
)

@Serializable
data class NetworkCategoryCount(val category: String, val count: Int)

@Serializable
data class NetworkWrappedStop(
    @SerialName("place_id") val placeId: Long,
    val name: String,
    val area: String = "",
    val category: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val on: String,
    val photo: NetworkShot? = null,
)

@Serializable
data class NetworkShot(val url: String, @SerialName("thumb_url") val thumbUrl: String, val place: String = "")

@Serializable
data class NetworkWrappedDay(val on: String, val stops: List<NetworkWrappedStop> = emptyList())

@Serializable
data class NetworkCounted(val name: String, val count: Int)

@Serializable
data class NetworkWords(val text: String, val by: String = "", val place: String = "", val on: String)

@Serializable
data class NetworkMusic(val url: String, @SerialName("start_ms") val startMs: Int = 0, val version: Long = 0, val mine: Boolean = false)

fun NetworkWrapped.asModel() = Wrapped(
    year = year,
    places = places,
    visits = visits,
    days = days,
    cities = cities,
    categories = categories.map { PlaceCategory.of(it.category) to it.count },
    months = months.take(12).let { it + List(12 - it.size) { 0 } },
    stops = stops.map { it.asModel() },
    farthestKm = farthestKm,
    farthest = farthest,
    biggestDay = biggestDay?.let { d -> WrappedDay(LocalDate.parse(d.on), d.stops.map { it.asModel() }) },
    photos = photos,
    mostPhotos = mostPhotos?.let { it.name to it.count },
    collage = collage.map { it.asModel() },
    loved = loved.map { it.asModel() },
    words = words.map { WrappedWords(it.text, it.by, it.place, LocalDate.parse(it.on)) },
    first = first?.asModel(),
    last = last?.asModel(),
    want = want,
    next = next,
    music = music?.let { WrappedMusic(onServer(it.url), it.startMs, it.version, it.mine) },
)

private fun NetworkWrappedStop.asModel() = WrappedStop(
    placeId = placeId,
    name = name,
    area = area,
    category = PlaceCategory.of(category),
    lat = lat,
    lng = lng,
    on = LocalDate.parse(on),
    photo = photo?.asModel(),
)

private fun NetworkShot.asModel() = WrappedShot(onServer(url), onServer(thumbUrl), place)

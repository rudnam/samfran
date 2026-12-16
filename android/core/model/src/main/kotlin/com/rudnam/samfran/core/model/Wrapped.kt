package com.rudnam.samfran.core.model

import java.time.LocalDate

/**
 * A year of places, told as a story on New Year's Day (GET /api/wrapped/{year},
 * internal/place/wrapped.go): where they went, on a map, with their photos and words.
 */
data class Wrapped(
    val year: Int,
    val places: Int,
    val visits: Int,
    val days: Int,
    val cities: Int,
    /** Most places first. */
    val categories: List<Pair<PlaceCategory, Int>>,
    /** Places visited in each month, January first. */
    val months: List<Int>,
    /** The visits with a position, in the order they went. */
    val stops: List<WrappedStop>,
    val farthestKm: Int,
    /** The two places farthest apart; empty with fewer than two. */
    val farthest: List<String>,
    val biggestDay: WrappedDay?,
    val photos: Int,
    val mostPhotos: Pair<String, Int>?,
    val collage: List<WrappedShot>,
    /** Places both of them gave five stars. */
    val loved: List<WrappedStop>,
    val words: List<WrappedWords>,
    val first: WrappedStop?,
    val last: WrappedStop?,
    /** Places on the want-to-go list, and the newest of them. */
    val want: Int,
    val next: List<String>,
    val music: WrappedMusic?,
)

data class WrappedStop(
    val placeId: Long,
    val name: String,
    val area: String,
    val category: PlaceCategory,
    val lat: Double?,
    val lng: Double?,
    val on: LocalDate,
    val photo: WrappedShot?,
)

/** A photo (full addresses). */
data class WrappedShot(val url: String, val thumbUrl: String, val place: String)

data class WrappedDay(val on: LocalDate, val stops: List<WrappedStop>)

/** Something one of them wrote: a visit's note, a place's notes or a comment. */
data class WrappedWords(val text: String, val by: String, val place: String, val on: LocalDate)

/**
 * The year's song (a full address), played from [startMs]; [version] changes
 * with a new one. [mine]: the signed-in person uploaded it, so they may look
 * at the recap before New Year's Day.
 */
data class WrappedMusic(val url: String, val startMs: Int, val version: Long, val mine: Boolean = false)

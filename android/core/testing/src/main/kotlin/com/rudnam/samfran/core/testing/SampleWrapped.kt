package com.rudnam.samfran.core.testing

import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.WrappedRepository
import com.rudnam.samfran.core.model.PlaceCategory
import com.rudnam.samfran.core.model.Wrapped
import com.rudnam.samfran.core.model.WrappedDay
import com.rudnam.samfran.core.model.WrappedMusic
import com.rudnam.samfran.core.model.WrappedShot
import com.rudnam.samfran.core.model.WrappedStop
import com.rudnam.samfran.core.model.WrappedWords
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.time.LocalDate

/** A made-up year of places for Fran and Sam (tests and screenshots only). */
object SampleWrapped {
    private fun d(s: String) = LocalDate.parse(s)
    private fun shot(n: Int, place: String) = WrappedShot("https://example.com/p/$n", "https://example.com/p/$n/thumb", place)

    private fun stop(id: Long, name: String, area: String, category: PlaceCategory, lat: Double, lng: Double, on: String, photo: Int? = null) =
        WrappedStop(id, name, area, category, lat, lng, d(on), photo?.let { shot(it, name) })

    val stops = listOf(
        stop(1, "Nonhoi Park", "Toyohashi", PlaceCategory.Nature, 34.7203, 137.4322, "2026-04-26", 1),
        stop(2, "Lake Sanaru", "Hamamatsu", PlaceCategory.Nature, 34.7169, 137.6896, "2026-05-10"),
        stop(3, "Okazaki Castle", "Okazaki", PlaceCategory.Culture, 34.9545, 137.1617, "2026-05-24", 2),
        stop(4, "Takeshima", "Gamagori", PlaceCategory.Nature, 34.8109, 137.2316, "2026-07-12", 3),
        stop(5, "Osteria", "Nagoya", PlaceCategory.Eat, 35.1734, 136.8925, "2026-07-26"),
        stop(6, "Red Brick Warehouse", "Yokohama", PlaceCategory.Culture, 35.4526, 139.6429, "2026-08-12", 4),
        stop(7, "Great Buddha", "Kamakura", PlaceCategory.Culture, 35.3168, 139.5357, "2026-08-13", 5),
        stop(8, "Ice rink", "Tokyo", PlaceCategory.Fun, 35.6743, 139.7686, "2026-08-14"),
        stop(9, "Mikawa Bay Resort", "Nishio", PlaceCategory.Relax, 34.7815, 137.0939, "2026-09-20"),
        stop(10, "Osaka Castle", "Osaka", PlaceCategory.Culture, 34.6873, 135.5259, "2026-11-21", 6),
        stop(11, "Dotonbori", "Osaka", PlaceCategory.Fun, 34.6687, 135.5013, "2026-11-21", 7),
        stop(12, "Nara Park", "Nara", PlaceCategory.Nature, 34.6850, 135.8430, "2026-11-22", 8),
        stop(13, "Cafe Hasuna", "Hamamatsu", PlaceCategory.Eat, 34.7070, 137.7070, "2026-11-29", 9),
        stop(14, "PICA Fujiyoshida", "Fujiyoshida", PlaceCategory.Nature, 35.4589, 138.7694, "2026-12-05", 10),
    )

    val year = Wrapped(
        year = 2026,
        places = 14,
        visits = 15,
        days = 12,
        cities = 11,
        categories = listOf(PlaceCategory.Nature to 5, PlaceCategory.Culture to 4, PlaceCategory.Eat to 2, PlaceCategory.Fun to 2, PlaceCategory.Relax to 1),
        months = listOf(0, 0, 0, 1, 2, 0, 2, 3, 1, 0, 4, 1),
        stops = stops,
        farthestKm = 401,
        farthest = listOf("Osaka Castle", "Ice rink"),
        biggestDay = WrappedDay(d("2026-11-21"), listOf(stops[9], stop(15, "Kuromon Market", "Osaka", PlaceCategory.Eat, 34.6654, 135.5065, "2026-11-21"), stop(16, "Tennoji Park", "Osaka", PlaceCategory.Nature, 34.6505, 135.5114, "2026-11-21"), stops[10])),
        photos = 86,
        mostPhotos = "Nara Park" to 14,
        collage = (1..10).map { shot(it, stops[it % stops.size].name) },
        loved = listOf(stops[0], stops[3], stops[6], stops[11], stops[13]),
        words = listOf(
            WrappedWords("the deer bowed back!!", "Sam", "Nara Park", d("2026-11-22")),
            WrappedWords("best pasta we’ve had here", "Fran", "Osteria", d("2026-07-26")),
            WrappedWords("so cold but so worth it", "Sam", "Ice rink", d("2026-08-14")),
        ),
        first = stops.first(),
        last = stops.last(),
        want = 8,
        next = listOf("Nabana no Sato", "Hamamatsu Flower Park", "Lake Hamana", "Kiyomizu-dera", "Shirakawa-go"),
        music = null,
    )
}

class FakeWrappedRepository(
    var recap: Outcome<Wrapped> = Outcome.Done(SampleWrapped.year),
    opened: Int = 0,
    var availableYears: Outcome<List<Int>> = Outcome.Done(emptyList()),
) : WrappedRepository {
    val openedYear = MutableStateFlow(opened)
    val asked = mutableListOf<Int>()

    override suspend fun years(): Outcome<List<Int>> = availableYears

    override suspend fun year(year: Int): Outcome<Wrapped> {
        asked += year
        return recap
    }

    override suspend fun song(music: WrappedMusic): File? = null
    override val opened: Flow<Int> = openedYear
    override suspend fun setOpened(year: Int) {
        openedYear.value = year
    }
}

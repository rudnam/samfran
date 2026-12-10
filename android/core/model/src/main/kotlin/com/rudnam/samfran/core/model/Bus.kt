package com.rudnam.samfran.core.model

import java.util.Locale
import kotlin.math.roundToInt

/** One of the places the signed-in person gets off the bus or the train (GET /api/bus/stops), and how the phone buzzes there. */
data class BusStop(
    /** False until a stop is chosen. */
    val set: Boolean,
    val name: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    /** Buzz this many metres before the stop. */
    val alertMeters: Int = 800,
    /** How the phone buzzes there. */
    val buzz: Buzz = Buzz.Strong,
    /** The server's id for it; 0 for none. */
    val id: Long = 0,
    /** The kinds of shift it's the stop for ([ShiftKinds]); each is on one stop at most. */
    val shifts: List<String> = emptyList(),
    /** Ask "Start the ride alarm?" when a shift whose stop this is ends. Off until switched on. */
    val ask: Boolean = false,
    /** A bus stop or a train station. */
    val kind: StopKind = StopKind.Bus,
    /** If the buzz isn't stopped, the alarm sound joins in after this many seconds (0: never). */
    val soundAfter: Int = SoundAfter.DEFAULT,
    /** Whether that sound also plays out loud (through the speaker, even on silent); false, only in earphones or headphones. */
    val soundAloud: Boolean = false,
) {
    /** The stop on Google Maps. */
    val mapLink: String get() = mapLink(lat, lng)
}

/** The kinds of working shift a stop can be for, as the server labels shifts by when they start. */
val ShiftKinds = listOf("Early", "Middle", "Late", "Night")

/** The signed-in person's stops, oldest first. */
data class BusStops(
    val stops: List<BusStop> = emptyList(),
    /** The stop used last: the one to go to when no shift says which. 0 when there are none. */
    val lastId: Long = 0,
    /** How older apps buzz, at every stop; each stop has its own ([BusStop.buzz]). */
    val buzz: Buzz = Buzz.Strong,
) {
    /** The stop used last (or the first). */
    val last: BusStop? get() = stops.firstOrNull { it.id == lastId } ?: stops.firstOrNull()

    fun byId(id: Long): BusStop? = stops.firstOrNull { it.id == id }

    /** The stop for a shift, if one is for its kind. */
    fun forShift(shift: ShiftDay?): BusStop? = shift?.let { s -> stops.firstOrNull { s.label in it.shifts } }

    /** Where to get off after [shift]: its stop, or else the one used last. */
    fun pick(shift: ShiftDay?): BusStop? = forShift(shift) ?: last

    companion object {
        /** How many stops a person can keep (MaxStops, internal/bus). */
        const val MAX = 10
    }
}

/**
 * The shift you'd be going home from: one that ended in the last six hours,
 * or else the next to end within a day. The website works it out the same
 * way (homeShift, web/src/features/bus/BusPage.tsx).
 */
fun homeShift(days: List<ShiftDay>, now: java.time.Instant): ShiftDay? = days
    .filter { it.kind == ShiftKind.Work && it.end != null }
    .filter { val end = it.end!!.toInstant(); end.isAfter(now.minusSeconds(6 * 3600)) && end.isBefore(now.plusSeconds(24 * 3600)) }
    .minByOrNull { it.end!!.toInstant() }

/**
 * How the phone buzzes at the stop ("buzz" in /api/bus/stops): [onMs] on,
 * then [offMs] off, on repeat; at the phone's full strength when [full],
 * where the phone can set it, or else at its usual strength. The website's
 * practice run vibrates the same lengths (web/src/features/bus/BusPage.tsx).
 */
enum class Buzz(val api: String, val onMs: Long, val offMs: Long, val full: Boolean) {
    /** How it always buzzed. */
    Gentle("gentle", 800, 600, full = false),
    Strong("strong", 1000, 300, full = true),
    Strongest("strongest", 2000, 100, full = true),
    ;

    companion object {
        /** An unknown one (from a newer server) is the default. */
        fun from(api: String?): Buzz = entries.firstOrNull { it.api == api } ?: Strong
    }
}

/** A bus stop or a train station ("kind" in /api/bus/stops). */
enum class StopKind(val api: String) {
    Bus("bus"),
    Train("train"),
    ;

    companion object {
        /** An unknown one (from a newer server) is a bus stop. */
        fun from(api: String?): StopKind = entries.firstOrNull { it.api == api } ?: Bus
    }
}

/** How long it buzzes before the alarm sound joins in, if it isn't stopped ("sound_after" in /api/bus/stops). */
object SoundAfter {
    /** The choices, in seconds; 0 is never. */
    val choices = listOf(0, 30, 60, 120)
    const val DEFAULT = 60
    /** In a practice run ("Try it now"): soon, so it's heard without a minute's wait. */
    const val PRACTICE = 5
}

/**
 * Whether a stop adds the alarm sound when the buzz isn't stopped, and where
 * it plays: one setting on the stop's page, kept as "sound_after" and
 * "sound_aloud" in /api/bus/stops.
 */
enum class Sound {
    Off,
    /** Only in earphones or headphones; without them, it only buzzes. */
    Earphones,
    /** Through the speaker too, even on silent. */
    Aloud;

    /** The fields this sets: on again, the sound comes after [soundAfter], or a minute when that was off. */
    fun fields(soundAfter: Int): Pair<Int, Boolean> = when (this) {
        Off -> 0 to false
        Earphones -> soundAfter.takeIf { it > 0 }.orDefault() to false
        Aloud -> soundAfter.takeIf { it > 0 }.orDefault() to true
    }

    companion object {
        fun of(soundAfter: Int, soundAloud: Boolean): Sound = when {
            soundAfter == 0 -> Off
            soundAloud -> Aloud
            else -> Earphones
        }

        private fun Int?.orDefault() = this ?: SoundAfter.DEFAULT
    }
}

/** A stop or station whose name matches what's typed (GET /api/bus/search). */
data class FoundStop(
    val name: String,
    /** City, district, street. */
    val area: String,
    val train: Boolean,
    val lat: Double,
    val lng: Double,
) {
    val kind: StopKind get() = if (train) StopKind.Train else StopKind.Bus
}

/** A trip on the phone (the app's BusTripService). */
data class TripStatus(
    val running: Boolean = false,
    /** Metres to the stop, -1 until the phone knows. */
    val distance: Float = -1f,
    /** Buzzing now, until stopped. */
    val buzzing: Boolean = false,
)

/**
 * What a buzz distance means on a ride, roughly: on a bus, in stops (city
 * bus stops are 300–500 m apart); on a train, in minutes.
 */
enum class Early { RightBefore, OneStop, TwoStops, OneMinute, OneToTwoMinutes, TwoToThreeMinutes, Plenty }

/** The website words them the same way (early, in web/src/features/bus/BusPage.tsx). */
object Distances {
    /** The choices for how far before the stop to buzz: stations are further apart, and trains faster. */
    fun choices(kind: StopKind): List<Int> = when (kind) {
        StopKind.Bus -> listOf(400, 600, 800, 1000, 1500, 2000)
        StopKind.Train -> listOf(1000, 1500, 2000, 3000, 4000, 5000)
    }

    /** The distance a new stop of the kind starts with. */
    fun default(kind: StopKind): Int = if (kind == StopKind.Train) 2000 else 800

    fun early(meters: Int, kind: StopKind = StopKind.Bus): Early = when (kind) {
        StopKind.Bus -> when {
            meters <= 400 -> Early.RightBefore
            meters <= 800 -> Early.OneStop
            meters <= 1500 -> Early.TwoStops
            else -> Early.Plenty
        }
        StopKind.Train -> when {
            meters <= 1000 -> Early.OneMinute
            meters <= 2000 -> Early.OneToTwoMinutes
            meters <= 3000 -> Early.TwoToThreeMinutes
            else -> Early.Plenty
        }
    }

    /**
     * How far along the ride the bus is, 0 to 1, for the progress line: from
     * the first distance the phone knew ([from]) to where it starts buzzing.
     */
    fun progress(from: Float, now: Float, alert: Int): Float =
        if (now < 0 || from <= alert) 0f else ((from - now) / (from - alert)).coerceIn(0f, 1f)

    /** "600 m", "1.5 km". */
    fun format(meters: Float): String =
        if (meters < 1000) "${(meters / 10).roundToInt() * 10} m" else String.format(Locale.ROOT, "%.1f km", meters / 1000)
}

/** Google Maps at a point. */
fun mapLink(lat: Double, lng: Double): String = "https://www.google.com/maps/search/?api=1&query=$lat,$lng"

/** Google Maps calls a stop "Name（バス）": the name alone. */
fun stopNameFromMaps(name: String): String = name.replace(Regex("\\s*[（(](バス|Bus)[）)]$"), "")

/** Phone settings that could stop the ride alarm from coming, worst first (the Ride alarm tab shows the first). */
enum class RideIssue {
    /** Location is off for the whole phone. */
    LocationOff,
    /** Only approximate location: off by up to ~2 km, too rough to wake you a stop early. */
    Approximate,
    /** Notifications are off: the alarm can't show, nor be stopped from the lock screen. */
    NoNotifications,
    /** Battery set to Restricted: Android may stop the ride with the screen off. */
    Restricted,
}

/**
 * A Bluetooth audio device the phone has paired, and whether the alarm sound
 * may play on it ("Earphones" only). Android routes a car stereo or speaker
 * like earbuds, so it goes by what the device announces itself as
 * ([announced]: true headphones, false car audio or a speaker, null didn't
 * say), unless [earphones] says otherwise (your choice in the Sound sheet).
 */
data class AudioDevice(
    val address: String,
    val name: String,
    val announced: Boolean?,
    val earphones: Boolean? = null,
) {
    /** Whether the sound may play on it; a device that didn't say counts as a speaker until you choose. */
    val playsSound: Boolean get() = earphones ?: announced ?: false

    /** Nobody knows yet whether it's earphones. */
    val unsure: Boolean get() = earphones == null && announced == null
}

/** GPS pace for a ride: how often to ask for a fix at [distance] metres from a stop that buzzes at [alert]. */
enum class Pace(val gpsMs: Long) {
    Far(30_000),
    Near(10_000),
    Close(3_000),
    ;

    companion object {
        fun of(distance: Float, alert: Float): Pace = when {
            distance < 0 -> Close // not known yet: look quickly
            distance > alert + 10_000 -> Far
            distance > alert + 3_000 -> Near
            else -> Close
        }

        /** A fix rougher than this can't set off the alarm (a cell-tower guess can be kilometres out). */
        fun usable(accuracy: Float?, alert: Float): Boolean = accuracy == null || accuracy <= maxOf(alert, 1_500f)
    }
}

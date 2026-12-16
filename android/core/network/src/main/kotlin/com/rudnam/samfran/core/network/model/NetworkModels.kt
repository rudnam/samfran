package com.rudnam.samfran.core.network.model

import com.rudnam.samfran.core.model.ActivityDetails
import com.rudnam.samfran.core.model.PlaceCategory
import com.rudnam.samfran.core.model.ActivityEntry
import com.rudnam.samfran.core.model.BusStop
import com.rudnam.samfran.core.model.BusStops
import com.rudnam.samfran.core.model.Buzz
import com.rudnam.samfran.core.model.ChangelogEntry
import com.rudnam.samfran.core.model.SoundAfter
import com.rudnam.samfran.core.model.StopKind
import com.rudnam.samfran.core.model.FoundStop
import com.rudnam.samfran.core.model.Features
import com.rudnam.samfran.core.model.Invite
import com.rudnam.samfran.core.model.McpToken
import com.rudnam.samfran.core.model.Me
import com.rudnam.samfran.core.model.Member
import com.rudnam.samfran.core.model.Comment
import com.rudnam.samfran.core.model.DayMeals
import com.rudnam.samfran.core.model.MEAL_DAY_KEYS
import com.rudnam.samfran.core.model.MealRule
import com.rudnam.samfran.core.model.MealRuleMode
import com.rudnam.samfran.core.model.Rating
import com.rudnam.samfran.core.model.Place
import com.rudnam.samfran.core.model.ShiftCoworker
import com.rudnam.samfran.core.model.ShiftDay
import com.rudnam.samfran.core.model.ShiftKind
import com.rudnam.samfran.core.model.ShiftMonth
import com.rudnam.samfran.core.model.ShiftSettings
import com.rudnam.samfran.core.model.ShiftThere
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.Visit
import com.rudnam.samfran.core.model.Photo
import com.rudnam.samfran.core.model.VisitNote
import com.rudnam.samfran.core.model.defaultMealReminders
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

// The server's JSON, as the Go handlers write it (web/src/api.ts has the same shapes).
// Unknown fields are ignored, so the server can add some without breaking this build.

@Serializable
data class NetworkError(val error: String = "")

/** A photo of the sheet being read: asked after by its id. */
@Serializable
data class NetworkReadStarted(val id: String)

@Serializable
data class NetworkMe(
    val email: String,
    @SerialName("has_password") val hasPassword: Boolean = true,
    @SerialName("confirm_email") val confirmEmail: Boolean = false,
    val demo: Boolean = false,
    /** A new session's token, given to the app only. */
    val token: String? = null,
)

fun NetworkMe.asModel() = Me(email, hasPassword, confirmEmail, demo)

@Serializable
data class NetworkAuthOptions(val google: Boolean = false, val demo: Boolean = false, val reset: Boolean = false)

@Serializable
data class NetworkCredentials(val email: String, val password: String)

@Serializable
data class NetworkEmail(val email: String)

@Serializable
data class NetworkDemo(val tz: String)

@Serializable
data class NetworkAppCode(val code: String, val verifier: String)

@Serializable
data class NetworkName(val name: String)

@Serializable
data class NetworkMember(val name: String, val email: String, val me: Boolean = false)

@Serializable
data class NetworkInvite(val email: String, @SerialName("created_at") val createdAt: String)

@Serializable
data class NetworkInviteLinkInfo(@SerialName("expires_at") val expiresAt: String)

/** A space's features; in a change, those left null stay as they are. */
@Serializable
data class NetworkFeatures(val shifts: Boolean? = null, val ride: Boolean? = null, val locks: Boolean? = null)

@Serializable
data class NetworkSpace(
    val members: List<NetworkMember> = emptyList(),
    val invites: List<NetworkInvite> = emptyList(),
    @SerialName("invite_link") val inviteLink: NetworkInviteLinkInfo? = null,
    // Missing from a server before features, and from the phone's older copy: everything on.
    val features: NetworkFeatures? = null,
    @SerialName("set_up") val setUp: Boolean = true,
)

fun NetworkSpace.asModel() = Space(
    members = members.map { Member(it.name, it.email, it.me) },
    invites = invites.map { Invite(it.email, Instant.parse(it.createdAt)) },
    inviteLinkExpires = inviteLink?.let { Instant.parse(it.expiresAt) },
    features = features?.let { Features(shifts = it.shifts ?: true, ride = it.ride ?: true, locks = it.locks ?: true) } ?: Features.All,
    setUp = setUp,
)

@Serializable
data class NetworkInviteLink(val path: String, @SerialName("expires_at") val expiresAt: String)

@Serializable
data class NetworkRating(val name: String, val me: Boolean = false, val stars: Int)

@Serializable
data class NetworkVisit(
    val id: Long,
    @SerialName("visited_on") val visitedOn: String,
    val note: String = "",
    @SerialName("added_by") val addedBy: String = "",
    val photos: List<NetworkPhoto> = emptyList(),
    val comments: List<NetworkComment> = emptyList(),
)

/** A visit's photo; the server gives its addresses as paths. */
@Serializable
data class NetworkPhoto(
    val id: Long,
    val url: String,
    @SerialName("thumb_url") val thumbUrl: String,
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("added_by") val addedBy: String = "",
)

/** A path the server gave (/api/photos/1) as a full address. */
internal fun onServer(path: String): String = if (path.startsWith("/")) com.rudnam.samfran.core.network.BuildConfig.SERVER + path else path

/** A visit's date and note (POST and PATCH /api/places/{id}/visits). */
@Serializable
data class NetworkVisitInput(@SerialName("visited_on") val visitedOn: String? = null, val note: String? = null)

@Serializable
data class NetworkVisitNote(@SerialName("visited_on") val visitedOn: String, val note: String)

@Serializable
data class NetworkPlace(
    val id: Long,
    val name: String,
    val area: String = "",
    val cuisine: String = "",
    val category: String = "",
    @SerialName("map_url") val mapUrl: String = "",
    val notes: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("added_by") val addedBy: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("visit_count") val visitCount: Int = 0,
    @SerialName("last_visit") val lastVisit: String? = null,
    val ratings: List<NetworkRating> = emptyList(),
    val cover: String? = null,
    @SerialName("cover_photo_id") val coverPhotoId: Long? = null,
    @SerialName("cover_x") val coverX: Int = 50,
    @SerialName("cover_y") val coverY: Int = 50,
    @SerialName("photo_count") val photoCount: Int = 0,
    @SerialName("name_en") val nameEn: String = "",
    @SerialName("area_en") val areaEn: String = "",
    val visits: List<NetworkVisit>? = null,
    @SerialName("visit_notes") val visitNotes: List<NetworkVisitNote>? = null,
    val comments: List<NetworkComment>? = null,
)

@Serializable
data class NetworkComment(
    val id: Long,
    val body: String,
    val by: String = "",
    val me: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
)

/** A place's cover photo (PUT /api/places/{id}/cover). */
@Serializable
data class NetworkCoverInput(
    @SerialName("photo_id") val photoId: Long? = null,
    val x: Int? = null,
    val y: Int? = null,
)

/** A new comment (POST /api/places/{id}/comments). */
@Serializable
data class NetworkCommentInput(val body: String)

fun NetworkPlace.asModel() = Place(
    id = id,
    name = name,
    area = area,
    cuisine = cuisine,
    category = PlaceCategory.of(category),
    mapUrl = mapUrl,
    notes = notes,
    lat = lat,
    lng = lng,
    addedBy = addedBy,
    createdAt = createdAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.EPOCH,
    visitCount = visitCount,
    lastVisit = lastVisit?.let(LocalDate::parse),
    ratings = ratings.map { Rating(it.name, it.me, it.stars) },
    cover = cover?.let(::onServer),
    coverPhotoId = coverPhotoId,
    coverX = coverX,
    coverY = coverY,
    photoCount = photoCount,
    nameEn = nameEn,
    areaEn = areaEn,
    visits = visits?.map { v ->
        Visit(
            v.id,
            LocalDate.parse(v.visitedOn),
            v.note,
            v.addedBy,
            v.photos.map { Photo(it.id, onServer(it.url), onServer(it.thumbUrl), it.width, it.height, it.addedBy) },
            v.comments.map { c ->
                Comment(c.id, c.body, c.by, c.me, c.createdAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.EPOCH)
            },
        )
    },
    visitNotes = visitNotes.orEmpty().map { VisitNote(LocalDate.parse(it.visitedOn), it.note) },
    comments = comments.orEmpty().map { c ->
        Comment(c.id, c.body, c.by, c.me, c.createdAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.EPOCH)
    },
)

/** What a person types in about a place; a new one may carry a first visit and the creator's rating. */
@Serializable
data class NetworkPlaceInput(
    val name: String,
    val area: String,
    val cuisine: String,
    val category: String,
    @SerialName("map_url") val mapUrl: String,
    val notes: String,
    /** Left out unless known: an edit without them keeps the place's. */
    val lat: Double? = null,
    val lng: Double? = null,
    val visit: NetworkNewVisit? = null,
    val stars: Int? = null,
)

@Serializable
data class NetworkNewVisit(@SerialName("visited_on") val visitedOn: String, val note: String = "")

/** A ride ended (POST /api/bus/stops/{id}/done): whether the phone got to the stop and buzzed. */
@Serializable
data class NetworkRideDone(val arrived: Boolean)

/** When you went (PUT /api/places/{id}/been): the one date a place shows. */
@Serializable
data class NetworkBeen(@SerialName("visited_on") val visitedOn: String)

@Serializable
data class NetworkStars(val stars: Int)

@Serializable
data class NetworkLookup(
    val url: String,
    val position: Boolean = false,
    val details: Boolean = false,
    val name: String = "",
)

@Serializable
data class NetworkLookupResult(
    val name: String = "",
    @SerialName("map_url") val mapUrl: String = "",
    val area: String = "",
    val category: String = "",
    val food: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("found_by_name") val foundByName: Boolean = false,
)

@Serializable
data class NetworkFoundPlace(
    val name: String,
    val area: String = "",
    val street: String = "",
    val kind: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    @SerialName("place_id") val placeId: String = "",
    val food: String = "",
    @SerialName("map_url") val mapUrl: String = "",
    val category: String = "",
    val meters: Int? = null,
    val source: String = "",
)

fun NetworkFoundPlace.asModel() = com.rudnam.samfran.core.model.FoundPlace(
    name, area, street, kind, lat, lng, placeId, food, mapUrl,
    category = category.takeIf { it.isNotEmpty() }?.let(PlaceCategory::of),
    meters = meters,
    source = source,
)

@Serializable
data class NetworkShiftDay(
    val date: String,
    val code: String,
    val kind: String = "other",
    val label: String = "",
    val start: String? = null,
    val end: String? = null,
    val problem: String? = null,
    /** Others on the same shift (the same code that day), names as on the sheet. */
    val with: List<String>? = null,
    /** Others on other shifts whose hours overlap it; older servers leave it out. */
    val others: List<NetworkShiftThere>? = null,
    /** Everyone kept around the day; older servers leave it out. */
    val people: List<NetworkCoworker>? = null,
)

@Serializable
data class NetworkShiftThere(
    val name: String,
    val code: String,
    @SerialName("day_offset") val dayOffset: Int = 0,
    val start: String? = null,
    val end: String? = null,
)

/** Someone else at work around a day, as kept and as sent back when saving. */
@Serializable
data class NetworkCoworker(
    val name: String,
    val code: String,
    @SerialName("day_offset") val dayOffset: Int = 0,
)

/** A read still going: how far it's got (older servers send only the status). */
@Serializable
data class NetworkReadProgress(
    @SerialName("name_as_read") val nameAsRead: String? = null,
    @SerialName("days_read") val daysRead: Int = 0,
    @SerialName("days_in_month") val daysInMonth: Int = 0,
    @SerialName("row_done") val rowDone: Boolean = false,
    @SerialName("work_days") val workDays: Int = 0,
    @SerialName("people_read") val peopleRead: Int = 0,
)

@Serializable
data class NetworkMealRule(
    val mode: String = "off",
    val time: String? = null,
) {
    fun asModel() = MealRule(
        mode = MealRuleMode.fromApi(mode),
        time = time ?: "12:00",
    )
}

@Serializable
data class NetworkDayMeals(
    val breakfast: NetworkMealRule = NetworkMealRule(),
    val lunch: NetworkMealRule = NetworkMealRule(),
    val dinner: NetworkMealRule = NetworkMealRule(),
) {
    fun asModel() = DayMeals(breakfast.asModel(), lunch.asModel(), dinner.asModel())
}

fun MealRule.asNetwork() = NetworkMealRule(
    mode = mode.api,
    time = if (mode == MealRuleMode.Fixed) time else null,
)

fun DayMeals.asNetwork() = NetworkDayMeals(breakfast.asNetwork(), lunch.asNetwork(), dinner.asNetwork())

@Serializable
data class NetworkShiftSettings(
    @SerialName("person_name") val personName: String = "",
    @SerialName("name_on_sheet") val nameOnSheet: String = "",
    val lengths: Map<String, Double> = emptyMap(),
    @SerialName("time_zone") val timeZone: String = "",
    /** Older servers leave it out: the 15th and the last day. */
    @SerialName("closing_days") val closingDays: List<Int> = listOf(15, 31),
    @SerialName("meal_reminders") val mealReminders: Map<String, NetworkDayMeals>? = null,
    @SerialName("feed_path") val feedPath: String = "",
    val reader: Boolean = false,
)

fun NetworkShiftSettings.asModel(): ShiftSettings {
    val merged = defaultMealReminders().toMutableMap()
    if (mealReminders != null) {
        for (k in MEAL_DAY_KEYS) {
            mealReminders[k]?.let { merged[k] = it.asModel() }
        }
    }
    return ShiftSettings(personName, nameOnSheet, lengths, timeZone, closingDays, merged, feedPath, reader)
}

@Serializable
data class NetworkShiftMonth(
    val month: String,
    val settings: NetworkShiftSettings = NetworkShiftSettings(),
    val days: List<NetworkShiftDay> = emptyList(),
    @SerialName("name_as_read") val nameAsRead: String? = null,
    val notes: String? = null,
    /** This month's 締め申請通知 days (dates in it); null from older servers and photo reads. */
    @SerialName("closing_days") val closingDays: List<Int>? = null,
)

fun NetworkShiftMonth.asModel() = ShiftMonth(
    month = YearMonth.parse(month),
    settings = settings.asModel(),
    closingDays = closingDays,
    days = days.map { d ->
        ShiftDay(
            date = LocalDate.parse(d.date),
            code = d.code,
            kind = ShiftKind.entries.firstOrNull { it.name.equals(d.kind, ignoreCase = true) } ?: ShiftKind.Other,
            label = d.label,
            start = d.start?.let(OffsetDateTime::parse),
            end = d.end?.let(OffsetDateTime::parse),
            problem = d.problem,
            with = d.with.orEmpty(),
            others = d.others.orEmpty().map { o ->
                ShiftThere(o.name, o.code, o.dayOffset, o.start?.let(OffsetDateTime::parse), o.end?.let(OffsetDateTime::parse))
            },
            people = d.people.orEmpty().map { p -> ShiftCoworker(p.name, p.code, p.dayOffset) },
        )
    },
    nameAsRead = nameAsRead,
    notes = notes.orEmpty(),
)

@Serializable
data class NetworkShiftCode(
    val date: String,
    val code: String,
    /** Everyone at work around it, there during the shift or not: the server works out who's shown. */
    val people: List<NetworkCoworker> = emptyList(),
)

@Serializable
data class NetworkSaveShifts(
    val month: String,
    val days: List<NetworkShiftCode>,
    /** Names the photo reader got wrong, as fixed while checking a scan; later scans use them. */
    val corrections: List<NetworkNameFix>? = null,
    /** This month's 締め申請通知 days (dates in it); left out, they stay as they are. */
    @SerialName("closing_days") val closingDays: List<Int>? = null,
)

@Serializable
data class NetworkNameFix(val from: String, val to: String)

/** Only the fields being changed are sent. */
@Serializable
data class NetworkShiftSettingsInput(
    @SerialName("person_name") val personName: String? = null,
    @SerialName("name_on_sheet") val nameOnSheet: String? = null,
    val lengths: Map<String, Double>? = null,
    @SerialName("closing_days") val closingDays: List<Int>? = null,
    @SerialName("meal_reminders") val mealReminders: Map<String, NetworkDayMeals>? = null,
)

@Serializable
data class NetworkBusStop(
    val id: Long = 0,
    val name: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    @SerialName("alert_meters") val alertMeters: Int = 800,
    val shifts: List<String> = emptyList(),
    val ask: Boolean = false,
    /** Missing from an older server (or the phone's copy of its answer): a bus stop. */
    val kind: String = "bus",
    /** How the phone buzzes at this stop; missing from an older server, the person's. */
    val buzz: String? = null,
    /** Seconds of buzzing before the sound joins in here (0: never); missing from an older server, a minute. */
    @SerialName("sound_after") val soundAfter: Int = SoundAfter.DEFAULT,
    /** Whether that sound also plays out loud; missing from an older server, earphones only. */
    @SerialName("sound_aloud") val soundAloud: Boolean = false,
)

@Serializable
data class NetworkBusStops(
    val stops: List<NetworkBusStop> = emptyList(),
    @SerialName("last_id") val lastId: Long = 0,
    val buzz: String = "strong",
)

fun NetworkBusStops.asModel(): BusStops {
    val b = Buzz.from(buzz)
    return BusStops(
        stops.map { BusStop(true, it.name, it.lat, it.lng, it.alertMeters, it.buzz?.let(Buzz::from) ?: b, it.id, it.shifts, it.ask, StopKind.from(it.kind), it.soundAfter, it.soundAloud) },
        lastId,
        b,
    )
}

@Serializable
data class NetworkBusStopInput(
    val name: String,
    val lat: Double,
    val lng: Double,
    @SerialName("alert_meters") val alertMeters: Int,
    /** Left out (null), a changed stop keeps its own. */
    val shifts: List<String>? = null,
    /** Left out (null), a changed stop keeps its own; a new one asks. */
    val ask: Boolean? = null,
    /** "bus" or "train". Left out (null), a changed stop keeps its own; a new one is a bus stop. */
    val kind: String? = null,
    /** Left out (null), a changed stop keeps its own; a new one buzzes strong. */
    val buzz: String? = null,
    /** Left out (null), a changed stop keeps its own; a new one's is a minute. */
    @SerialName("sound_after") val soundAfter: Int? = null,
    /** Left out (null), a changed stop keeps its own; a new one's plays in earphones only. */
    @SerialName("sound_aloud") val soundAloud: Boolean? = null,
)

@Serializable
data class NetworkFoundStop(
    val name: String,
    val area: String = "",
    val kind: String = "bus",
    val lat: Double,
    val lng: Double,
)

fun NetworkFoundStop.asModel() = FoundStop(name, area, kind == "train", lat, lng)

@Serializable
data class NetworkActivity(
    val id: Long,
    val at: String,
    val who: String = "",
    val me: Boolean = false,
    val via: String = "app",
    val kind: String,
    val details: JsonObject = JsonObject(emptyMap()),
)

fun NetworkActivity.asModel() = ActivityEntry(
    id = id,
    at = runCatching { Instant.parse(at) }.getOrDefault(Instant.EPOCH),
    who = who,
    me = me,
    viaClaude = via == "claude",
    kind = kind,
    details = details.asDetails(),
)

private fun JsonElement?.string(): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: (this as? JsonPrimitive)?.content.orEmpty()

private fun JsonElement?.number(): Double? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.asDetails(): ActivityDetails {
    val lengths = (this["lengths"] as? JsonObject).orEmpty().mapValues { (_, v) ->
        val pair = v as? JsonArray
        pair?.getOrNull(0).number() to pair?.getOrNull(1).number()
    }
    val settings = listOf("person_name", "name_on_sheet", "time_zone", "closing_days").mapNotNull { key ->
        val pair = this[key] as? JsonArray ?: return@mapNotNull null
        key to (pair.getOrNull(0).string() to pair.getOrNull(1).string())
    }.toMap()
    return ActivityDetails(
        name = this["name"].string(),
        been = (this["been"] as? JsonPrimitive)?.booleanOrNull ?: false,
        arrived = (this["arrived"] as? JsonPrimitive)?.booleanOrNull ?: false,
        stars = (this["stars"] as? JsonPrimitive)?.intOrNull ?: 0,
        month = this["month"].string(),
        email = this["email"].string(),
        lengths = lengths,
        settings = settings,
        mealRemindersChanged = (this["meal_reminders"] as? JsonPrimitive)?.booleanOrNull ?: false,
        features = listOf("shifts", "ride", "locks").mapNotNull { key ->
            (this[key] as? JsonPrimitive)?.booleanOrNull?.let { key to it }
        }.toMap(),
    )
}

@Serializable
data class NetworkMcpToken(
    val id: Long,
    val name: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
)

fun NetworkMcpToken.asModel() = McpToken(id, name, Instant.parse(createdAt), lastUsedAt?.let(Instant::parse))

@Serializable
data class NetworkChangelogEntry(
    val version: Int,
    @SerialName("version_name") val versionName: String = "",
    val en: List<String> = emptyList(),
    val ja: List<String> = emptyList(),
)

fun NetworkChangelogEntry.asModel() = ChangelogEntry(version, versionName, en, ja)

@Serializable
data class NetworkApk(
    val url: String,
    val size: Long = 0,
    val version: Int? = null,
    @SerialName("version_name") val versionName: String? = null,
    val changelog: List<NetworkChangelogEntry> = emptyList(),
)

@Serializable
data class NetworkDownloads(val android: NetworkApk? = null)

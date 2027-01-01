package com.rudnam.samfran.feature.places.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.model.Tone
import com.rudnam.samfran.core.model.Wrapped
import com.rudnam.samfran.core.model.WrappedShot
import com.rudnam.samfran.core.model.WrappedStop
import com.rudnam.samfran.feature.places.R
import com.rudnam.samfran.feature.places.short
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateStyle
import java.util.Locale
import kotlin.math.max

/** The recap's pages, in order; one with nothing to show is left out. */
internal enum class Leaf { Cover, Count, Map, Months, BigDay, Photos, Loved, Words, Outro }

/** When the map's line starts drawing. */
private const val MAP_START = 900

internal val Wrapped.located: List<WrappedStop> get() = stops.filter { it.lat != null && it.lng != null }

internal fun Wrapped.leaves(): List<Leaf> = buildList {
    add(Leaf.Cover)
    add(Leaf.Count)
    if (located.size >= 2) add(Leaf.Map)
    if (visits > 0) add(Leaf.Months)
    if (biggestDay != null) add(Leaf.BigDay)
    if (photos > 0 && collage.isNotEmpty()) add(Leaf.Photos)
    if (loved.isNotEmpty()) add(Leaf.Loved)
    if (words.isNotEmpty()) add(Leaf.Words)
    add(Leaf.Outro)
}

/** How long a page stays before the next: its animations, then time to read. Null: it waits (the last). */
internal fun Leaf.length(w: Wrapped): Long? = when (this) {
    Leaf.Cover -> 6_500
    Leaf.Count -> 7_500
    Leaf.Map -> routeTimes(w.located, MAP_START).whole + 4_000L
    Leaf.Months -> 7_500
    Leaf.BigDay -> 6_500L + (w.biggestDay?.stops?.size ?: 0).coerceAtMost(6) * 450
    Leaf.Photos -> 7_500
    Leaf.Loved -> 7_000L + w.loved.size.coerceAtMost(LOVED_SHOWN) * 130
    Leaf.Words -> 4_500L + w.words.size * 2_200
    Leaf.Outro -> null
}

/** Light pages want dark status bar icons. */
internal val Leaf.light: Boolean get() = this == Leaf.Count || this == Leaf.Loved

private const val LOVED_SHOWN = 8

/** What a page needs besides the year. */
internal class LeafContext(
    val w: Wrapped,
    val space: Space?,
    val locale: Locale,
    val onShare: () -> Unit,
    val onAgain: () -> Unit,
    val onSave: () -> Unit = {},
    val forExport: Boolean = false,
)

@Composable
internal fun LeafContent(leaf: Leaf, c: LeafContext, time: Time) {
    when (leaf) {
        Leaf.Cover -> Cover(c, time)
        Leaf.Count -> Count(c, time)
        Leaf.Map -> MapLeaf(c, time)
        Leaf.Months -> Months(c, time)
        Leaf.BigDay -> BigDay(c, time)
        Leaf.Photos -> Photos(c, time)
        Leaf.Loved -> Loved(c, time)
        Leaf.Words -> Words(c, time)
        Leaf.Outro -> Outro(c, time)
    }
}

/** A page's ground, edge to edge, with its content clear of the bars and the story's controls. */
@Composable
private fun Ground(color: Color, forExport: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(color)) {
        val inner = if (forExport) {
            Modifier.fillMaxSize().padding(top = 24.dp)
        } else {
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 56.dp)
        }
        Box(inner, content = content)
    }
}

@Composable
private fun Kicker(text: String, color: Color, time: Time, at: Int = 100) {
    Text(text.uppercase(), style = kicker(color), modifier = Modifier.rise(time, at))
}

/** A photo, or its colour while it comes (or when it can't). */
@Composable
private fun Shot(url: String?, modifier: Modifier, placeholder: Color = Color(0xFF3A2A20)) {
    Box(modifier.background(placeholder)) {
        if (url != null) AsyncImage(url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

private val placeholders = listOf(Color(0xFF3A2A20), Color(0xFF2B3A2E), Color(0xFF3E2B33), Color(0xFF2A3344), Color(0xFF433322), Color(0xFF24343A), Color(0xFF3B2A22), Color(0xFF26392B))

/** The first part of an area, the way the server counts cities. */
internal fun cityOf(area: String) = area.trim().split(Regex("[\\s,、]+")).firstOrNull().orEmpty()

@Composable
private fun joined(items: List<String>, locale: Locale): String {
    val and = stringResource(R.string.wr_and)
    if (locale.language == "ja") return items.joinToString(and)
    return when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " $and " + items.last()
    }
}

internal fun shortDate(d: LocalDate, locale: Locale): String =
    d.format(DateTimeFormatter.ofPattern(if (locale.language == "ja") "M月d日" else "MMM d", locale))

private fun shortMonth(d: LocalDate, locale: Locale) = d.month.getDisplayName(DateStyle.SHORT, locale)

// 1 · The cover: a pile of the year's photos falls in, then the title.

/** Where the pile's photos land, on a 390-wide board: x, y, width, height, turn. */
private val pile = listOf(
    floatArrayOf(22f, 30f, 150f, 196f, -7f),
    floatArrayOf(196f, 0f, 170f, 140f, 5f),
    floatArrayOf(150f, 150f, 124f, 160f, -2f),
    floatArrayOf(270f, 168f, 104f, 132f, 8f),
    floatArrayOf(30f, 246f, 128f, 108f, 4f),
)

@Composable
private fun Cover(c: LeafContext, time: Time) = Ground(Wr.Night, c.forExport) {
    val shots = remember(c.w, c.forExport) {
        (c.w.collage.map { if (c.forExport) it.url else it.thumbUrl } +
            c.w.stops.mapNotNull { it.photo?.let { p -> if (c.forExport) p.url else p.thumbUrl } }).distinct().take(pile.size)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(420.dp).padding(top = 24.dp)) {
        val k = maxWidth.value / 390f
        pile.forEachIndexed { n, (x, y, w, h, r) ->
            Shot(
                shots.getOrNull(n),
                Modifier
                    .offset((x * k).dp, (y * k).dp)
                    .size((w * k).dp, (h * k).dp)
                    .drop(time, 150 + n * 280, r)
                    .shadow(18.dp, RoundedCornerShape(14.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .border(5.dp, Wr.Paper, RoundedCornerShape(14.dp)),
                placeholders[n],
            )
        }
    }
    Column(Modifier.align(Alignment.BottomStart).padding(start = 28.dp, end = 28.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        c.space?.members?.takeIf { it.size == 2 }?.sortedBy { it.me }?.let { (a, b) -> Kicker("${a.name} & ${b.name}", Wr.Peach, time, 1600) }
        Text(stringResource(R.string.wr_our_year, c.w.year), style = display(76.sp, Wr.Paper, -0.035f).copy(lineHeight = 70.sp), modifier = Modifier.rise(time, 1750))
        Text(stringResource(R.string.wr_cover_body), style = body(17.sp, Wr.Sand), modifier = Modifier.rise(time, 2000))
        if (!c.forExport) {
            Text(
                stringResource(R.string.wr_tap_to_start),
                style = body(13.sp, Color(0xFF9C8C7E), FontWeight.SemiBold),
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp).rise(time, 2600),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

// 2 · How many places, and of what kind.

@Composable
private fun Count(c: LeafContext, time: Time) = Ground(Wr.Cream, c.forExport) {
    val w = c.w
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(top = 40.dp, bottom = 36.dp)) {
        Kicker(stringResource(R.string.wr_we_went_to), Wr.Rust, time)
        Text(
            counted(w.places, time, 300),
            style = display(if (w.places >= 100) 140.sp else 168.sp, Wr.Orange, -0.06f).copy(lineHeight = 160.sp),
            modifier = Modifier.offset(x = (-6).dp).rise(time, 250),
        )
        Text(pluralStringResource(R.plurals.wr_places_together, w.places), style = display(30.sp, Wr.Ink, -0.02f), modifier = Modifier.rise(time, 1200))
        Text(
            stringResource(
                R.string.wr_across,
                pluralStringResource(R.plurals.wr_across_cities, w.cities, w.cities),
                pluralStringResource(R.plurals.wr_on_days, w.days, w.days),
            ),
            style = body(16.sp, Wr.Dust),
            modifier = Modifier.padding(top = 8.dp).rise(time, 1400),
        )
        Spacer(Modifier.weight(1f))
        val kinds = w.categories.filter { it.second > 0 }.take(6)
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            kinds.forEachIndexed { k, (cat, n) ->
                Box(Modifier.weight(n.toFloat()).fillMaxHeight().growRight(time, 1900 + k * 180).background(cat.recapColor))
            }
        }
        Spacer(Modifier.height(14.dp))
        kinds.forEachIndexed { k, (cat, n) ->
            val at = 2000 + k * 180
            Box(Modifier.fillMaxWidth().height(1.dp).background(Wr.Ink.copy(alpha = 0.1f)).rise(time, at))
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).rise(time, at), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(cat.recapColor))
                Text(stringResource(cat.short), style = body(16.sp, Wr.Ink, FontWeight.SemiBold), modifier = Modifier.weight(1f))
                Text(counted(n, time, at), style = body(16.sp, Wr.Ink, FontWeight.Bold))
            }
        }
    }
}

// 3 · The map.

@Composable
private fun MapLeaf(c: LeafContext, time: Time) = Ground(Wr.Ground, c.forExport) {
    val w = c.w
    val stops = remember(w) { w.located }
    val times = remember(stops) { routeTimes(stops, MAP_START) }
    val fg = Color(0xFFF4EFFF)
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 28.dp).padding(top = 36.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Kicker(stringResource(R.string.wr_where_we_went), Color(0xFFFFB37A), time)
            val first = w.first?.name ?: stops.first().name
            val last = w.last?.name ?: stops.last().name
            Text(stringResource(R.string.wr_from_to, first, last), style = display(32.sp, fg, -0.025f).copy(lineHeight = 36.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.rise(time, 250))
        }
        val described = stringResource(R.string.wr_map_described)
        RouteMap(stops, time, MAP_START, c.locale, Modifier.fillMaxWidth().weight(1f).padding(top = 16.dp).semantics { contentDescription = described })
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 18.dp, bottom = 36.dp).rise(time, times.whole - 400, 800), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (w.farthest.size == 2) Stat(w.farthestKm.toString(), stringResource(R.string.wr_km), stringResource(R.string.wr_farthest_two), Modifier.weight(1f))
            Stat(w.cities.toString(), "", pluralStringResource(R.plurals.wr_cities_label, w.cities), Modifier.weight(1f))
            Stat(w.days.toString(), "", pluralStringResource(R.plurals.wr_days_label, w.days), Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(big: String, unit: String, sub: String, modifier: Modifier) {
    Column(modifier) {
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(big)
                pushStyle(androidx.compose.ui.text.SpanStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Wr.Lilac))
                append(unit)
                pop()
            },
            style = display(34.sp, Color(0xFFF4EFFF)),
        )
        Text(sub, style = body(12.sp, Wr.Lilac))
    }
}

// 4 · The busiest months.

@Composable
private fun Months(c: LeafContext, time: Time) = Ground(Wr.Orange, c.forExport) {
    val w = c.w
    val most = w.months.max()
    val tops = w.months.indices.filter { w.months[it] == most }.take(2)
    fun name(i: Int) = Month.of(i + 1).getDisplayName(DateStyle.FULL, c.locale)
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(top = 40.dp, bottom = 40.dp)) {
        Kicker(stringResource(if (tops.size > 1) R.string.wr_busiest_months else R.string.wr_busiest_month), Color(0xFFFFE2CC), time)
        val headline = if (tops.size > 1) {
            pluralStringResource(R.plurals.wr_month_two, most, name(tops[0]), name(tops[1]), most)
        } else {
            pluralStringResource(R.plurals.wr_month_one, most, name(tops[0]), most)
        }
        Text(headline, style = display(40.sp, Color.White).copy(lineHeight = 42.sp), modifier = Modifier.padding(top = 14.dp).rise(time, 250))
        val where = tops.mapNotNull { m ->
            val cities = w.stops.filter { it.on.monthValue == m + 1 }.map { cityOf(it.area) }.filter { it.isNotEmpty() }.distinct().take(3)
            if (cities.isEmpty()) null else stringResource(R.string.wr_where_in_month, joined(cities, c.locale), name(m))
        }
        if (where.isNotEmpty()) {
            Text(where.joinToString(" "), style = body(16.sp, Color(0xFFFFE2CC)), modifier = Modifier.padding(top = 14.dp).rise(time, 500))
        }
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 32.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            w.months.forEachIndexed { k, n ->
                val top = n == most && n > 0
                val at = 1000 + k * 120 + if (top) 500 else 0
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (n > 0) n.toString() else "", style = body(12.sp, if (top) Color.White else Color.White.copy(alpha = 0.75f), FontWeight.Bold), modifier = Modifier.rise(time, at + 350))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight((0.82f * n / max(most, 1)).coerceAtLeast(0.012f))
                                    .growUp(time, at)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                                    .background(if (top) Color.White else Color.White.copy(alpha = 0.38f)),
                            )
                        }
                    }
                    Text(
                        Month.of(k + 1).getDisplayName(DateStyle.SHORT, c.locale).removeSuffix("."),
                        style = body(11.sp, Color.White.copy(alpha = 0.8f), FontWeight.SemiBold),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// 5 · The day they went to the most places.

@Composable
private fun BigDay(c: LeafContext, time: Time) {
    val day = c.w.biggestDay ?: return
    val shown = day.stops.take(6)
    Box(Modifier.fillMaxSize().background(Wr.Cream)) {
        Box(Modifier.fillMaxWidth().height(330.dp).clip(RoundedCornerShape(0.dp))) {
            Shot(day.stops.firstNotNullOfOrNull { it.photo?.url }, Modifier.fillMaxSize().pushIn(time), Color(0xFF3A2A20))
            Box(Modifier.fillMaxWidth().height(130.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Wr.Cream.copy(alpha = 0f), Wr.Cream))))
            Box(Modifier.fillMaxWidth().height(120.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))))
        }
        val contentMod = if (c.forExport) {
            Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(top = 250.dp, bottom = 24.dp)
        } else {
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 28.dp).padding(top = 250.dp, bottom = 24.dp)
        }
        Column(contentMod) {
            Kicker(stringResource(R.string.wr_biggest_day, shortDate(day.on, c.locale)), Wr.Rust, time, 300)
            val cities = day.stops.map { cityOf(it.area) }.filter { it.isNotEmpty() }.distinct()
            val n = day.stops.size
            val headline = if (cities.size == 1) pluralStringResource(R.plurals.wr_in_one_day_in, n, n, cities[0]) else pluralStringResource(R.plurals.wr_in_one_day, n, n)
            Text(headline, style = display(36.sp, Wr.Ink).copy(lineHeight = 38.sp), modifier = Modifier.padding(top = 10.dp, bottom = 24.dp).rise(time, 500))
            shown.forEachIndexed { i, stop ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Text("%02d".format(i + 1), style = body(12.sp, Color(0xFF8E8174), FontWeight.Bold), modifier = Modifier.width(36.dp).padding(top = 3.dp).rise(time, 1000 + i * 450))
                    Column(Modifier.width(18.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.padding(top = 4.dp).size(12.dp).pop(time, 950 + i * 450).clip(CircleShape).background(stop.category.recapColor))
                        if (i < shown.lastIndex) {
                            Box(Modifier.padding(top = 4.dp).width(2.dp).weight(1f).growDown(time, 1150 + i * 450).background(Color(0xFFE7D8C6)))
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 10.dp, bottom = 12.dp).rise(time, 1050 + i * 450)) {
                        Text(stop.name, style = body(18.sp, Wr.Ink, FontWeight.Bold).copy(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (stop.area.isNotEmpty()) Text(stop.area, style = body(13.sp, Color(0xFF7A6C5F)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// 6 · The photos.

/** Where each photo sits on a 3-wide grid: column, row, width, height; and when it pops in (its turn). */
private val tenTiles = listOf(
    intArrayOf(0, 0, 2, 2, 0), intArrayOf(2, 0, 1, 1, 3), intArrayOf(2, 1, 1, 1, 6), intArrayOf(0, 2, 1, 2, 1), intArrayOf(1, 2, 1, 1, 5),
    intArrayOf(2, 2, 1, 1, 2), intArrayOf(1, 3, 2, 1, 7), intArrayOf(0, 4, 1, 1, 4), intArrayOf(1, 4, 1, 1, 8), intArrayOf(2, 4, 1, 1, 9),
)

/** With fewer than ten: the first large, the rest in a row after it. */
private fun tiles(n: Int): List<IntArray> {
    if (n >= tenTiles.size) return tenTiles
    if (n <= 1) return listOf(intArrayOf(0, 0, 3, 2, 0)).take(n)
    val rest = buildList {
        add(intArrayOf(2, 0, 1, 1, 1))
        add(intArrayOf(2, 1, 1, 1, 2))
        var k = 0
        while (size < n - 1) {
            add(intArrayOf(k % 3, 2 + k / 3, 1, 1, 3 + k))
            k++
        }
    }
    return listOf(intArrayOf(0, 0, 2, 2, 0)) + rest.take(n - 1)
}

@Composable
private fun Photos(c: LeafContext, time: Time) = Ground(Wr.Night, c.forExport) {
    val w = c.w
    val shots: List<WrappedShot> = w.collage.take(10)
    val layout = tiles(shots.size)
    val rows = layout.maxOf { it[1] + it[3] }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp).padding(top = 8.dp)) {
            val gap = 6.dp
            val cell: Dp = (maxWidth - gap * 2) / 3
            val rowHeight = minOf(cell, (maxHeight - gap * (rows - 1)) / rows)
            layout.forEachIndexed { i, (col, row, cw, rh, turn) ->
                Shot(
                    if (c.forExport) shots[i].url else shots[i].thumbUrl,
                    Modifier
                        .offset((cell + gap) * col, (rowHeight + gap) * row)
                        .size(cell * cw + gap * (cw - 1), rowHeight * rh + gap * (rh - 1))
                        .pop(time, 100 + turn * 160)
                        .clip(RoundedCornerShape(10.dp)),
                    placeholders[i % placeholders.size],
                )
            }
            Box(Modifier.fillMaxWidth().height(110.dp).offset(y = (rowHeight + gap) * rows - 100.dp).background(Brush.verticalGradient(listOf(Wr.Night.copy(alpha = 0f), Wr.Night))))
        }
        Column(Modifier.padding(horizontal = 28.dp).padding(top = 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Kicker(stringResource(R.string.wr_photos), Wr.Peach, time, 1400)
            Text(counted(w.photos, time, 1550), style = display(96.sp, Wr.Paper, -0.05f).copy(lineHeight = 90.sp), modifier = Modifier.rise(time, 1500))
            val saved = pluralStringResource(R.plurals.wr_photos_saved, w.photos)
            val most = w.mostPhotos?.let { (name, n) -> " " + stringResource(R.string.wr_most_photos, name, n) }.orEmpty()
            Text(saved + most, style = body(17.sp, Wr.Sand), modifier = Modifier.rise(time, 2400))
        }
    }
}

// 7 · The places both gave five stars.

@Composable
private fun Loved(c: LeafContext, time: Time) = Ground(Wr.Honey, c.forExport) {
    val w = c.w
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(top = 36.dp, bottom = 24.dp)) {
        Kicker(stringResource(R.string.wr_both_five), Wr.Umber, time)
        Row(Modifier.padding(top = 10.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(counted(w.loved.size, time, 300), style = display(84.sp, Wr.Ink, -0.05f).copy(lineHeight = 80.sp), modifier = Modifier.rise(time, 250))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { repeat(5) { k -> Star(Modifier.size(15.dp).stamp(time, 500 + k * 140)) } }
                Text(pluralStringResource(R.plurals.wr_loved, w.loved.size), style = body(16.sp, Wr.Ink, FontWeight.Bold).copy(lineHeight = 20.sp), modifier = Modifier.rise(time, 1100))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) { LovedRows(c, time) }
    }
}

@Composable
private fun LovedRows(c: LeafContext, time: Time) {
    val w = c.w
    w.loved.take(LOVED_SHOWN).forEachIndexed { i, stop ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).rise(time, 1400 + i * 130), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Shot(stop.photo?.let { if (c.forExport) it.url else it.thumbUrl }, Modifier.size(48.dp).clip(RoundedCornerShape(11.dp)), stop.category.recapColor.copy(alpha = 0.35f))
            Column(Modifier.weight(1f)) {
                Text(stop.name, style = body(15.sp, Wr.Ink, FontWeight.Bold).copy(lineHeight = 19.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(cityOf(stop.area), shortMonth(stop.on, c.locale)).filter { it.isNotEmpty() }.joinToString(" · "), style = body(12.sp, Color(0xFF6E5A2E)), maxLines = 1)
            }
            Text("%02d".format(i + 1), style = body(11.sp, Wr.Umber, FontWeight.ExtraBold))
        }
    }
}

@Composable
private fun Star(modifier: Modifier) {
    Canvas(modifier) {
        val s = size.width / 24f
        val pts = listOf(12f to 2.5f, 14.9f to 8.6f, 21.5f to 9.4f, 16.6f to 14f, 17.9f to 20.6f, 12f to 17.3f, 6.1f to 20.6f, 7.4f to 14f, 2.5f to 9.4f, 9.1f to 8.6f)
        val path = Path().apply {
            pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * s, y * s) else lineTo(x * s, y * s) }
            close()
        }
        drawPath(path, Wr.Gold)
    }
}

// 8 · What they wrote.

@Composable
private fun Words(c: LeafContext, time: Time) = Ground(Wr.Red, c.forExport) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(top = 36.dp, bottom = 24.dp)) {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Kicker(stringResource(R.string.wr_in_our_words), Wr.Blush, time)
            Text(stringResource(R.string.wr_what_we_wrote), style = display(34.sp, Color.White, -0.025f), modifier = Modifier.rise(time, 250))
        }
        Column(Modifier.weight(1f).padding(top = 16.dp), verticalArrangement = Arrangement.Center) { Quotes(c, time) }
    }
}

@Composable
private fun Quotes(c: LeafContext, time: Time) {
    val turns = listOf(-1.5f, 1.5f, -1f, 1f)
    c.w.words.take(4).forEachIndexed { n, words ->
        val tone = c.space?.toneOf(words.by) ?: Tone.A
        Column(
            Modifier
                .padding(bottom = 16.dp)
                .fillMaxWidth()
                .pop(time, 600 + n * 2_000, turns[n])
                .shadow(10.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFFFFFDFA))
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.wr_quote, words.text), style = body(18.sp, Wr.Ink, FontWeight.Bold).copy(lineHeight = 24.sp), maxLines = 4, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(if (tone == Tone.B) Color(0xFFFF8A1F) else Wr.Red), contentAlignment = Alignment.Center) {
                    Text(words.by.take(1).uppercase(), style = body(10.sp, Color.White, FontWeight.ExtraBold).copy(lineHeight = 12.sp))
                }
                Text(words.by, style = body(12.sp, Wr.Ink, FontWeight.Bold))
                Text(listOf(words.place, shortDate(words.on, c.locale)).filter { it.isNotEmpty() }.joinToString(" · "), style = body(12.sp, Color(0xFF7A6C5F)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// 9 · What's next, and the way out.

@Composable
private fun Outro(c: LeafContext, time: Time) = Ground(Wr.Night, c.forExport) {
    val w = c.w
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(top = 44.dp, bottom = 28.dp)) {
        Kicker(stringResource(R.string.wr_next_up), Wr.Peach, time)
        Text(stringResource(R.string.wr_heres_to, w.year + 1), style = display(48.sp, Wr.Paper, -0.035f).copy(lineHeight = 50.sp), modifier = Modifier.padding(top = 14.dp).rise(time, 250))
        Text(
            if (w.want > 0) pluralStringResource(R.plurals.wr_on_list, w.want, w.want) else stringResource(R.string.wr_nothing_on_list),
            style = body(16.sp, Wr.Sand),
            modifier = Modifier.padding(top = 14.dp, bottom = 8.dp).rise(time, 600),
        )
        w.next.take(5).forEachIndexed { k, name ->
            Column(Modifier.rise(time, 1000 + k * 200)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Wr.Paper.copy(alpha = 0.12f)))
                Row(Modifier.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(18.dp).border(2.dp, Wr.Dust, RoundedCornerShape(5.dp)))
                    Text(name, style = body(16.sp, Wr.Paper, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (!c.forExport) OutroButtons(c, time)
    }
}

@Composable
private fun ColumnScope.OutroButtons(c: LeafContext, time: Time) {
    Column(Modifier.fillMaxWidth().rise(time, 2300), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        androidx.compose.material3.Button(
            onClick = c.onSave,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(27.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Wr.Glow, contentColor = Wr.Night),
        ) { Text(stringResource(R.string.wr_save_our_year), style = body(16.sp, Wr.Night, FontWeight.ExtraBold)) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.Button(
                onClick = c.onShare,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(24.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Wr.Paper.copy(alpha = 0.12f),
                    contentColor = Wr.Paper,
                ),
            ) { Text(stringResource(R.string.wr_share_card), style = body(14.sp, Wr.Paper, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            androidx.compose.material3.TextButton(onClick = c.onAgain, modifier = Modifier.weight(1f).height(48.dp)) {
                Text(stringResource(R.string.wr_watch_again), style = body(14.sp, Wr.Paper, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

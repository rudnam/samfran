package com.rudnam.samfran.feature.places.wrapped

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rudnam.samfran.core.designsystem.theme.Jakarta
import com.rudnam.samfran.core.model.WrappedStop
import com.rudnam.samfran.feature.places.R
import java.time.Month
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The year on a map of Japan, drawn here rather than by Google Maps so the
 * camera can fly smoothly: a line draws from place to place in the order
 * they went, a ball at its tip, each place popping in as the ball reaches it,
 * the camera following from one part of the country to the next, and at the
 * end, the whole year at once. The land is Natural Earth's (public domain,
 * res/raw/japan_coast.txt: one outline a line, "lng,lat" pairs).
 */

/** Where the map's coordinates are measured from; longitudes shrink by its latitude. */
private const val LNG0 = 137.0
private const val LAT0 = 35.0
private val SHRINK = cos(LAT0 * PI / 180)

private fun project(lng: Double, lat: Double) = Offset(((lng - LNG0) * SHRINK).toFloat(), (LAT0 - lat).toFloat())

/** How long the line takes to draw, and when the camera has pulled back to show it all. */
internal class RouteTimes(val start: Int, val arrivals: List<Int>) {
    val drawn: Int get() = arrivals.last()
    val overview: Int get() = drawn + 500
    val whole: Int get() = overview + 1700
}

/** A camera: what's in the middle of the map, and how many pixels a map unit (a degree, about) is. */
private data class Camera(val center: Offset, val zoom: Float)

/** A place to name on the map, so it's clear where the line is; shown only near where they went. */
private class Town(val en: String, val ja: String, val lng: Double, val lat: Double)

/** In the order they're named when two would overlap. */
private val towns = listOf(
    Town("Chiryu", "知立", 137.050, 34.989),
    Town("Tokyo", "東京", 139.767, 35.681),
    Town("Osaka", "大阪", 135.502, 34.694),
    Town("Nagoya", "名古屋", 136.906, 35.171),
    Town("Kyoto", "京都", 135.768, 35.012),
    Town("Nara", "奈良", 135.805, 34.685),
    Town("Yokohama", "横浜", 139.638, 35.444),
    Town("Kamakura", "鎌倉", 139.547, 35.319),
    Town("Mt. Fuji", "富士山", 138.727, 35.361),
    Town("Hamamatsu", "浜松", 137.726, 34.711),
    Town("Toyohashi", "豊橋", 137.392, 34.769),
    Town("Okazaki", "岡崎", 137.174, 34.955),
    Town("Shizuoka", "静岡", 138.383, 34.975),
    Town("Kobe", "神戸", 135.196, 34.690),
    Town("Gifu", "岐阜", 136.761, 35.423),
    Town("Ise", "伊勢", 136.706, 34.487),
    Town("Hakone", "箱根", 139.107, 35.232),
    Town("Kanazawa", "金沢", 136.656, 36.561),
    Town("Nagano", "長野", 138.181, 36.649),
    Town("Sendai", "仙台", 140.882, 38.268),
    Town("Hiroshima", "広島", 132.455, 34.385),
    Town("Fukuoka", "福岡", 130.402, 33.590),
    Town("Sapporo", "札幌", 141.354, 43.062),
)

/** Japan's coast, read once. */
private var coastCache: Path? = null

private fun coast(resources: Resources): Path = coastCache ?: Path().also { path ->
    resources.openRawResource(R.raw.japan_coast).bufferedReader().useLines { lines ->
        lines.filter { it.isNotBlank() }.forEach { line ->
            line.trim().split(' ').forEachIndexed { i, pair ->
                val (lng, lat) = pair.split(',').map(String::toDouble)
                val p = project(lng, lat)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            path.close()
        }
    }
    coastCache = path
}

/** The route worked out once: its curves, when the ball reaches each place, and the camera's stops. */
private class Route(stops: List<WrappedStop>, start: Int) {
    val points = stops.map { project(it.lng!!, it.lat!!) }
    val months = stops.map { it.on.month }

    /** Each leg as a curve bowed upward a little, sampled finely enough to look smooth. */
    val legs: List<List<Offset>> = points.zipWithNext { a, b ->
        val d = (b - a).getDistance()
        val mid = (a + b) / 2f
        val control = if (d < 1e-4f) mid else mid + Offset(0f, -d * 0.28f)
        val n = if (d > 0.08f) 24 else 4
        (0..n).map { k ->
            val u = k / n.toFloat()
            a * ((1 - u) * (1 - u)) + control * (2 * (1 - u) * u) + b * (u * u)
        }
    }

    val times: RouteTimes = run {
        val lengths = points.zipWithNext { a, b -> (b - a).getDistance() }
        val longest = lengths.maxOrNull()?.takeIf { it > 0f } ?: 1f
        // A long leg takes longer, but not in proportion: hops between neighbours still show.
        val weights = lengths.map { 0.45f + 1.6f * sqrt(it / longest) }
        val total = weights.sum().takeIf { it > 0f } ?: 1f
        val ms = (points.size * 420).coerceIn(6500, 12500)
        var at = start.toFloat()
        RouteTimes(start, listOf(start) + weights.map { w -> at += ms * w / total; at.toInt() })
    }

    /** Runs of places close enough to show together, each with the camera that shows them. */
    val groups: List<IntRange> = buildList {
        var first = 0
        var box = Rect(points[0], points[0])
        for (i in 1 until points.size) {
            val grown = Rect(min(box.left, points[i].x), min(box.top, points[i].y), max(box.right, points[i].x), max(box.bottom, points[i].y))
            if (grown.width > 1.5f || grown.height > 1.05f) {
                add(first until i)
                first = i
                box = Rect(points[i], points[i])
            } else {
                box = grown
            }
        }
        add(first until points.size)
    }

    fun box(range: IntRange): Rect {
        val xs = range.map { points[it].x }
        val ys = range.map { points[it].y }
        return Rect(xs.min(), ys.min(), xs.max(), ys.max())
    }
}

/** The camera that shows [box] whole in a [width]×[height] map, not closer than [closest] map units across. */
private fun fit(box: Rect, width: Float, height: Float, closest: Float = 0.6f, pad: Float = 1.45f): Camera {
    val w = max(box.width * pad, closest)
    val h = max(box.height * pad, closest * height / width)
    return Camera(box.center, min(width / w, height / h))
}

/** Moves from [a] to [b] as [e] goes 0 to 1, pulling back mid-way when they're far apart. */
private fun fly(a: Camera, b: Camera, e: Float, width: Float): Camera {
    val apart = (b.center - a.center).getDistance() * min(a.zoom, b.zoom) / width
    val bump = (apart * 0.35f).coerceIn(0f, 0.55f)
    val zoom = exp(ln(a.zoom) + (ln(b.zoom) - ln(a.zoom)) * e) * (1f - bump * sin(PI.toFloat() * e))
    return Camera(a.center + (b.center - a.center) * e, zoom)
}

private fun Offset.lerp(to: Offset, f: Float) = this + (to - this) * f

/** The ball's place and how much of the line is drawn at [t]: (leg, fraction of it). */
private fun Route.at(t: Long): Pair<Int, Float> {
    val a = times.arrivals
    if (t <= a[0]) return 0 to 0f
    for (k in 1 until a.size) {
        if (t < a[k]) {
            val f = (t - a[k - 1]).toFloat() / (a[k] - a[k - 1]).coerceAtLeast(1)
            // Slow out of a place and into the next.
            return k - 1 to ((1 - cos(PI * f)) / 2).toFloat()
        }
    }
    return a.size - 2 to 1f
}

/** A point [f] of the way along a sampled leg. */
private fun List<Offset>.along(f: Float): Offset {
    if (f >= 1f) return last()
    val x = f * (size - 1)
    val i = x.toInt()
    return this[i].lerp(this[i + 1], x - i)
}

private fun Route.camera(t: Long, width: Float, height: Float): Camera {
    val a = times.arrivals
    val scenes = groups.map { fit(box(it), width, height) }
    val all = fit(Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y }), width, height, closest = 0.8f, pad = 1.3f)
    // Opening: in from a little further out.
    if (t < a[0]) {
        val e = progress(t, 0, times.start.coerceAtLeast(1), Glide)
        return Camera(scenes[0].center, scenes[0].zoom * (0.72f + 0.28f * e))
    }
    // Between one group's last place and the next's first, the camera flies across.
    for (g in 0 until groups.size - 1) {
        val leave = a[groups[g].last] + 120
        val reach = a[groups[g + 1].first] - 120
        if (t < leave) return scenes[g]
        if (t < reach) return fly(scenes[g], scenes[g + 1], Glide.transform((t - leave).toFloat() / (reach - leave)), width)
    }
    val lastScene = scenes.last()
    if (t < times.overview) return lastScene
    return fly(lastScene, all, progress(t, times.overview, times.whole - times.overview, Glide), width)
}

/** When the line drawn through [stops] reaches each, starting at [start] ms. */
internal fun routeTimes(stops: List<WrappedStop>, start: Int): RouteTimes = Route(stops, start).times

/**
 * The map: [stops] (each with a position, in the order they went) joined by
 * a line that starts drawing at [start] ms.
 */
@Composable
internal fun RouteMap(stops: List<WrappedStop>, time: Time, start: Int, locale: Locale, modifier: Modifier = Modifier) {
    val resources = LocalContext.current.resources
    val land by produceState<Path?>(coastCache, resources) {
        if (value == null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { coast(resources) }
        }
    }
    val line = remember { Path() }
    val route = remember(stops, start) { Route(stops, start) }
    val measurer = rememberTextMeasurer()
    val ja = locale.language == "ja"
    val labelStyle = TextStyle(fontFamily = Jakarta, fontWeight = FontWeight.Bold, fontSize = 9.sp, letterSpacing = 0.08.em, color = Wr.Label)
    // The towns near where they went, measured once.
    val names = remember(route, ja) {
        towns.filter { town ->
            val p = project(town.lng, town.lat)
            route.points.any { (it - p).getDistance() < 0.33f }
        }.map { town -> project(town.lng, town.lat) to measurer.measure(if (ja) town.ja else town.en.uppercase(Locale.ROOT), labelStyle) }
    }
    val monthStyle = TextStyle(fontFamily = Jakarta, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, letterSpacing = 0.12.em, color = Color(0xFFFFB37A))
    val monthNames = remember(locale) {
        Month.values().associateWith { m ->
            val text = m.getDisplayName(java.time.format.TextStyle.SHORT, locale).uppercase(locale).removeSuffix(".")
            measurer.measure(text, monthStyle.copy(shadow = androidx.compose.ui.graphics.Shadow(Wr.Ground, Offset(0f, 2f), 12f)))
        }
    }
    Canvas(modifier.clipToBounds()) {
        val t = time()
        val cam = route.camera(t, size.width, size.height)
        fun screen(p: Offset) = Offset(size.width / 2 + (p.x - cam.center.x) * cam.zoom, size.height / 2 + (p.y - cam.center.y) * cam.zoom)

        drawRect(Wr.Ground)
        withTransform({
            translate(size.width / 2 - cam.center.x * cam.zoom, size.height / 2 - cam.center.y * cam.zoom)
            scale(cam.zoom, cam.zoom, pivot = Offset.Zero)
        }) {
            land?.let {
                drawPath(it, Wr.Land)
                drawPath(it, Wr.Shore, style = Stroke(width = 1.dp.toPx() / cam.zoom))
            }
        }

        drawTowns(names, ::screen, progress(t, 150, 600))

        // The line so far, with a soft glow under it.
        val (leg, f) = route.at(t)
        line.reset()
        route.points.firstOrNull()?.let { screen(it) }?.let { line.moveTo(it.x, it.y) }
        for (k in 0 until leg) route.legs[k].forEach { screen(it).let { p -> line.lineTo(p.x, p.y) } }
        val ball = if (route.legs.isEmpty()) route.points[0] else route.legs[leg].let { pts ->
            val upTo = f * (pts.size - 1)
            for (i in 1..upTo.toInt()) screen(pts[i]).let { p -> line.lineTo(p.x, p.y) }
            pts.along(f)
        }
        val tip = screen(ball)
        if (t > route.times.start) {
            line.lineTo(tip.x, tip.y)
            drawPath(line, Wr.Glow.copy(alpha = 0.18f), style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(line, Wr.Glow, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        // Each place pops in as the ball reaches it, with a ring going out.
        route.points.forEachIndexed { i, p ->
            val age = t - route.times.arrivals[i]
            if (age < 0) return@forEachIndexed
            val c = screen(p)
            if (age < 800) {
                val q = progress(age, 0, 800)
                drawCircle(Wr.Glow.copy(alpha = 0.9f * (1 - q)), radius = (2.4f + 8f * q).dp.toPx(), center = c, style = Stroke(1.dp.toPx()))
            }
            val r = if (age < 180) 3.6f * age / 180f else if (age < 320) 3.6f - 1.2f * (age - 180) / 140f else 2.4f
            drawCircle(Wr.Ground, radius = (r + 0.9f).dp.toPx(), center = c)
            drawCircle(Color(0xFFFFD2AE), radius = r.dp.toPx(), center = c)
        }

        // The ball, until the line is drawn.
        val ballAlpha = 1f - progress(t, route.times.drawn, 400)
        if (t >= route.times.start && ballAlpha > 0f) {
            drawCircle(Color.White.copy(alpha = 0.25f * ballAlpha), radius = 7.dp.toPx(), center = tip)
            drawCircle(Color.White.copy(alpha = ballAlpha), radius = 3.4.dp.toPx(), center = tip)
        }

        // The month the ball is in, in the corner; it goes once the whole year shows.
        if (t >= route.times.start) {
            val reached = route.times.arrivals.indexOfLast { it <= t }.coerceAtLeast(0)
            val month = route.months[reached]
            val since = route.times.arrivals[route.months.indexOf(month).coerceAtMost(reached)]
            val alpha = progress(t, since, 260) * (1f - progress(t, route.times.overview, 400))
            if (alpha > 0f) {
                val fill = monthNames.getValue(month)
                drawText(fill, topLeft = Offset(20.dp.toPx(), size.height - 20.dp.toPx() - fill.size.height), alpha = alpha)
            }
        }
    }
}

/** The towns' names, above where they are; one that would overlap a name already there is left out. */
private fun DrawScope.drawTowns(names: List<Pair<Offset, TextLayoutResult>>, screen: (Offset) -> Offset, alpha: Float) {
    if (alpha <= 0f) return
    val taken = mutableListOf<Rect>()
    val gap = 4.dp.toPx()
    for ((p, text) in names) {
        val c = screen(p)
        val box = Rect(Offset(c.x - text.size.width / 2f, c.y - 7.dp.toPx() - text.size.height), androidx.compose.ui.geometry.Size(text.size.width.toFloat(), text.size.height.toFloat()))
        if (box.right < 0 || box.left > size.width || box.bottom < 0 || box.top > size.height) continue
        if (taken.any { it.inflate(gap).overlaps(box) }) continue
        taken += box
        drawCircle(Wr.Label.copy(alpha = 0.7f * alpha), radius = 1.4.dp.toPx(), center = c)
        drawText(text, topLeft = box.topLeft, alpha = alpha)
    }
}


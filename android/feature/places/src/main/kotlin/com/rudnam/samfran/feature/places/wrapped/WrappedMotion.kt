package com.rudnam.samfran.feature.places.wrapped

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rudnam.samfran.core.designsystem.theme.Jakarta
import com.rudnam.samfran.core.model.PlaceCategory
import kotlin.math.roundToInt

/*
 * How the recap moves. Every page is drawn from one clock, the milliseconds
 * since it opened ([Time]): holding the screen stops the clock, going back
 * starts it again from 0, and with animations off the page is drawn as it
 * ends. Each animation plays once.
 */

/** Milliseconds since the page opened; read while drawing, so only what moves is drawn again. */
internal typealias Time = () -> Long

/** Long after every animation has ended: a page as it ends. */
internal const val THE_END = 600_000L

/** A quick start that settles softly. */
internal val Settle: Easing = CubicBezierEasing(0.2f, 0.85f, 0.25f, 1f)

/** Overshoots a little, then settles: things that pop in. */
internal val Spring: Easing = CubicBezierEasing(0.3f, 1.35f, 0.5f, 1f)

/** Slow at both ends: the map's camera. */
internal val Glide: Easing = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)

/** How far an animation that starts at [at] ms and lasts [dur] has got, 0 to 1 (eased). */
internal fun progress(t: Long, at: Int, dur: Int, easing: Easing = Settle): Float =
    easing.transform(((t - at).toFloat() / dur).coerceIn(0f, 1f))

/** Fades in rising from a little below. */
internal fun Modifier.rise(time: Time, at: Int, dur: Int = 700) = graphicsLayer {
    val p = progress(time(), at, dur)
    alpha = p.coerceIn(0f, 1f)
    translationY = (1f - p) * 22.dp.toPx()
}

/** Pops in, a little too big and then right. */
internal fun Modifier.pop(time: Time, at: Int, rotation: Float = 0f, dur: Int = 650) = graphicsLayer {
    val p = progress(time(), at, dur, Spring)
    alpha = (progress(time(), at, dur / 3, Settle)).coerceIn(0f, 1f)
    val s = 0.55f + 0.45f * p
    scaleX = s
    scaleY = s
    rotationZ = rotation
}

/** Falls in from above, turning, and lands at [rotation]. */
internal fun Modifier.drop(time: Time, at: Int, rotation: Float, dur: Int = 900) = graphicsLayer {
    val p = progress(time(), at, dur, Spring)
    alpha = progress(time(), at, dur / 4, Settle)
    translationY = (1f - p) * -160.dp.toPx()
    rotationZ = rotation + (1f - p) * 20f
    val s = 1f + (1f - p) * 0.2f
    scaleX = s
    scaleY = s
}

/** Grows up from its foot (a bar). */
internal fun Modifier.growUp(time: Time, at: Int, dur: Int = 900) = graphicsLayer {
    transformOrigin = TransformOrigin(0.5f, 1f)
    scaleY = progress(time(), at, dur, Spring).coerceAtLeast(0f)
}

/** Grows down from its top (a line). */
internal fun Modifier.growDown(time: Time, at: Int, dur: Int = 700) = graphicsLayer {
    transformOrigin = TransformOrigin(0.5f, 0f)
    scaleY = progress(time(), at, dur)
}

/** Grows right from its start. */
internal fun Modifier.growRight(time: Time, at: Int, dur: Int = 800) = graphicsLayer {
    transformOrigin = TransformOrigin(0f, 0.5f)
    scaleX = progress(time(), at, dur)
}

/** Slams down from big, like a stamp. */
internal fun Modifier.stamp(time: Time, at: Int, dur: Int = 600) = graphicsLayer {
    val p = progress(time(), at, dur, Spring)
    alpha = progress(time(), at, dur / 3)
    val s = 2.6f - 1.6f * p
    scaleX = s
    scaleY = s
    rotationZ = -14f * (1f - p)
}

/** A slow push in on a photo (Ken Burns), over the whole page. */
internal fun Modifier.pushIn(time: Time, dur: Int = 9000) = graphicsLayer {
    val p = progress(time(), 0, dur, CubicBezierEasing(0f, 0f, 0.58f, 1f))
    val s = 1.22f - 0.22f * p
    scaleX = s
    scaleY = s
    translationY = (1f - p) * 10.dp.toPx()
}

/** A number counting up to [to] from [at]. */
@Composable
internal fun counted(to: Int, time: Time, at: Int, dur: Int = 1600): String =
    (to * progress(time(), at, dur, CubicBezierEasing(0.1f, 0.7f, 0.3f, 1f))).roundToInt().toString()

/** The recap's own colours: warm darks and creams, burnt orange, and a night-blue map. */
internal object Wr {
    val Night = Color(0xFF17120F)
    val Cream = Color(0xFFFDF6EE)
    val Paper = Color(0xFFFBF3E9)
    val Ink = Color(0xFF241F1C)
    val Orange = Color(0xFFB9520C)
    val Glow = Color(0xFFFF8A3D)
    val Peach = Color(0xFFFF9A52)
    val Rust = Color(0xFFA3480B)
    val Sand = Color(0xFFD8CBBE)
    val Dust = Color(0xFF6B5E52)
    val Ground = Color(0xFF1B1530)
    val Land = Color(0xFF2A2347)
    val Shore = Color(0xFF3E3566)
    val Lilac = Color(0xFFBDB3D6)
    val Label = Color(0xFF9F95BF)
    val Honey = Color(0xFFFFF0C7)
    val Gold = Color(0xFFF2A31B)
    val Umber = Color(0xFF835500)
    val Red = Color(0xFFE0402F)
    val Blush = Color(0xFFFFD9D3)
}

/** A category's colour in the recap: brighter than the list's, to sit on dark and cream. */
internal val PlaceCategory.recapColor: Color
    get() = when (this) {
        PlaceCategory.Nature -> Color(0xFF3E9B62)
        PlaceCategory.Eat -> Color(0xFFE0402F)
        PlaceCategory.Culture -> Color(0xFF7C5CD6)
        PlaceCategory.Fun -> Color(0xFFF2A31B)
        PlaceCategory.Relax -> Color(0xFF2E8FB5)
        PlaceCategory.Shopping -> Color(0xFFD9719B)
        PlaceCategory.Other -> Color(0xFF9AA4B2)
    }

/** Big display type: tight, extra bold, numbers lined up. */
internal fun display(size: TextUnit, color: Color, tracking: Float = -0.03f) = TextStyle(
    fontFamily = Jakarta,
    fontWeight = FontWeight.ExtraBold,
    fontSize = size,
    lineHeight = size * 1.02f,
    letterSpacing = tracking.em,
    color = color,
    fontFeatureSettings = "tnum",
)

internal fun body(size: TextUnit, color: Color, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Jakarta,
    fontWeight = weight,
    fontSize = size,
    lineHeight = size * 1.45f,
    color = color,
    fontFeatureSettings = "tnum",
)

/** The small spaced capitals over a page's heading. */
internal fun kicker(color: Color) = TextStyle(
    fontFamily = Jakarta,
    fontWeight = FontWeight.ExtraBold,
    fontSize = 12.sp,
    letterSpacing = 0.14.em,
    color = color,
)

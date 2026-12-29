package com.rudnam.samfran.core.designsystem.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntSize

/**
 * Shared motion tokens for SamFran, following Material 3 Expressive's
 * spatial vs. effects split:
 *
 * - **Spatial** springs drive position, scale, and size with a subtle organic
 *   bounce (never sluggish, never sloppy).
 * - **Effects** springs drive color and opacity with zero overshoot so fading
 *   or recoloring never flickers past its target.
 *
 * Predictable durations are provided for Navigation Compose tween curves,
 * where exits run ~25–30% faster than entrances.
 */
object SamFranMotion {
    const val FastMs = 140
    const val BaseMs = 220
    const val ExitMs = 150

    /** Crisp spatial spring for press feedback, toggles, pills, and chevrons. */
    fun <T> spatialFast(): SpringSpec<T> = spring(
        dampingRatio = 0.78f,
        stiffness = 1200f,
    )

    /** Balanced spatial spring for expands, screen slides, photo zoom, and dismiss settle. */
    fun <T> spatialDefault(): SpringSpec<T> = spring(
        dampingRatio = 0.85f,
        stiffness = 500f,
    )

    /** Quick critically-damped spring for small color/alpha shifts (zero overshoot). */
    fun <T> effectsFast(): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1600f,
    )

    /** Balanced critically-damped spring for scrims and larger fades (zero overshoot). */
    fun <T> effectsDefault(): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 700f,
    )

    /** Standard enter for collapsible sections and chrome. */
    fun expandIn(expandFrom: Alignment.Vertical = Alignment.Top): EnterTransition =
        expandVertically(animationSpec = spatialDefault<IntSize>(), expandFrom = expandFrom) +
            fadeIn(animationSpec = effectsDefault<Float>())

    /** Standard asymmetrical exit for collapsible sections and chrome. */
    fun shrinkOut(shrinkTowards: Alignment.Vertical = Alignment.Top): ExitTransition =
        shrinkVertically(animationSpec = spatialFast<IntSize>(), shrinkTowards = shrinkTowards) +
            fadeOut(animationSpec = effectsFast<Float>())
}

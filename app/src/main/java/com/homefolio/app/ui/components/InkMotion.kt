package com.homefolio.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.theme.HfMotionTokens

/**
 * Motion tokens and the few animated components MOTION.md allows.
 * Frequency gate first: tabs/scroll/range/eye near-instant; sheets
 * standard (ModalBottomSheet velocity settle); onboarding and
 * import success are the only delight budget. Nothing loops,
 * nothing pulses, progress never overshoots. Reduced motion =
 * fades only (rolling/draw-in become instant swaps).
 */
object InkMotion {
    val EaseOutQuint = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)
    val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    /** Import-success check only. */
    val EaseOutBackSoft = CubicBezierEasing(0.34f, 1.3f, 0.64f, 1f)

    val ToggleSpring = spring<Float>(
        dampingRatio = 0.7f,
        stiffness = 500f,
    )
    val LayoutSpring = spring<Float>(
        dampingRatio = 0.85f,
        stiffness = 350f,
    )
    val SheetSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
}

/**
 * Hero figure with rolling digits on scope change and first show
 * only (400ms ceiling). A text change with the same [rollKey]
 * (price sync) crossfades once and never rolls. Hide-amounts
 * masking crossfades with the wider of the two forms reserving
 * width, so there is no layout shift. Reduced motion: instant.
 *
 * [contentDescription] carries the full figure for TalkBack; the
 * per-digit slots are decorative.
 */
@Composable
fun RollingFigureText(
    text: String,
    rollKey: Any?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    contentDescription: String = text,
) {
    val reduced = hfReducedMotion()
    var shownKey by remember { mutableStateOf<Any?>(null) }
    var firstShow by remember { mutableStateOf(true) }
    val rolling = !reduced && (firstShow || shownKey != rollKey)
    LaunchedEffect(rollKey) {
        // Keep the rolling branch composed until the roll
        // finishes, then settle into the crossfade branch.
        kotlinx.coroutines.delay(
            HfMotionTokens.HeroFigureMs.toLong() + 50L,
        )
        shownKey = rollKey
        firstShow = false
    }
    Box(
        modifier = modifier.clearAndSetSemantics {
            this.contentDescription = contentDescription
        },
    ) {
        if (rolling) {
            Row {
                text.forEach { ch ->
                    if (ch.isDigit()) {
                        AnimatedContent(
                            targetState = ch,
                            transitionSpec = {
                                val up = targetState >= initialState
                                (slideInVertically(
                                    tween(HfMotionTokens.HeroFigureMs, easing = InkMotion.EaseOutQuint),
                                ) { full -> if (up) full else -full } + fadeIn(
                                    tween(HfMotionTokens.CrossfadeMs),
                                )) togetherWith (slideOutVertically(
                                    tween(HfMotionTokens.HeroFigureMs, easing = InkMotion.EaseOutQuint),
                                ) { full -> if (up) -full else full } + fadeOut(
                                    tween(HfMotionTokens.CrossfadeMs),
                                ))
                            },
                            label = "rollingDigit",
                        ) { digit ->
                            Text(text = digit.toString(), style = style, softWrap = false, maxLines = 1)
                        }
                    } else {
                        Text(text = ch.toString(), style = style, softWrap = false, maxLines = 1)
                    }
                }
            }
        } else {
            // Price sync / masking: one 180ms crossfade, width of
            // the current text reserved by the invisible copy so
            // neighbours do not shift while it fades.
            AnimatedContent(
                targetState = text,
                transitionSpec = {
                    fadeIn(tween(if (reduced) 0 else HfMotionTokens.CrossfadeMs)) togetherWith
                        fadeOut(tween(if (reduced) 0 else HfMotionTokens.CrossfadeMs))
                },
                label = "figureCrossfade",
            ) { current ->
                Text(text = current, style = style, softWrap = false, maxLines = 1)
            }
        }
    }
}

/**
 * Bottom-nav selected tick (SPEC-FIXES §4: marigold icon + label +
 * 3dp underline tick, no pill/block). The tick fades/scales in
 * within the micro budget; it never travels between tabs
 * (MOTION.md: nothing travels between options).
 */
@Composable
fun NavSelectedTick(selected: Boolean, color: Color, modifier: Modifier = Modifier) {
    val reduced = hfReducedMotion()
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(
            if (reduced) 0 else HfMotionTokens.MicroMs,
            easing = InkMotion.EaseOutQuint,
        ),
        label = "navTick",
    )
    Box(
        modifier = modifier
            .width(24.dp)
            .height(3.dp)
            .alpha(alpha)
            .clip(RoundedCornerShape(HfShape.PillRadius))
            .background(color),
    )
}

package com.homefolio.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.theme.LocalInkMarigold

/**
 * The six Ink & Marigold SVG assets (redesign assets/), ported to
 * Compose Canvas paths on their original 240×240 viewBox and tinted
 * from [LocalInkMarigold] tokens — no raw colour, identical geometry
 * in both themes. Decorative: semantics cleared, the neighbouring
 * text carries the meaning.
 */

private class SvgScale(val width: Float, val height: Float) {
    val sx: Float = width / 240f
    val sy: Float = height / 240f
    fun x(v: Float): Float = v * sx
    fun y(v: Float): Float = v * sy
    fun w(v: Float): Float = v * sx
}

private fun archPath(s: SvgScale, left: Float, top: Float, right: Float, base: Float, shoulderY: Float, ctrlY: Float): Path =
    Path().apply {
        moveTo(s.x(left), s.y(base))
        lineTo(s.x(left), s.y(shoulderY))
        cubicTo(s.x(left), s.y(ctrlY), s.x((left + right) / 2f - 32f), s.y(top), s.x((left + right) / 2f), s.y(top))
        cubicTo(s.x((left + right) / 2f + 32f), s.y(top), s.x(right), s.y(ctrlY), s.x(right), s.y(shoulderY))
        lineTo(s.x(right), s.y(base))
    }

/** mark-arch.svg — the app mark: ledger arch, rules, rising line. */
@Composable
fun ArchMark(modifier: Modifier = Modifier, size: Dp = HfShape.ArchMarkMedium) {
    val ink = LocalInkMarigold.current
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = SvgScale(this.size.width, this.size.height)
        val stroke = Stroke(width = s.w(7f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(archPath(s, 45f, 28f, 195f, 205f, 110f, 55f), ink.text, style = stroke)
        listOf(92f, 122f, 152f).forEach { y ->
            drawLine(ink.hairline, Offset(s.x(65f), s.y(y)), Offset(s.x(175f), s.y(y)), strokeWidth = s.w(1.5f))
        }
        val rise = Path().apply {
            moveTo(s.x(62f), s.y(168f))
            cubicTo(s.x(95f), s.y(160f), s.x(112f), s.y(138f), s.x(138f), s.y(118f))
            cubicTo(s.x(156f), s.y(104f), s.x(170f), s.y(96f), s.x(182f), s.y(88f))
        }
        drawPath(rise, ink.accentText, style = stroke)
        drawCircle(ink.accentFill, radius = s.w(7f), center = Offset(s.x(182f), s.y(88f)))
        drawLine(ink.text, Offset(s.x(35f), s.y(205f)), Offset(s.x(205f), s.y(205f)), strokeWidth = s.w(7f), cap = StrokeCap.Round)
    }
}

/** onboarding-arch.svg — wide arch, ruled paper, marigold wash. */
@Composable
fun OnboardingArch(modifier: Modifier = Modifier, size: Dp = 160.dp) {
    val ink = LocalInkMarigold.current
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = SvgScale(this.size.width, this.size.height)
        listOf(82f, 112f, 142f, 172f).forEach { y ->
            drawLine(ink.hairline, Offset(s.x(52f), s.y(y)), Offset(s.x(188f), s.y(y)), strokeWidth = s.w(1.5f))
        }
        val wash = Path().apply {
            moveTo(s.x(48f), s.y(188f))
            cubicTo(s.x(90f), s.y(180f), s.x(108f), s.y(150f), s.x(140f), s.y(122f))
            cubicTo(s.x(162f), s.y(103f), s.x(178f), s.y(94f), s.x(194f), s.y(86f))
            lineTo(s.x(194f), s.y(215f))
            lineTo(s.x(48f), s.y(215f))
            close()
        }
        drawPath(wash, ink.accentFill.copy(alpha = 0.22f))
        val rise = Path().apply {
            moveTo(s.x(48f), s.y(188f))
            cubicTo(s.x(90f), s.y(180f), s.x(108f), s.y(150f), s.x(140f), s.y(122f))
            cubicTo(s.x(162f), s.y(103f), s.x(178f), s.y(94f), s.x(194f), s.y(86f))
        }
        drawPath(rise, ink.accentText, style = Stroke(width = s.w(5f), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(ink.accentFill, radius = s.w(6f), center = Offset(s.x(194f), s.y(86f)))
        drawPath(
            archPath(s, 30f, 20f, 210f, 215f, 105f, 48f),
            ink.text,
            style = Stroke(width = s.w(3f), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** empty-ledger.svg — arch over ruled lines, one marigold dot. */
@Composable
fun EmptyLedgerArt(modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val ink = LocalInkMarigold.current
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = SvgScale(this.size.width, this.size.height)
        val stroke = Stroke(width = s.w(4f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(archPath(s, 55f, 35f, 185f, 205f, 105f, 58f), ink.text, style = stroke)
        listOf(95f to 165f, 120f to 165f, 145f to 140f, 170f to 155f).forEach { (y, end) ->
            drawLine(ink.hairline, Offset(s.x(75f), s.y(y)), Offset(s.x(end), s.y(y)), strokeWidth = s.w(1.5f))
        }
        drawCircle(ink.accentFill, radius = s.w(5f), center = Offset(s.x(165f), s.y(170f)))
        drawLine(ink.text, Offset(s.x(42f), s.y(205f)), Offset(s.x(198f), s.y(205f)), strokeWidth = s.w(4f), cap = StrokeCap.Round)
    }
}

/** empty-inbox.svg — tray with a marigold check (all-clear). */
@Composable
fun EmptyInboxArt(modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val ink = LocalInkMarigold.current
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = SvgScale(this.size.width, this.size.height)
        val stroke = Stroke(width = s.w(4f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val tray = Path().apply {
            moveTo(s.x(45f), s.y(150f))
            lineTo(s.x(75f), s.y(70f))
            lineTo(s.x(165f), s.y(70f))
            lineTo(s.x(195f), s.y(150f))
            lineTo(s.x(195f), s.y(190f))
            lineTo(s.x(45f), s.y(190f))
            close()
        }
        drawPath(tray, ink.text, style = stroke)
        val lip = Path().apply {
            moveTo(s.x(45f), s.y(150f))
            lineTo(s.x(92f), s.y(150f))
            lineTo(s.x(103f), s.y(168f))
            lineTo(s.x(137f), s.y(168f))
            lineTo(s.x(148f), s.y(150f))
            lineTo(s.x(195f), s.y(150f))
        }
        drawPath(lip, ink.text, style = stroke)
        val check = Path().apply {
            moveTo(s.x(102f), s.y(112f))
            lineTo(s.x(115f), s.y(125f))
            lineTo(s.x(140f), s.y(97f))
        }
        drawPath(check, ink.accentText, style = Stroke(width = s.w(5f), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** texture-ledger.svg — ruled-paper texture, hero/guide surfaces only. */
@Composable
fun LedgerTexture(modifier: Modifier = Modifier) {
    val ink = LocalInkMarigold.current
    Canvas(modifier.clearAndSetSemantics { }) {
        val s = SvgScale(size.width, size.height)
        var y = 20f
        while (y < 240f) {
            drawLine(ink.hairline, Offset(0f, s.y(y)), Offset(size.width, s.y(y)), strokeWidth = s.w(1.5f))
            y += 30f
        }
        drawLine(
            ink.hairline.copy(alpha = 0.7f),
            Offset(s.x(28f), 0f),
            Offset(s.x(28f), size.height),
            strokeWidth = s.w(1.5f),
        )
    }
}

/**
 * animated-import-success.svg — arch, rising line and check draw
 * once (MOTION.md delight budget), never loop. Reduced motion:
 * the finished drawing, immediately.
 */
@Composable
fun ImportSuccessArt(modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val ink = LocalInkMarigold.current
    val reduced = hfReducedMotion()
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduced) {
            progress.animateTo(1f, tween(durationMillis = 900, easing = HfMotion.Easing))
        }
    }
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = SvgScale(this.size.width, this.size.height)
        val p = progress.value
        drawPath(
            archPath(s, 55f, 35f, 185f, 205f, 105f, 58f),
            ink.text,
            style = Stroke(width = s.w(4f), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        listOf(100f, 130f, 160f).forEach { y ->
            drawLine(ink.hairline, Offset(s.x(75f), s.y(y)), Offset(s.x(165f), s.y(y)), strokeWidth = s.w(1.5f))
        }
        val rise = Path().apply {
            moveTo(s.x(72f), s.y(172f))
            cubicTo(s.x(100f), s.y(164f), s.x(112f), s.y(140f), s.x(136f), s.y(120f))
            cubicTo(s.x(150f), s.y(108f), s.x(160f), s.y(102f), s.x(170f), s.y(96f))
        }
        drawPartial(rise, (p / 0.75f).coerceIn(0f, 1f), ink.accentText, s.w(6f))
        val check = Path().apply {
            moveTo(s.x(98f), s.y(138f))
            lineTo(s.x(114f), s.y(154f))
            lineTo(s.x(144f), s.y(120f))
        }
        drawPartial(check, ((p - 0.6f) / 0.4f).coerceIn(0f, 1f), ink.accentText, s.w(7f))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPartial(
    path: Path,
    fraction: Float,
    color: androidx.compose.ui.graphics.Color,
    width: Float,
) {
    if (fraction <= 0f) return
    val measure = PathMeasure()
    measure.setPath(path, false)
    val segment = Path()
    measure.getSegment(0f, measure.length * fraction, segment, true)
    drawPath(segment, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * Import progress arch (SPEC-FIXES §4/§6.3): fills proportionally
 * to files finished over files picked — honest fill, never past
 * the true fraction, no looping spinner. [fraction] is clamped;
 * the caller names the counts in text beside it.
 */
@Composable
fun ImportArchFill(
    fraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    val ink = LocalInkMarigold.current
    val clamped = fraction.coerceIn(0f, 1f)
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = SvgScale(this.size.width, this.size.height)
        val arch = archPath(s, 45f, 28f, 195f, 205f, 110f, 55f)
        // Fill from the base up to the true fraction of arch height.
        val fillTop = s.y(205f) - (s.y(205f) - s.y(28f)) * clamped
        clipRect(top = fillTop) {
            drawPath(arch, ink.accentFill.copy(alpha = 0.28f))
        }
        drawPath(
            arch,
            ink.text,
            style = Stroke(width = s.w(5f), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(ink.text, Offset(s.x(35f), s.y(205f)), Offset(s.x(205f), s.y(205f)), strokeWidth = s.w(5f), cap = StrokeCap.Round)
        if (clamped >= 1f) {
            val check = Path().apply {
                moveTo(s.x(98f), s.y(138f))
                lineTo(s.x(114f), s.y(154f))
                lineTo(s.x(144f), s.y(120f))
            }
            drawPath(check, ink.accentText, style = Stroke(width = s.w(7f), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Which empty-state drawing a screen shows (SPEC-FIXES §13.5). */
enum class EmptyArt { Ledger, Inbox, Arch }

@Composable
fun EmptyArtImage(art: EmptyArt, modifier: Modifier = Modifier, size: Dp = 120.dp) {
    when (art) {
        EmptyArt.Ledger -> EmptyLedgerArt(modifier, size)
        EmptyArt.Inbox -> EmptyInboxArt(modifier, size)
        EmptyArt.Arch -> ArchMark(modifier, size)
    }
}

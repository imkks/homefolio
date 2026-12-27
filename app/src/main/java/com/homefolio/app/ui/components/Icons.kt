package com.homefolio.app.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.unit.dp

/**
 * Homefolio's own icon set: thin-line vectors drawn for the ledger world —
 * the double arch from the app icon, ledger rows, statements, a brass key
 * moments. One size (20dp via [HfIcon]), one stroke (1.5 on a 24 grid),
 * round caps and joins, colour taken from the text role beside them.
 * No Material icons, no emoji, no dingbats anywhere in the interface.
 *
 * Other streams: use [HfIcon] with these vectors instead of
 * `Icons.Filled.*`; pass a contentDescription for standalone actions and
 * null when adjacent text already names the action.
 */
object HfIcons {

    /** Double arch over a ledger baseline — the signature mark as an icon. */
    val summary: ImageVector = hfIcon("summary") {
        moveTo(4.5f, 20f)
        verticalLineTo(12f)
        curveTo(4.5f, 7.5f, 7.5f, 4f, 12f, 4f)
        curveTo(16.5f, 4f, 19.5f, 7.5f, 19.5f, 12f)
        verticalLineTo(20f)
        moveTo(8f, 20f)
        verticalLineTo(12.5f)
        curveTo(8f, 9.8f, 9.8f, 7.5f, 12f, 7.5f)
        curveTo(14.2f, 7.5f, 16f, 9.8f, 16f, 12.5f)
        verticalLineTo(20f)
        moveTo(3f, 20f)
        horizontalLineTo(21f)
    }

    /** Stacked ledger leaves. */
    val holdings: ImageVector = hfIcon("holdings") {
        moveTo(12f, 4f)
        lineTo(20f, 8f)
        lineTo(12f, 12f)
        lineTo(4f, 8f)
        close()
        moveTo(4f, 12.5f)
        lineTo(12f, 16.5f)
        lineTo(20f, 12.5f)
        moveTo(4f, 16.5f)
        lineTo(12f, 20.5f)
        lineTo(20f, 16.5f)
    }

    /** Statement tray. */
    val inbox: ImageVector = hfIcon("inbox") {
        moveTo(5f, 4.5f)
        horizontalLineTo(19f)
        lineTo(20.5f, 13f)
        verticalLineTo(18f)
        curveTo(20.5f, 19.1f, 19.6f, 20f, 18.5f, 20f)
        horizontalLineTo(5.5f)
        curveTo(4.4f, 20f, 3.5f, 19.1f, 3.5f, 18f)
        verticalLineTo(13f)
        close()
        moveTo(3.5f, 13f)
        horizontalLineTo(9f)
        lineTo(10.5f, 15.5f)
        horizontalLineTo(13.5f)
        lineTo(15f, 13f)
        horizontalLineTo(20.5f)
    }

    /** Three quiet dots. */
    val more: ImageVector = hfIcon("more") {
        circle(5f, 12f, 1.6f)
        circle(12f, 12f, 1.6f)
        circle(19f, 12f, 1.6f)
    }

    val search: ImageVector = hfIcon("search") {
        circle(11f, 11f, 6.5f)
        moveTo(15.8f, 15.8f)
        lineTo(20.5f, 20.5f)
    }

    val add: ImageVector = hfIcon("add") {
        moveTo(12f, 5f)
        verticalLineTo(19f)
        moveTo(5f, 12f)
        horizontalLineTo(19f)
    }

    val back: ImageVector = hfIcon("back") {
        moveTo(19f, 12f)
        horizontalLineTo(5f)
        moveTo(11f, 6f)
        lineTo(5f, 12f)
        lineTo(11f, 18f)
    }

    val eye: ImageVector = hfIcon("eye") {
        moveTo(2.5f, 12f)
        curveTo(5.5f, 6.5f, 9f, 4.5f, 12f, 4.5f)
        curveTo(15f, 4.5f, 18.5f, 6.5f, 21.5f, 12f)
        curveTo(18.5f, 17.5f, 15f, 19.5f, 12f, 19.5f)
        curveTo(9f, 19.5f, 5.5f, 17.5f, 2.5f, 12f)
        close()
        circle(12f, 12f, 3f)
    }

    val eyeOff: ImageVector = hfIcon("eyeOff") {
        moveTo(2.5f, 12f)
        curveTo(5.5f, 6.5f, 9f, 4.5f, 12f, 4.5f)
        curveTo(15f, 4.5f, 18.5f, 6.5f, 21.5f, 12f)
        curveTo(18.5f, 17.5f, 15f, 19.5f, 12f, 19.5f)
        curveTo(9f, 19.5f, 5.5f, 17.5f, 2.5f, 12f)
        close()
        circle(12f, 12f, 3f)
        moveTo(4f, 20f)
        lineTo(20f, 4f)
    }

    val lock: ImageVector = hfIcon("lock") {
        roundedRect(5.5f, 10.5f, 13f, 9.5f, 2f)
        moveTo(8.5f, 10.5f)
        verticalLineTo(8f)
        curveTo(8.5f, 5.8f, 10.1f, 4.5f, 12f, 4.5f)
        curveTo(13.9f, 4.5f, 15.5f, 5.8f, 15.5f, 8f)
        verticalLineTo(10.5f)
        circle(12f, 15.25f, 1.4f)
    }

    val shield: ImageVector = hfIcon("shield") {
        moveTo(12f, 3.5f)
        lineTo(19f, 6f)
        verticalLineTo(12f)
        curveTo(19f, 16.5f, 16f, 19f, 12f, 20.5f)
        curveTo(8f, 19f, 5f, 16.5f, 5f, 12f)
        verticalLineTo(6f)
        close()
        moveTo(9f, 11.8f)
        lineTo(11.2f, 14f)
        lineTo(15.2f, 9.8f)
    }

    /** Axis and a rising ledger line, end dot implied by the last point. */
    val chart: ImageVector = hfIcon("chart") {
        moveTo(4f, 4f)
        verticalLineTo(20f)
        horizontalLineTo(20f)
        moveTo(7f, 15.5f)
        lineTo(10.5f, 11.5f)
        lineTo(13.5f, 13.8f)
        lineTo(18f, 8f)
    }

    /** A statement page with a folded corner and ledger lines. */
    val doc: ImageVector = hfIcon("doc") {
        moveTo(6f, 3.5f)
        horizontalLineTo(14.5f)
        lineTo(18.5f, 7.5f)
        verticalLineTo(20.5f)
        horizontalLineTo(6f)
        close()
        moveTo(14.5f, 3.5f)
        verticalLineTo(7.5f)
        horizontalLineTo(18.5f)
        moveTo(9f, 12.5f)
        horizontalLineTo(15.5f)
        moveTo(9f, 16.5f)
        horizontalLineTo(15.5f)
    }

    /** Sliders, not a gear: display and privacy are adjustments. */
    val settings: ImageVector = hfIcon("settings") {
        moveTo(4f, 7f)
        horizontalLineTo(6.8f)
        moveTo(11.2f, 7f)
        horizontalLineTo(20f)
        moveTo(4f, 12f)
        horizontalLineTo(13.3f)
        moveTo(17.7f, 12f)
        horizontalLineTo(20f)
        moveTo(4f, 17f)
        horizontalLineTo(5.3f)
        moveTo(9.7f, 17f)
        horizontalLineTo(20f)
        circle(9f, 7f, 2.2f)
        circle(15.5f, 12f, 2.2f)
        circle(7.5f, 17f, 2.2f)
    }

    /** Right-pointing chevron: this row goes somewhere. */
    val chevron: ImageVector = hfIcon("chevron") {
        moveTo(9f, 5f)
        lineTo(16f, 12f)
        lineTo(9f, 19f)
    }

    /** Same mark as [chevron], named for call sites that pair it with [chevronDown]. */
    val chevronRight: ImageVector = chevron

    /** Down-pointing chevron: this row expands in place. */
    val chevronDown: ImageVector = hfIcon("chevronDown") {
        moveTo(5f, 9f)
        lineTo(12f, 16f)
        lineTo(19f, 9f)
    }

    /** Quiet warning: an arch-topped marker with a dot, never a filled triangle. */
    val alert: ImageVector = hfIcon("alert") {
        moveTo(12f, 4f)
        lineTo(20.5f, 19f)
        horizontalLineTo(3.5f)
        close()
        moveTo(12f, 10f)
        verticalLineTo(14.5f)
        circle(12f, 17.2f, 0.9f)
    }

    val check: ImageVector = hfIcon("check") {
        moveTo(4.5f, 12.5f)
        lineTo(9.5f, 17.5f)
        lineTo(19.5f, 7f)
    }

    val x: ImageVector = hfIcon("x") {
        moveTo(6f, 6f)
        lineTo(18f, 18f)
        moveTo(18f, 6f)
        lineTo(6f, 18f)
    }

    val refresh: ImageVector = hfIcon("refresh") {
        moveTo(19.5f, 12f)
        curveTo(19.5f, 16.1f, 16.1f, 19.5f, 12f, 19.5f)
        curveTo(7.9f, 19.5f, 4.5f, 16.1f, 4.5f, 12f)
        curveTo(4.5f, 7.9f, 7.9f, 4.5f, 12f, 4.5f)
        curveTo(14.6f, 4.5f, 16.9f, 5.8f, 18.4f, 7.8f)
        moveTo(18.8f, 3.8f)
        verticalLineTo(8.2f)
        horizontalLineTo(14.4f)
    }

    val download: ImageVector = hfIcon("download") {
        moveTo(12f, 4f)
        verticalLineTo(15f)
        moveTo(7f, 10.5f)
        lineTo(12f, 15.5f)
        lineTo(17f, 10.5f)
        moveTo(4.5f, 16.5f)
        verticalLineTo(18.5f)
        curveTo(4.5f, 19.6f, 5.4f, 20.5f, 6.5f, 20.5f)
        horizontalLineTo(17.5f)
        curveTo(18.6f, 20.5f, 19.5f, 19.6f, 19.5f, 18.5f)
        verticalLineTo(16.5f)
    }

    val share: ImageVector = hfIcon("share") {
        moveTo(12f, 15.5f)
        verticalLineTo(4.5f)
        moveTo(7f, 9f)
        lineTo(12f, 4f)
        lineTo(17f, 9f)
        moveTo(4.5f, 13f)
        verticalLineTo(18.5f)
        curveTo(4.5f, 19.6f, 5.4f, 20.5f, 6.5f, 20.5f)
        horizontalLineTo(17.5f)
        curveTo(18.6f, 20.5f, 19.5f, 19.6f, 19.5f, 18.5f)
        verticalLineTo(13f)
    }

    val trash: ImageVector = hfIcon("trash") {
        moveTo(4.5f, 6.5f)
        horizontalLineTo(19.5f)
        moveTo(9.5f, 6.5f)
        verticalLineTo(4.8f)
        curveTo(9.5f, 4.1f, 10.1f, 3.5f, 10.8f, 3.5f)
        horizontalLineTo(13.2f)
        curveTo(13.9f, 3.5f, 14.5f, 4.1f, 14.5f, 4.8f)
        verticalLineTo(6.5f)
        moveTo(6f, 6.5f)
        lineTo(7f, 19.2f)
        curveTo(7.1f, 20f, 7.7f, 20.5f, 8.5f, 20.5f)
        horizontalLineTo(15.5f)
        curveTo(16.3f, 20.5f, 16.9f, 20f, 17f, 19.2f)
        lineTo(18f, 6.5f)
        moveTo(10f, 10.5f)
        verticalLineTo(16.5f)
        moveTo(14f, 10.5f)
        verticalLineTo(16.5f)
    }

    val edit: ImageVector = hfIcon("edit") {
        moveTo(14.5f, 5.5f)
        lineTo(18.5f, 9.5f)
        lineTo(8.8f, 19.2f)
        lineTo(4.5f, 20.5f)
        lineTo(5.8f, 16.2f)
        close()
        moveTo(12.8f, 7.2f)
        lineTo(16.8f, 11.2f)
    }
}

/** One icon size everywhere; tint follows the neighbouring text role. */
@Composable
fun HfIcon(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = HfColors.Secondary,
) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        modifier = modifier.size(HfShape.IconSize),
        tint = tint,
    )
}

private fun hfIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathData(block),
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.5f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, true, true, cx + r, cy)
    arcTo(r, r, 0f, true, true, cx - r, cy)
    close()
}

private fun PathBuilder.roundedRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    moveTo(x + r, y)
    horizontalLineTo(x + w - r)
    arcTo(r, r, 0f, false, true, x + w, y + r)
    verticalLineTo(y + h - r)
    arcTo(r, r, 0f, false, true, x + w - r, y + h)
    horizontalLineTo(x + r)
    arcTo(r, r, 0f, false, true, x, y + h - r)
    verticalLineTo(y + r)
    arcTo(r, r, 0f, false, true, x + r, y)
    close()
}

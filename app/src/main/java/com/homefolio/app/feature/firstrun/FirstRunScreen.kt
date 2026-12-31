package com.homefolio.app.feature.firstrun

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.OnboardingArch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.hfEntrance

/**
 * First run (SPEC-FIXES §11/§13.5): arch, headline, trust line,
 * then the four doors in order — statements (primary), manual,
 * sample, restore — open rows, no dead third, one Guide footer
 * link. Import progress is stage text plus cancel; no looping
 * spinner (MOTION.md). First feed enable later runs the
 * codes-only consent dialog (§8.11) at that moment, not here.
 */
@Composable
fun FirstRunScreen(
    onExploreSample: () -> Unit,
    onImportStatement: () -> Unit,
    onStartManually: () -> Unit,
    onRestoreBackup: (() -> Unit)? = null,
    restoreStatus: String? = null,
    importBusy: Boolean = false,
    importProgressStage: String? = null,
    importStatus: String? = null,
    onCancelImport: (() -> Unit)? = null,
    onGuide: (() -> Unit)? = null,
    chavanniDoor: (@Composable () -> Unit)? = null,
) {
    var busy by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(busy) {
        if (busy) {
            kotlinx.coroutines.delay(900)
            busy = false
        }
    }
    val enabled = !busy && !importBusy
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
    ) {
        Column(
            modifier = Modifier.hfEntrance(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OnboardingArch(size = HfShape.ArchMarkLarge * 3)
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                text = "Your family's wealth, kept at home",
                modifier = Modifier.semantics { heading() },
                style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Your amounts and PAN stay on this phone. " +
                    "Price feeds send codes only, never amounts or PAN.",
                style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(HfSpace.Xxl))

        if (importBusy) {
            Text(
                text = importProgressStage ?: "Reading your statement",
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Nothing is added until you review it. " +
                    "You can leave — the review waits in Inbox.",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
            if (onCancelImport != null) {
                Spacer(Modifier.height(HfSpace.Sm))
                QuietAction(text = "Cancel import", onClick = onCancelImport)
            }
            Spacer(Modifier.height(HfSpace.Xl))
        }
        if (!importBusy && importStatus != null) {
            Text(
                text = importStatus,
                style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
            )
            Spacer(Modifier.height(HfSpace.Lg))
        }
        if (restoreStatus != null) {
            Text(
                text = restoreStatus,
                style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
            )
            Spacer(Modifier.height(HfSpace.Lg))
        }

        PrimaryButton(
            text = "Add statements",
            onClick = { busy = true; onImportStatement() },
            enabled = enabled,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = "CAMS, MFCentral, Zerodha and more · read on this phone",
            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(HfSpace.Lg))
        Hairline()
        DoorRow(
            icon = HfIcons.edit,
            title = "Add manually",
            subtitle = "A holding, transaction or balance",
            enabled = enabled,
            onClick = { busy = true; onStartManually() },
        )
        Hairline()
        DoorRow(
            icon = HfIcons.chart,
            title = "Explore sample",
            subtitle = "A made-up family portfolio",
            enabled = enabled,
            onClick = { busy = true; onExploreSample() },
        )
        if (chavanniDoor != null) {
            Hairline()
            chavanniDoor()
        }
        if (onRestoreBackup != null) {
            Hairline()
            DoorRow(
                icon = HfIcons.refresh,
                title = "Restore backup",
                subtitle = "From an encrypted backup file",
                enabled = enabled,
                onClick = { busy = true; onRestoreBackup() },
            )
        }
        Hairline()
        Spacer(Modifier.height(HfSpace.Xl))
        if (onGuide != null) {
            QuietAction(
                text = "How Homefolio works · Guide",
                onClick = onGuide,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

@Composable
private fun DoorRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .then(
                if (enabled) Modifier
                else Modifier.graphicsLayer { alpha = 0.45f },
            )
            .clickable(role = Role.Button, enabled = enabled) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $subtitle"
            }
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HfIcon(icon = icon, contentDescription = null, tint = HfColors.Secondary)
        Spacer(Modifier.width(HfSpace.Lg))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = subtitle,
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HfIcon(
            icon = HfIcons.chevronRight,
            contentDescription = null,
            tint = HfColors.MutedSlate,
        )
    }
}

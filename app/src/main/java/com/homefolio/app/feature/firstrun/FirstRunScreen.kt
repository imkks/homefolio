package com.homefolio.app.feature.firstrun

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIconTile
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.hfEntrance

/**
 * First run: the privacy promise first, then three ways in, each wired to
 * its flow by the shell — sample data, statement import review, or an
 * empty manual portfolio. The hero is the one rich moment; the three
 * doors below it stay quiet, with import as the single champagne action.
 */
@Composable
fun FirstRunScreen(
    onExploreSample: () -> Unit,
    onImportStatement: () -> Unit,
    onStartManually: () -> Unit,
    onRestoreBackup: (() -> Unit)? = null,
    restoreStatus: String? = null,
    /** Statement being read/checked after a pick. */
    importBusy: Boolean = false,
    importProgressStage: String? = null,
    /** Failure/cancel message from the last pick, if any. */
    importStatus: String? = null,
    onCancelImport: (() -> Unit)? = null,
) {
    var busy by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(busy) {
        if (busy) { kotlinx.coroutines.delay(900); busy = false }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Homefolio",
            trailing = {
                // Capped + ellipsised: uncapped, this trailing text
                // is measured first and squeezes the weighted title
                // into a mid-word wrap at 320dp / font scale 1.3.
                Text(
                    text = "Private family ledger",
                    modifier = Modifier.widthIn(max = 128.dp),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            },
        )
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            HeroCard(modifier = Modifier.hfEntrance()) {
                Text(
                    text = "Your family's wealth, kept at home — on this phone",
                    style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    text = "No account. No server. Your PAN, statements and amounts stay on this device.",
                    style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
                FirstRunOption(
                    icon = HfIcons.chart,
                    title = "Explore sample data",
                    subtitle = "A made-up family portfolio, nothing of yours",
                    emphasized = false,
                    enabled = !busy && !importBusy,
                    onClick = { busy = true; onExploreSample() },
                )
                FirstRunOption(
                    icon = HfIcons.doc,
                    title = "Import a statement",
                    subtitle = "CAMS, KFintech, MFCentral, NSDL or CDSL CAS, read on this phone",
                    emphasized = true,
                    enabled = !busy && !importBusy,
                    onClick = { busy = true; onImportStatement() },
                )
                FirstRunOption(
                    icon = HfIcons.edit,
                    title = "Start manually",
                    subtitle = "Add holdings yourself, one at a time",
                    emphasized = false,
                    enabled = !busy && !importBusy,
                    onClick = { busy = true; onStartManually() },
                )
                if (onRestoreBackup != null) {
                    FirstRunOption(
                        icon = HfIcons.refresh,
                        title = "Restore from backup",
                        subtitle = "Open an encrypted .hfbackup file from another phone",
                        emphasized = false,
                        enabled = !busy && !importBusy,
                        onClick = { busy = true; onRestoreBackup() },
                    )
                }
            }
            if (importBusy) {
                // Animated progress + stage + cancel while the
                // statement is read/checked off the main thread:
                // a silent frozen-looking screen read as
                // "import doesn't work" and invited re-taps.
                SectionCard {
                    Text(
                        text = importProgressStage
                            ?: "Reading your statement",
                        style = HfTextStyles.CardTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Md))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(HfSpace.Xs)
                            .clip(RoundedCornerShape(HfShape.PillRadius)),
                        color = HfColors.Champagne,
                        trackColor = HfColors.Hairline,
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    Text(
                        text = "Large statements can take a while. " +
                            "Nothing is added until you review it.",
                        style = HfTextStyles.BodySmall
                            .copy(color = HfColors.Secondary),
                    )
                    if (onCancelImport != null) {
                        Spacer(Modifier.height(HfSpace.Sm))
                        QuietAction(
                            text = "Cancel import",
                            onClick = onCancelImport,
                        )
                    }
                }
            }
            if (!importBusy && importStatus != null) {
                // Parse failure / cancel used to land in state
                // nobody on this screen read: the tap looked
                // like it did nothing.
                Text(
                    text = importStatus,
                    modifier = Modifier.fillMaxWidth(),
                    style = HfTextStyles.BodySmall
                        .copy(color = HfColors.LossRose),
                )
            }
            if (restoreStatus != null) {
                Text(
                    text = restoreStatus,
                    modifier = Modifier.fillMaxWidth(),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
                )
            }

            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HfIcon(
                        icon = HfIcons.shield,
                        contentDescription = null,
                        tint = HfColors.Secondary,
                    )
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = "What leaves this phone",
                        style = HfTextStyles.Label.copy(color = HfColors.Secondary),
                    )
                }
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = "Prices only, when you allow it",
                    style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = "When you allow a price refresh, Homefolio asks mfapi.in for mutual fund prices and Yahoo Finance for share prices. It sends only the fund or share codes being priced — never your amounts, PAN or statements. Every request is logged in Privacy centre.",
                    style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                )
            }

            Text(
                text = "Works fully offline. Save an encrypted backup anytime from Privacy centre.",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HfSpace.Xl),
                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun FirstRunOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    emphasized: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val container = if (emphasized) HfColors.Champagne else HfColors.Raised
    val titleColor = if (emphasized) HfColors.OnChampagne else HfColors.Ivory
    val subtitleColor = if (emphasized) HfColors.OnChampagne else HfColors.Secondary
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .then(
                if (enabled) Modifier
                else Modifier.graphicsLayer { alpha = 0.45f },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $subtitle"
            },
        shape = RoundedCornerShape(HfShape.CardRadius),
        color = container,
        border = if (emphasized) {
            null
        } else {
            BorderStroke(1.dp, HfColors.Outline)
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = HfSpace.Xl, vertical = HfSpace.Lg),
            verticalAlignment = Alignment.Top,
        ) {
            HfIconTile(icon = icon, tint = titleColor, tileColor = if (emphasized) HfColors.Ivory else HfColors.Higher)
            Spacer(Modifier.width(HfSpace.Lg))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = HfTextStyles.CardTitle.copy(color = titleColor),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                // Subtitles wrap, capped at three lines so a card
                // cannot grow unbounded at large font scales.
                Text(
                    text = subtitle,
                    style = HfTextStyles.BodySmall.copy(color = subtitleColor),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            HfIcon(
                icon = HfIcons.chevron,
                contentDescription = null,
                tint = if (emphasized) HfColors.OnChampagne else HfColors.MutedSlate,
            )
        }
    }
}

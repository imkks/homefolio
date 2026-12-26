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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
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
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Homefolio",
            showArchMark = true,
            trailing = {
                Text(
                    text = "Private family ledger",
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
            },
        )
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
        ) {
            HeroCard(modifier = Modifier.hfEntrance()) {
                Text(
                    text = "Your family's wealth, kept at home — on this phone",
                    style = HfTextStyles.ScreenTitle.copy(
                        color = HfColors.Ivory,
                        fontSize = 32.sp,
                        lineHeight = 40.sp,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    text = "No account. No server. Your PAN, statements and amounts stay on this device.",
                    style = HfTextStyles.Body.copy(
                        color = HfColors.Secondary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                    ),
                )
            }

            FirstRunOption(
                icon = HfIcons.chart,
                title = "Explore sample data",
                subtitle = "A made-up family portfolio, nothing of yours",
                emphasized = false,
                modifier = Modifier.hfEntrance(delayMillis = 40),
                onClick = onExploreSample,
            )
            FirstRunOption(
                icon = HfIcons.doc,
                title = "Import a statement",
                subtitle = "CAMS, KFintech, MFCentral, NSDL or CDSL CAS, read on this phone",
                emphasized = true,
                modifier = Modifier.hfEntrance(delayMillis = 80),
                onClick = onImportStatement,
            )
            FirstRunOption(
                icon = HfIcons.edit,
                title = "Start manually",
                subtitle = "Add holdings yourself, one at a time",
                emphasized = false,
                modifier = Modifier.hfEntrance(delayMillis = 120),
                onClick = onStartManually,
            )
            if (onRestoreBackup != null) {
                FirstRunOption(
                    icon = HfIcons.refresh,
                    title = "Restore from backup",
                    subtitle = "Open an encrypted .hfbackup file from another phone",
                    emphasized = false,
                    modifier = Modifier.hfEntrance(delayMillis = 140),
                    onClick = onRestoreBackup,
                )
            }
            if (restoreStatus != null) {
                Text(
                    text = restoreStatus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HfSpace.Xs),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
                )
            }

            SectionCard(modifier = Modifier.hfEntrance(delayMillis = 160)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HfIcon(
                        icon = HfIcons.shield,
                        contentDescription = null,
                        tint = HfColors.Champagne,
                    )
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = "What leaves this phone",
                        style = HfTextStyles.Label.copy(color = HfColors.Secondary),
                    )
                }
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = "Nothing personal, ever",
                    style = HfTextStyles.SectionTitle.copy(
                        color = HfColors.Ivory,
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = "Only public prices from AMFI and NSE, when you allow it. You can see every request.",
                    style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                )
            }

            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Works fully offline. Save an encrypted backup anytime from Settings or Privacy.",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HfSpace.Md),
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
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val container = if (emphasized) HfColors.Champagne else HfColors.Raised
    val titleColor = if (emphasized) HfColors.OnChampagne else HfColors.Ivory
    val subtitleColor = if (emphasized) HfColors.OnChampagne else HfColors.Secondary
    Surface(
        onClick = {
            haptics.performHapticFeedback(
                if (emphasized) {
                    HapticFeedbackType.LongPress
                } else {
                    HapticFeedbackType.TextHandleMove
                }
            )
            onClick()
        },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 80.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $subtitle"
            },
        shape = RoundedCornerShape(HfShape.CardRadius),
        color = container,
        border = if (emphasized) {
            null
        } else {
            BorderStroke(1.dp, HfColors.Hairline)
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = HfSpace.Xl, vertical = HfSpace.Lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Icon sits in a nested 12dp tile: card 16, tile 12, icon 20.
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .background(
                        if (emphasized) {
                            HfColors.OnChampagne.copy(alpha = 0.12f)
                        } else {
                            HfColors.Higher
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                HfIcon(icon = icon, contentDescription = null, tint = titleColor)
            }
            Spacer(Modifier.width(HfSpace.Lg))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = HfTextStyles.CardTitle.copy(
                        color = titleColor,
                        fontSize = 17.sp,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                // Subtitles wrap in full; never ellipsised like the Stitch mock.
                Text(
                    text = subtitle,
                    style = HfTextStyles.BodySmall.copy(color = subtitleColor),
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

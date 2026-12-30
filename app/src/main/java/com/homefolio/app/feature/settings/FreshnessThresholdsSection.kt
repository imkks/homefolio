package com.homefolio.app.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homefolio.app.feature.healthdepth.FreshnessThresholds
import com.homefolio.app.feature.healthdepth.ThresholdCategory
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.hfFieldColors

/**
 * Editable freshness thresholds (Chavanni Settings → Sync &
 * Backups): one row per category with its effective limit,
 * Edit opens a days dialog with No limit and Reset to
 * default. Saving writes the override set in one go; the
 * limits drive Quality statement sources, statement-due
 * items and staleness alerts. Categories with no on-device
 * pipeline (corporate-action announcements, MF portfolio
 * disclosures) have no field — nothing checks them.
 */
@Composable
fun FreshnessThresholdsSection(
    thresholds: FreshnessThresholds,
    onSave: (FreshnessThresholds) -> Unit,
) {
    var editing by remember { mutableStateOf<ThresholdCategory?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    Column {
        SectionTitle("Freshness thresholds")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        ThresholdCategory.entries.forEach { category ->
            val days = thresholds.daysFor(category)
            // No merged semantics: Edit is its own labelled
            // target, TalkBack must not have to guess.
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(vertical = HfSpace.Md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = category.label,
                        style = HfTextStyles.Body
                            .copy(color = HfColors.Ivory),
                    )
                    if (thresholds.isOverridden(category)) {
                        Text(
                            text = "Changed from the default of " +
                                "${category.defaultDays} days",
                            style = HfTextStyles.Caption
                                .copy(color = HfColors.MutedSlate),
                        )
                    }
                }
                Spacer(Modifier.width(HfSpace.Md))
                Text(
                    text = days?.let { "$it days" } ?: "No limit",
                    style = HfTextStyles.FigureSmall
                        .copy(color = HfColors.Ivory),
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.width(HfSpace.Md))
                Text(
                    text = "Edit",
                    modifier = Modifier
                        .heightIn(min = HfShape.MinTouchTarget)
                        .semantics {
                            contentDescription =
                                "Edit ${category.label} threshold"
                        }
                        .padding(
                            horizontal = HfSpace.Sm,
                            vertical = HfSpace.Md,
                        )
                        .clickable(role = Role.Button) {
                            editing = category
                        },
                    style = HfTextStyles.Label
                        .copy(color = HfColors.Champagne),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Hairline()
        }
        Spacer(Modifier.height(HfSpace.Md))
        BodyText(
            "These limits drive Quality's statement sources, " +
                "statement-due items and staleness alerts. " +
                "Corporate-action announcements and MF portfolio " +
                "disclosures have no limit here: neither pipeline " +
                "runs on this phone yet.",
        )
        message?.let {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = it,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = HfTextStyles.BodySmall
                    .copy(color = HfColors.Secondary),
            )
        }
    }

    editing?.let { category ->
        ThresholdEditDialog(
            category = category,
            currentDays = thresholds.daysFor(category),
            isOverridden = thresholds.isOverridden(category),
            onDismiss = { editing = null },
            onSaveDays = { days ->
                onSave(thresholds.withOverride(category, days))
                editing = null
                message = "Staleness thresholds updated."
            },
            onReset = {
                onSave(thresholds.withoutOverride(category))
                editing = null
                message = "Staleness thresholds updated."
            },
        )
    }
}

@Composable
private fun ThresholdEditDialog(
    category: ThresholdCategory,
    currentDays: Int?,
    isOverridden: Boolean,
    onDismiss: () -> Unit,
    onSaveDays: (Int?) -> Unit,
    onReset: () -> Unit,
) {
    var text by remember(category) {
        mutableStateOf(currentDays?.toString().orEmpty())
    }
    val parsed = text.trim().toIntOrNull()
    val valid = parsed != null && parsed in 1..category.maxDays
    HfDialog(
        onDismissRequest = onDismiss,
        title = category.label,
        confirmText = "Save thresholds",
        confirmEnabled = valid,
        onConfirm = { parsed?.let { onSaveDays(it) } },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            BodyText(
                "Days after which this source counts as due or " +
                    "stale in Quality. Default is " +
                    "${category.defaultDays} days; use 1 to " +
                    "${category.maxDays}.",
            )
            OutlinedTextField(
                value = text,
                onValueChange = { input ->
                    text = input.filter { it.isDigit() }.take(4)
                },
                singleLine = true,
                label = { Text("Days") },
                isError = text.isNotBlank() && !valid,
                supportingText = {
                    if (text.isNotBlank() && !valid) {
                        Text(
                            "Use a whole number from 1 to " +
                                "${category.maxDays}.",
                        )
                    }
                },
                textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory),
                shape = RoundedCornerShape(HfShape.ControlRadius),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                ),
                colors = hfFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            )
            SecondaryButton(
                text = "No limit",
                onClick = { onSaveDays(null) },
            )
            if (isOverridden) {
                SecondaryButton(
                    text = "Reset to default (${category.defaultDays} days)",
                    onClick = onReset,
                )
            }
        }
    }
}

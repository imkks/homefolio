package com.homefolio.app.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.homefolio.app.data.feeds.BulkDownloadController
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionBlock
import com.homefolio.app.ui.components.SwitchRow
import com.homefolio.feeds.BulkArchiveKind
import com.homefolio.feeds.BulkArchives
import com.homefolio.feeds.BulkProgress
import com.homefolio.feeds.FeedSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Bulk downloads section (Settings). Say-more-with-less: two archives,
 * exact size before the opt-in tap, Wi-Fi-only switch, one progress
 * line, freshness per archive. Everything verbose — sources, licence,
 * what is kept/deleted, recognition — lives in the guide
 * (homefolio-guide.html#bulk-downloads).
 *
 * The controller is the single instance owned by
 * HomefolioStateHolder; each source has an off switch here —
 * switching a source off blocks its size check and download
 * until it is switched back on.
 */
@Composable
fun BulkDownloadSection(
    controller: BulkDownloadController,
    modifier: Modifier = Modifier,
) {
    val state by controller.state.collectAsState()
    LaunchedEffect(controller) { controller.refresh() }

    SectionBlock(title = "Bulk downloads", modifier = modifier) {
        BodyText(
            "Same public archive for everyone — nothing about you is " +
                "sent. Only your schemes are kept; the archive is deleted.",
        )
        Spacer(Modifier.height(HfSpace.Md))

        if (!state.consentGranted) {
            BodyText(
                "Price feeds are off. Allow them in Privacy centre first.",
            )
        } else {

        SwitchRow(
            label = "Wi-Fi only",
            checked = state.wifiOnly,
            onCheckedChange = controller::setWifiOnly,
            subtitle = "Never spend mobile data on these downloads",
        )
        Spacer(Modifier.height(HfSpace.Md))

        for (kind in BulkArchiveKind.entries) {
            val release = state.releases[kind]
            val syncState = state.states[kind]
            val busy = state.busyKind == kind
            val explicitlyOff =
                state.sourceToggles[kind.source] == false
            SwitchRow(
                label = kind.displayName,
                checked = state.sourceToggles[kind.source] == true,
                onCheckedChange = { enabled ->
                    controller.setSourceEnabled(kind.source, enabled)
                },
                subtitle = if (explicitlyOff) {
                    "Switched off — no size check or download"
                } else {
                    "Downloads only when you tap Download below"
                },
            )
            KeyValueRow(
                label = kind.displayName,
                value = when {
                    release != null ->
                        BulkArchives.formatBytes(release.asset.sizeBytes)
                    syncState?.assetBytes != null ->
                        "≈ " + BulkArchives.formatBytes(syncState.assetBytes!!)
                    else -> "Size not checked"
                },
                supporting = freshnessLine(syncState?.syncedAt, syncState?.tag),
            )
            Spacer(Modifier.height(HfSpace.Sm))
            if (busy) {
                BulkProgressLine(state.progress)
                Spacer(Modifier.height(HfSpace.Sm))
                SecondaryButton(text = "Cancel", onClick = controller::cancel)
            } else if (explicitlyOff) {
                BodyText(
                    "Switched off. Switch ${kind.displayName} on " +
                        "above to check its size and download it.",
                )
            } else if (release == null) {
                SecondaryButton(
                    text = "Check download size",
                    onClick = controller::checkSizes,
                    enabled = !state.busy,
                )
            } else {
                PrimaryButton(
                    text = "Download ${kind.displayName.lowercase(Locale.ROOT)}",
                    clause = BulkArchives.formatBytes(release.asset.sizeBytes) +
                        " · needs about " +
                        BulkArchives.formatBytes(
                            BulkArchives.requiredFreeBytes(release.asset.sizeBytes),
                        ) + " free while unpacking",
                    onClick = { controller.sync(kind) },
                    enabled = !state.busy,
                )
            }
            Spacer(Modifier.height(HfSpace.Lg))
        }

        val equityOff =
            state.sourceToggles[FeedSource.EQUITY_METADATA] == false
        SwitchRow(
            label = "Sectors & market caps",
            checked =
                state.sourceToggles[FeedSource.EQUITY_METADATA] == true,
            onCheckedChange = { enabled ->
                controller.setSourceEnabled(
                    FeedSource.EQUITY_METADATA, enabled,
                )
            },
            subtitle = if (equityOff) {
                "Switched off — no download"
            } else {
                "Downloads only when you tap Update below"
            },
        )
        KeyValueRow(
            label = "Index constituents",
            value = "Small files",
            supporting = freshnessLine(state.equityMetadataSyncedAt, null),
        )
        Spacer(Modifier.height(HfSpace.Sm))
        if (equityOff && !state.busyEquityMetadata) {
            BodyText(
                "Switched off. Switch Sectors & market caps on " +
                    "above to update them.",
            )
        } else if (state.busyEquityMetadata) {
            BulkProgressLine(state.progress)
            Spacer(Modifier.height(HfSpace.Sm))
            SecondaryButton(text = "Cancel", onClick = controller::cancel)
        } else {
            SecondaryButton(
                text = "Update sectors & market caps",
                onClick = controller::syncEquityMetadata,
                enabled = !state.busy,
            )
        }

        state.message?.let { message ->
            Spacer(Modifier.height(HfSpace.Md))
            BodyText(
                message,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        state.error?.let { error ->
            Spacer(Modifier.height(HfSpace.Md))
            BodyText(
                error,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        }
    }
}

@Composable
private fun BulkProgressLine(progress: BulkProgress?) {
    val (label, fraction) = when (progress) {
        BulkProgress.CheckingRelease, null -> "Checking…" to null
        is BulkProgress.Downloading -> {
            val pct = if (progress.totalBytes > 0) {
                (progress.compressedBytes * 100 / progress.totalBytes)
                    .coerceIn(0, 100)
            } else {
                0
            }
            "Downloading… $pct%" to
                if (progress.totalBytes > 0) {
                    progress.compressedBytes.toFloat() / progress.totalBytes
                } else {
                    null
                }
        }
        is BulkProgress.Extracting ->
            "Keeping your schemes… ${progress.rowsKept} rows" to null
        BulkProgress.Saving -> "Saving…" to null
    }
    Column {
        BodyText(label)
        Spacer(Modifier.height(HfSpace.Xs))
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = HfColors.Primary,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = HfColors.Primary,
            )
        }
    }
}

private fun freshnessLine(syncedAt: Instant?, tag: String?): String =
    if (syncedAt == null) {
        "Never downloaded"
    } else {
        val date = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ROOT)
            .withZone(ZoneId.of("Asia/Kolkata")).format(syncedAt)
        "Updated $date" + (tag?.let { " · $it" } ?: "")
    }

package com.homefolio.app.feature.lookthrough

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.instantText
import com.homefolio.feeds.ConsentState
import java.time.Instant

/**
 * "Sync MF Holdings" pipeline state (Chavanni OverlapRisk
 * callout + `sync-mf-portfolios` job).
 *
 * Homefolio has the look-through engine and disclosure row
 * model (core:feeds Disclosure/LookThrough), but no disclosure
 * source: no FeedSource downloads monthly fund portfolio
 * disclosures, no parser reads AMC portfolio files, and no
 * table stores disclosure rows. A button that pretended to
 * sync would be a placeholder, so the action runs the real
 * prerequisite check in order and reports exactly where the
 * pipeline stops:
 *
 * 1. sample data — sync never runs on sample (Chavanni rule);
 * 2. feed consent — nothing is fetched without it;
 * 3. disclosure source — none is built into this phone yet.
 *
 * The check result is persisted (instant + outcome code) so
 * the callout can show when it was last checked and why it
 * stopped, across visits. When a disclosure source lands,
 * step 3 becomes the download and this file's outcome set
 * grows a success case; the UI contract stays.
 */
object MfDisclosureSync {

    enum class Outcome(val code: String) {
        SAMPLE("sample"),
        NO_CONSENT("no_consent"),
        NO_SOURCE("no_source"),
        ;

        companion object {
            fun fromCode(code: String?): Outcome? =
                entries.firstOrNull { it.code == code }
        }
    }

    data class CheckResult(
        val outcome: Outcome,
        val checkedAt: Instant,
    ) {
        /** Plain-words pipeline state for the callout. */
        val message: String
            get() = when (outcome) {
                Outcome.SAMPLE ->
                    "Not available with sample data. Leave sample " +
                        "data to check your own funds."
                Outcome.NO_CONSENT ->
                    "Price feeds are not allowed on this phone, so " +
                        "nothing can be downloaded. Allow feeds in " +
                        "Privacy centre first — fund disclosures " +
                        "would still need a source (below)."
                Outcome.NO_SOURCE ->
                    "No fund-portfolio disclosure source is built " +
                        "into Homefolio yet: there is no AMC " +
                        "portfolio download, parser or storage on " +
                        "this phone, so there is nothing to sync " +
                        "from. Funds stay uncovered — never " +
                        "estimated — until that pipeline exists."
            }
    }

    /** Run the prerequisite check. No network is touched. */
    fun check(
        isSample: Boolean,
        consentState: ConsentState,
        now: Instant = Instant.now(),
    ): CheckResult = CheckResult(
        outcome = when {
            isSample -> Outcome.SAMPLE
            consentState != ConsentState.GRANTED -> Outcome.NO_CONSENT
            else -> Outcome.NO_SOURCE
        },
        checkedAt = now,
    )
}


/**
 * The callout itself: shown when at least one mutual fund is
 * uncovered for want of a disclosure (Chavanni warning
 * callout + Sync MF Holdings Now). The button runs the
 * pipeline check; the persisted last-check line survives
 * visits. In sample data the button is disabled with the
 * Chavanni caption, exactly like the web job.
 */
@Composable
fun SyncMfHoldingsCallout(
    state: HomefolioStateHolder,
    uncoveredFundCount: Int,
    isSample: Boolean,
) {
    if (uncoveredFundCount <= 0) return
    val lastCheck by state.mfDisclosureCheck.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var result by remember {
        mutableStateOf<MfDisclosureSync.CheckResult?>(null)
    }
    val shown = result ?: lastCheck

    Column {
        SectionTitle("Mutual fund portfolio disclosures not yet synced")
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(
            "$uncoveredFundCount mutual fund " +
                if (uncoveredFundCount == 1) {
                    "scheme has"
                } else {
                    "schemes have"
                } +
                " no monthly underlying stock disclosure yet — so " +
                "their values are listed as uncovered and not " +
                "spread over companies.",
        )
        Spacer(Modifier.height(HfSpace.Md))
        PrimaryButton(
            text = if (checking) {
                "Syncing MF Holdings…"
            } else {
                "Sync MF Holdings Now"
            },
            enabled = !checking && !isSample,
            onClick = {
                checking = true
                result = state.checkMfDisclosureSync()
                checking = false
            },
        )
        if (isSample) {
            Spacer(Modifier.height(HfSpace.Sm))
            BodyText("Not available with sample data.")
        }
        shown?.let { check ->
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = check.message,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = HfTextStyles.BodySmall
                    .copy(color = HfColors.LossRose),
            )
            Spacer(Modifier.height(HfSpace.Xs))
            BodyText(
                "Last checked ${check.checkedAt.instantText()}. " +
                    "Nothing was downloaded.",
            )
        }
    }
}

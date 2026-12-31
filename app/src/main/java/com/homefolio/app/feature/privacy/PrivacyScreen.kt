package com.homefolio.app.feature.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.feature.manual.FormField
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.HfHaptics
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.NavRow
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.SwitchRow
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.instantText
import com.homefolio.app.ui.state.shareText
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedSource
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan

/**
 * Privacy centre, wired to [com.homefolio.app.data.repository.PrivacyRepository]:
 * feed consent + per-source toggles, app-lock policy, the shared
 * hide-amounts state, the real request log (empty until a feed runs),
 * ledger export, and typed-confirmation delete plans that actually run.
 *
 * Unslop direction: plain words, hairline ledger groups instead of card
 * monotony. The one bright moment is the "what left this phone" ledger —
 * usually empty, and that emptiness is the point. Destructive actions are
 * muted-rose text, never filled red.
 */
@Composable
fun PrivacyScreen(state: HomefolioStateHolder) {
    val privacy by state.privacy.collectAsState()
    val data by state.data.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val hideOnOpen by state.hideAmountsOnOpen.collectAsState()
    val hasSavedCasPassword by state.hasSavedCasPassword.collectAsState()
    var fullLogShown by remember { mutableStateOf(false) }
    var exportPreview by remember { mutableStateOf<String?>(null) }
    var deleteRequest by remember { mutableStateOf<DeleteDataPlan?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    // First feed enable runs the codes-only consent dialog
    // (§8.11); the pending switch action runs only on Allow.
    var pendingFeedAction by remember {
        mutableStateOf<(() -> Unit)?>(null)
    }
    val consent = privacy.feedConsent
    fun feedToggle(turningOn: Boolean, action: () -> Unit) {
        if (turningOn &&
            consent.state != ConsentState.GRANTED
        ) {
            pendingFeedAction = action
        } else {
            action()
        }
    }
    val context = LocalContext.current

    val perHoldingLookups = consent.canFetch(FeedSource.MFAPI_HISTORY) &&
        consent.canFetch(FeedSource.YAHOO_CHART)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(title = "Privacy & feeds", onBack = null)
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            Column(modifier = Modifier.hfEntrance()) {
                DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    text = "Your ledger stays on this phone.",
                    modifier = Modifier.semantics { heading() },
                    color = HfColors.Ivory,
                    style = HfTextStyles.ScreenTitle,
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = "Price feeds send codes only, never amounts or PAN. " +
                        "Every request is listed below.",
                    color = HfColors.Secondary,
                    style = HfTextStyles.Body,
                )
            }

            if (statusMessage != null) {
                StatusNote(statusMessage!!)
            }

            Column {
                Row {
                    SectionTitle(
                        "What left this phone",
                        modifier = Modifier
                            .weight(1f)
                            .alignByBaseline(),
                    )
                    if (privacy.requestLog.isNotEmpty()) {
                        Text(
                            text = "${privacy.requestLog.size} logged",
                            modifier = Modifier.alignByBaseline(),
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.MonoCaption,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                if (privacy.requestLog.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Xxl),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        DoubleArchMark(
                            modifier = Modifier.size(HfShape.ArchMarkLarge),
                        )
                        Spacer(Modifier.height(HfSpace.Lg))
                        Text(
                            text = "Nothing has left yet",
                            color = HfColors.Ivory,
                            style = HfTextStyles.SectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = "When price feeds run, every request is written " +
                                "here — what was sent, and what came back.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    val entries = privacy.requestLog.asReversed()
                    val shown = if (fullLogShown) entries else entries.take(3)
                    shown.forEachIndexed { index, entry ->
                        if (index > 0) Hairline()
                        LogRow(
                            source = entry.source.displayName,
                            time = entry.timestamp.instantText(),
                            detail = entry.describe().substringAfter("· sent: "),
                        )
                    }
                    if (entries.size > 3) {
                        Hairline()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(HfShape.ControlRadius))
                                .clickable(role = Role.Button) {
                                    fullLogShown = !fullLogShown
                                }
                                .semantics {
                                    contentDescription = if (fullLogShown) {
                                        "Show fewer requests"
                                    } else {
                                        "See full request log, ${entries.size} requests"
                                    }
                                }
                                .padding(vertical = HfSpace.Md)
                                .heightIn(min = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (fullLogShown) {
                                    "Show less"
                                } else {
                                    "See full log"
                                },
                                modifier = Modifier.weight(1f),
                                color = HfColors.Secondary,
                                style = HfTextStyles.Label,
                            )
                            HfIcon(
                                icon = HfIcons.chevronDown,
                                contentDescription = null,
                                modifier = if (fullLogShown) {
                                    Modifier.rotate(180f)
                                } else {
                                    Modifier
                                },
                                tint = HfColors.Secondary,
                            )
                        }
                    }
                }
                Hairline()
            }

            Column {
                SectionTitle("Price feeds")
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                if (consent.state != ConsentState.GRANTED) {
                    Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                        Text(
                            text = "Price feeds are off until you allow them. " +
                                "Homefolio downloads public files from AMFI, " +
                                "NSE and BSE, and — for per-holding lookups — asks " +
                                "mfapi.in and Yahoo Finance using only scheme " +
                                "codes or share symbols. It also asks mfapi.in " +
                                "for the Nifty 50 benchmark history using one " +
                                "fixed public fund code, the same for every " +
                                "user, nothing about your holdings. No PAN, " +
                                "holdings or amounts are sent.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        Spacer(Modifier.height(HfSpace.Lg))
                        PrimaryButton(
                            text = "Allow price feeds",
                            onClick = {
                                pendingFeedAction = {
                                    state.grantFeedConsent()
                                }
                            },
                        )
                    }
                    Hairline()
                }
                SwitchRow(
                    label = "AMFI mutual fund NAV",
                    subtitle = FeedSource.AMFI_NAV.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.AMFI_NAV),
                    onCheckedChange = { on -> feedToggle(on) { state.setFeedEnabled(FeedSource.AMFI_NAV, on) } },
                )
                Hairline()
                SwitchRow(
                    label = "NSE equity prices",
                    subtitle = FeedSource.NSE_BHAVCOPY.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.NSE_BHAVCOPY),
                    onCheckedChange = { on ->
                        feedToggle(on) {
                            state.setFeedEnabled(FeedSource.NSE_BHAVCOPY, on)
                        }
                    },
                )
                Hairline()
                Hairline()
                SwitchRow(
                    label = "BSE equity prices (only when NSE has no price)",
                    subtitle = FeedSource.BSE_BHAVCOPY.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.BSE_BHAVCOPY),
                    onCheckedChange = { on ->
                        feedToggle(on) {
                            state.setFeedEnabled(FeedSource.BSE_BHAVCOPY, on)
                        }
                    },
                )
                Hairline()
                SwitchRow(
                    label = "NPS scheme NAV (Protean CRA)",
                    subtitle = "Off by default. " +
                        FeedSource.NPS_NAV.identifiersSent
                            .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.NPS_NAV),
                    onCheckedChange = { on ->
                        feedToggle(on) {
                            state.setFeedEnabled(FeedSource.NPS_NAV, on)
                        }
                    },
                )
                Hairline()
                SwitchRow(
                    label = "Nifty 50 benchmark history",
                    subtitle = FeedSource.BENCHMARK_NIFTY50.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.BENCHMARK_NIFTY50),
                    onCheckedChange = { on ->
                        feedToggle(on) {
                            state.setFeedEnabled(FeedSource.BENCHMARK_NIFTY50, on)
                        }
                    },
                )
                Hairline()
                SwitchRow(
                    label = "Per-holding lookups (mfapi.in, Yahoo Finance)",
                    subtitle = "Off keeps requests generic. On sends scheme codes " +
                        "to mfapi.in and share symbols to Yahoo Finance only.",
                    checked = perHoldingLookups,
                    onCheckedChange = { on -> feedToggle(on) { state.setPerHoldingLookups(on) } },
                )
                if (consent.state == ConsentState.GRANTED) {
                    Hairline()
                    val refresh by state.priceRefresh.collectAsState()
                    Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                        SecondaryButton(
                            text = if (refresh.running) {
                                "Refreshing prices"
                            } else {
                                "Refresh prices now"
                            },
                            onClick = { state.refreshPrices() },
                            enabled = !refresh.running,
                        )
                        if (refresh.message != null) {
                            Spacer(Modifier.height(HfSpace.Md))
                            Text(
                                text = refresh.message!!,
                                modifier = Modifier.semantics {
                                    liveRegion = LiveRegionMode.Polite
                                },
                                color = HfColors.Secondary,
                                style = HfTextStyles.Caption,
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Md))
                        Text(
                            text = "Automatic refresh runs about twice a day when " +
                                "connected, using AMFI, NSE and BSE public files; " +
                                "mfapi.in and Yahoo Finance are used only for " +
                                "per-holding lookups.",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.Caption,
                        )
                    }
                    Hairline()
                    DestructiveRow(
                        label = "Revoke feed consent",
                        subtitle = "Price feeds stop. Your ledger stays on this phone",
                        contentDescription = "Revoke price feed consent",
                        onClick = { state.revokeFeedConsent() },
                    )
                }
                Hairline()
            }

            Column {
                SectionTitle("Protection")
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                SwitchRow(
                    label = "App lock",
                    subtitle = if (privacy.appLockPolicy.isEnabled) {
                        "Fingerprint, face or device PIN"
                    } else {
                        "Off — anyone with this phone can open Homefolio"
                    },
                    checked = privacy.appLockPolicy.isEnabled,
                    onCheckedChange = { state.setAppLockEnabled(it) },
                )
                if (privacy.appLockPolicy.isEnabled) {
                    Hairline()
                    Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                        Text(
                            text = "Auto-lock",
                            color = HfColors.Ivory,
                            style = HfTextStyles.CardTitle,
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = "Lock again after Homefolio has been in the " +
                                "background for",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.Caption,
                        )
                        Spacer(Modifier.height(HfSpace.Md))
                        AutoLockSelector(
                            selectedSeconds = privacy.appLockPolicy.autoLockAfter.seconds,
                            onSelect = { state.setAutoLockTimeout(it) },
                        )
                    }
                }
                Hairline()
                SwitchRow(
                    label = "Hide amounts now",
                    subtitle = "Same switch as Summary and Holdings",
                    checked = amountsHidden,
                    onCheckedChange = { state.setAmountsHidden(it) },
                )
                Hairline()
                SwitchRow(
                    label = "Hide amounts on open",
                    subtitle = "Amounts start masked each time you open Homefolio",
                    checked = hideOnOpen,
                    onCheckedChange = { state.setHideAmountsOnOpen(it) },
                )
                Hairline()
                SwitchRow(
                    label = "Hide in recents",
                    subtitle = "Blank Homefolio in the recent-apps list",
                    checked = privacy.appLockPolicy.hideInRecents,
                    onCheckedChange = { state.setHideInRecents(it) },
                )
                Hairline()
            }

            Column {
                SectionTitle("Your data")
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                NavRow(
                    label = "Export ledger (CSV)",
                    subtitle = "${data.events.size} " + if (data.events.size == 1) "transaction, masked identifiers only" else "transactions, masked identifiers only",
                    onClick = { exportPreview = state.ledgerCsv(data) },
                )
                Hairline()
                if (hasSavedCasPassword) {
                    NavRow(
                        label = "Delete remembered statement password",
                        subtitle = "Stored encrypted on this phone. You will be " +
                            "asked again at the next import",
                        onClick = {
                            state.deleteSavedCasPassword()
                            statusMessage = "Remembered statement password deleted."
                        },
                    )
                    Hairline()
                }
                Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                    Text(
                        text = "Statement files",
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = "Homefolio keeps no statement files. Imports read " +
                            "the file you pick and store only the ledger rows, " +
                            "so there is nothing here to delete.",
                        color = HfColors.MutedSlate,
                        style = HfTextStyles.Caption,
                    )
                }
                Hairline()
                if (data.isSample) {
                    // Delete-all acts on the real ledger only and
                    // is never offered against sample data (§8.1).
                    Text(
                        text = "Delete all data is in Privacy after " +
                            "you leave sample data.",
                        modifier = Modifier.padding(vertical = HfSpace.Md),
                        color = HfColors.MutedSlate,
                        style = HfTextStyles.Caption,
                    )
                } else {
                    DestructiveRow(
                        label = "Delete all data",
                        subtitle = "Permanent · type to confirm",
                        contentDescription =
                            "Delete all data. This is permanent.",
                        onClick = {
                            deleteRequest = state.deletePlan(
                                DataCategory.entries.toSet(),
                            )
                        },
                    )
                }
                Hairline()
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = "Deleting is permanent. Save an encrypted " +
                        "backup first if you need a copy — a backup file " +
                        "you already saved cannot be recalled by deleting.",
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                )
            }
        }
    }

    pendingFeedAction?.let { action ->
        HfDialog(
            onDismissRequest = { pendingFeedAction = null },
            title = "Allow price feeds?",
            confirmText = "Allow",
            onConfirm = {
                pendingFeedAction = null
                action()
            },
            dismissText = "Not now",
        ) {
            Text(
                text = "Codes only, never amounts or PAN. " +
                    "Homefolio downloads public price files and, " +
                    "for per-holding lookups, sends only the fund " +
                    "or share code. Every request is logged here.",
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.Secondary,
                ),
            )
        }
    }

    exportPreview?.let { csv ->
        HfDialog(
            onDismissRequest = { exportPreview = null },
            title = "Ledger export (CSV)",
            confirmText = "Share ledger export",
            onConfirm = {
                shareText(context, "Homefolio ledger export", csv)
                exportPreview = null
            },
            dismissText = "Close",
        ) {
            // CSV rows are single tokens per field: wrapping would split
            // amounts and identifiers mid-value, so lines stay whole and
            // scroll sideways instead.
            Text(
                text = csv,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                color = HfColors.Secondary,
                style = HfTextStyles.MonoCaption,
                softWrap = false,
            )
        }
    }

    deleteRequest?.let { plan ->
        DeleteDialog(
            plan = plan,
            onDismiss = { deleteRequest = null },
            onConfirm = { typed ->
                state.executeDelete(plan, typed) { deleted ->
                    deleteRequest = null
                    statusMessage = if (deleted) {
                        if (DataCategory.HOLDINGS_AND_TRANSACTIONS in plan.categories) {
                            "All data deleted from this phone. Summary is empty; " +
                                "you can explore the sample data again any time."
                        } else {
                            "Done. No statement files were kept, so nothing " +
                                "remained to delete."
                        }
                    } else {
                        "Nothing was deleted — the confirmation did not match."
                    }
                }
            },
        )
    }
}

@Composable
private fun DeleteDialog(
    plan: DeleteDataPlan,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val confirmed = plan.isConfirmed(typed)
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Delete everything?",
        confirmText = "Delete everything",
        onConfirm = { if (confirmed) onConfirm(typed) },
        confirmEnabled = confirmed,
        destructive = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            plan.summaryLines().forEach { line ->
                Text(
                    text = line,
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
            }
            FormField(
                value = typed,
                onValueChange = { typed = it },
                label = "Type ${plan.confirmationPhrase} to confirm",
                keyboardType = KeyboardType.Text,
                supportingText = "Deleting is permanent. Save an " +
                    "encrypted backup first (Settings → Backup). " +
                    "The button turns on when DELETE is typed exactly.",
            )
        }
    }
}

// -------------------------------------------------------------------- rows

@Composable
private fun StatusNote(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .background(HfColors.ChampagneTint)
            .border(1.dp, HfColors.Outline, RoundedCornerShape(HfShape.ControlRadius))
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = message
            }
            .padding(HfSpace.Lg),
    ) {
        Text(
            text = message,
            color = HfColors.OnChampagneWash,
            style = HfTextStyles.BodySmall,
        )
    }
}

@Composable
private fun LogRow(source: String, time: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = "$time, $source, sent $detail"
            },
    ) {
        Row {
            Text(
                text = source,
                modifier = Modifier
                    .weight(1f)
                    .alignByBaseline(),
                color = HfColors.Ivory,
                style = HfTextStyles.CardTitle,
                // Longest source name wraps to 3 lines at 320dp/1.3 and
                // pushes the detail down; two lines identify it.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = time,
                modifier = Modifier.alignByBaseline(),
                color = HfColors.MutedSlate,
                style = HfTextStyles.MonoCaption,
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.height(HfSpace.Xs))
        // detail is "<identifiers> · received <bytes> bytes · <outcome>":
        // sent and received get their own lines so a long identifier list
        // never buries the outcome mid-paragraph.
        val sent = detail.substringBefore(" · received ")
        val received = detail.substringAfter(" · received ", "")
        Text(
            text = "Sent: $sent",
            color = HfColors.Secondary,
            style = HfTextStyles.MonoCaption,
        )
        if (received.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = "Received $received",
                color = HfColors.MutedSlate,
                style = HfTextStyles.MonoCaption,
            )
        }
    }
}

@Composable
private fun AutoLockSelector(selectedSeconds: Long, onSelect: (Long) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .border(1.dp, HfColors.Outline, RoundedCornerShape(HfShape.ControlRadius)),
    ) {
        listOf(
            0L to "Now",
            60L to "1 min",
            300L to "5 min",
            900L to "15 min",
        ).forEachIndexed { index, (seconds, label) ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(HfColors.Hairline),
                )
            }
            val selected = selectedSeconds == seconds
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = HfShape.MinTouchTarget)
                    .background(if (selected) HfColors.Higher else Color.Transparent)
                    .then(
                        if (selected) {
                            Modifier.border(1.dp, HfColors.Champagne, RoundedCornerShape(HfShape.ControlRadius))
                        } else {
                            Modifier
                        },
                    )
                    .selectable(selected = selected, role = Role.RadioButton) {
                        onSelect(seconds)
                    }
                    .semantics {
                        contentDescription =
                            "Auto-lock ${if (seconds == 0L) "immediately" else label}" +
                                ""
                    }
                    .padding(horizontal = HfSpace.Xs, vertical = HfSpace.Md),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) HfColors.Champagne else HfColors.Secondary,
                    style = HfTextStyles.Label,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun DestructiveRow(
    label: String,
    subtitle: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(vertical = HfSpace.Md)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.LossRose,
                style = HfTextStyles.CardTitle,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = subtitle,
                color = HfColors.MutedSlate,
                style = HfTextStyles.Caption,
            )
        }
        // Reserve the NavRow chevron slot so the text column ends at the
        // same coordinate as the navigable rows above and below.
        Spacer(Modifier.width(HfSpace.Md))
        Spacer(Modifier.size(HfShape.IconSize))
    }
}

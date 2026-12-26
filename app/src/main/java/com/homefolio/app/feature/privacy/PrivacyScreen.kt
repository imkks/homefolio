package com.homefolio.app.feature.privacy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.feature.backup.BackupSection
import com.homefolio.app.feature.manual.FormField
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HomefolioSwitch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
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
    val context = LocalContext.current

    val consent = privacy.feedConsent
    val perHoldingLookups = consent.canFetch(FeedSource.MFAPI_HISTORY) &&
        consent.canFetch(FeedSource.YAHOO_CHART)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(title = "Privacy centre", onBack = null)
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Column {
                DoubleArchMark(modifier = Modifier.size(width = 36.dp, height = 44.dp))
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Nothing personal leaves this phone",
                    modifier = Modifier.semantics { heading() },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 28.sp,
                    lineHeight = 36.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "No account, no server and no analytics. Price requests " +
                        "are the only thing that can leave, they carry no PAN, " +
                        "holdings or amounts, and every one is listed below.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                )
            }

            if (statusMessage != null) {
                StatusNote(statusMessage!!)
            }

            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("What left this phone", modifier = Modifier.weight(1f))
                    if (privacy.requestLog.isNotEmpty()) {
                        Text(
                            text = "${privacy.requestLog.size} logged",
                            color = HfColors.MutedSlate,
                            style = HfFigureStyles.Mono.copy(fontSize = 12.sp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Hairline()
                if (privacy.requestLog.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        DoubleArchMark(
                            modifier = Modifier.size(width = 44.dp, height = 52.dp),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Nothing has left yet",
                            color = HfColors.Champagne,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 20.sp,
                            lineHeight = 24.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "When price feeds run, every request is written " +
                                "here — what was sent, and what came back.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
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
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clip(RoundedCornerShape(12.dp))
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
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (fullLogShown) {
                                    "Show less"
                                } else {
                                    "See full log"
                                },
                                modifier = Modifier.weight(1f),
                                color = HfColors.Champagne,
                                fontFamily = HfType.Body,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            ChevronIcon(up = fullLogShown)
                        }
                    }
                }
                Hairline()
            }

            Column {
                SectionTitle("Price feeds")
                Spacer(Modifier.height(12.dp))
                Hairline()
                if (consent.state != ConsentState.GRANTED) {
                    Column(modifier = Modifier.padding(vertical = 16.dp)) {
                        Text(
                            text = "Price feeds are off until you allow them. " +
                                "Requests carry no PAN, holdings or amounts — " +
                                "bulk public files, plus scheme codes or symbols " +
                                "only if you turn on per-holding lookups.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        PrimaryButton(
                            text = "Allow price feeds",
                            onClick = { state.grantFeedConsent() },
                        )
                    }
                    Hairline()
                }
                SwitchRow(
                    label = "AMFI mutual fund NAV",
                    subtitle = FeedSource.AMFI_NAV.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.AMFI_NAV),
                    onCheckedChange = { state.setFeedEnabled(FeedSource.AMFI_NAV, it) },
                )
                Hairline()
                SwitchRow(
                    label = "NSE equity prices",
                    subtitle = FeedSource.NSE_BHAVCOPY.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.NSE_BHAVCOPY),
                    onCheckedChange = {
                        state.setFeedEnabled(FeedSource.NSE_BHAVCOPY, it)
                    },
                )
                Hairline()
                SwitchRow(
                    label = "Nifty 50 benchmark history",
                    subtitle = FeedSource.BENCHMARK_NIFTY50.identifiersSent
                        .replaceFirstChar { it.uppercase() },
                    checked = consent.canFetch(FeedSource.BENCHMARK_NIFTY50),
                    onCheckedChange = {
                        state.setFeedEnabled(FeedSource.BENCHMARK_NIFTY50, it)
                    },
                )
                Hairline()
                SwitchRow(
                    label = "Per-holding lookups",
                    subtitle = "Off keeps requests generic. On sends scheme codes " +
                        "and stock symbols only.",
                    checked = perHoldingLookups,
                    onCheckedChange = { state.setPerHoldingLookups(it) },
                )
                if (consent.state == ConsentState.GRANTED) {
                    Hairline()
                    val refresh by state.priceRefresh.collectAsState()
                    Column(modifier = Modifier.padding(vertical = 16.dp)) {
                        SecondaryButton(
                            text = if (refresh.running) {
                                "Refreshing prices…"
                            } else {
                                "Refresh prices now"
                            },
                            onClick = { state.refreshPrices() },
                            enabled = !refresh.running,
                        )
                        if (refresh.message != null) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = refresh.message!!,
                                modifier = Modifier.semantics {
                                    liveRegion = LiveRegionMode.Polite
                                },
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Automatic refresh runs about twice a day when " +
                                "connected. Bulk files only, unless per-holding " +
                                "lookups are on.",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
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
                Spacer(Modifier.height(12.dp))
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
                    Column(modifier = Modifier.padding(vertical = 16.dp)) {
                        Text(
                            text = "Auto-lock",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Lock again after Homefolio has been in the " +
                                "background for",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.height(12.dp))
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

            BackupSection(state)

            Column {
                SectionTitle("Your data")
                Spacer(Modifier.height(12.dp))
                Hairline()
                NavRow(
                    label = "Export ledger (CSV)",
                    subtitle = "${data.events.size} events, masked identifiers only",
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
                NavRow(
                    label = "Delete statement files",
                    subtitle = "Homefolio keeps no statement files. Imports read " +
                        "the file you pick and store only the ledger rows",
                    onClick = {
                        deleteRequest = state.deletePlan(setOf(DataCategory.IMPORTED_FILES))
                    },
                )
                Hairline()
                DestructiveRow(
                    label = "Delete all data",
                    subtitle = "Everything Homefolio stores on this phone. " +
                        "This cannot be undone",
                    contentDescription = "Delete all data. This is permanent.",
                    onClick = {
                        deleteRequest = state.deletePlan(DataCategory.entries.toSet())
                    },
                )
                Hairline()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Deleting is permanent. Save an encrypted " +
                        "backup first if you need a copy — a backup file " +
                        "you already saved cannot be recalled by deleting.",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    exportPreview?.let { csv ->
        AlertDialog(
            onDismissRequest = { exportPreview = null },
            containerColor = HfColors.Raised,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Ledger export (CSV)",
                    modifier = Modifier.semantics { heading() },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = csv,
                        color = HfColors.Secondary,
                        style = HfFigureStyles.Mono.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        shareText(context, "Homefolio ledger export", csv)
                        exportPreview = null
                    },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Share CSV",
                        color = HfColors.Champagne,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { exportPreview = null },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Close",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                    )
                }
            },
        )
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
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HfColors.Raised,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Delete data",
                modifier = Modifier.semantics { heading() },
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 24.sp,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                plan.summaryLines().forEach { line ->
                    Text(
                        text = line,
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
                FormField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = "Type ${plan.confirmationPhrase} to confirm",
                    keyboardType = KeyboardType.Text,
                    supportingText = "Deleting is permanent and cannot be undone. " +
                        "The Delete button turns on when the word matches",
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (confirmed) onConfirm(typed) },
                enabled = confirmed,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    "Delete",
                    color = if (confirmed) HfColors.LossRose else HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    "Cancel",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                )
            }
        },
    )
}

// -------------------------------------------------------------------- rows

@Composable
private fun StatusNote(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = message
            },
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(HfColors.Champagne),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            color = HfColors.Ivory,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun LogRow(source: String, time: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$time, $source, sent $detail"
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = source,
                modifier = Modifier.weight(1f),
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = time,
                color = HfColors.MutedSlate,
                style = HfFigureStyles.Mono.copy(fontSize = 12.sp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Sent: $detail",
            color = HfColors.Secondary,
            style = HfFigureStyles.Mono.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        )
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        HomefolioSwitch(
            checked = checked,
            onCheckedChange = { value ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(value)
            },
            contentDescription = label,
        )
    }
}

@Composable
private fun AutoLockSelector(selectedSeconds: Long, onSelect: (Long) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, HfColors.Hairline, RoundedCornerShape(12.dp)),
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
                        .height(48.dp)
                        .align(Alignment.CenterVertically)
                        .background(HfColors.Hairline),
                )
            }
            val selected = selectedSeconds == seconds
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = HfShape.MinTouchTarget)
                    .background(if (selected) HfColors.Higher else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(seconds)
                    }
                    .semantics {
                        contentDescription =
                            "Auto-lock ${if (seconds == 0L) "immediately" else label}" +
                                if (selected) ", selected" else ""
                    }
                    .padding(horizontal = 4.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) HfColors.Champagne else HfColors.Secondary,
                    style = HfFigureStyles.Sans.copy(
                        fontWeight = if (selected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        },
                        fontSize = 13.sp,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun NavRow(label: String, onClick: () -> Unit, subtitle: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = if (subtitle != null) "$label. $subtitle" else label
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        ChevronRightIcon()
    }
}

@Composable
private fun DestructiveRow(
    label: String,
    subtitle: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = label,
            color = HfColors.LossRose,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

// ------------------------------------------------- local thin-line marks

/** Signature double arch with a champagne lamp dot, drawn locally. */
@Composable
private fun DoubleArchMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        fun arch(inset: Float, color: Color) {
            val path = Path().apply {
                moveTo(inset, size.height - stroke)
                lineTo(inset, size.height * 0.44f)
                quadraticTo(inset, inset, size.width / 2f, inset)
                quadraticTo(size.width - inset, inset, size.width - inset, size.height * 0.44f)
                lineTo(size.width - inset, size.height - stroke)
            }
            drawPath(path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        arch(stroke, HfColors.Champagne)
        arch(size.width * 0.18f, HfColors.Hairline)
        drawCircle(
            color = HfColors.Champagne,
            radius = 3.dp.toPx(),
            center = Offset(size.width / 2f, size.height * 0.60f),
        )
    }
}

@Composable
private fun ChevronRightIcon() {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.5.dp.toPx()
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(size.width * 0.36f, size.height * 0.20f),
            end = Offset(size.width * 0.64f, size.height * 0.50f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(size.width * 0.64f, size.height * 0.50f),
            end = Offset(size.width * 0.36f, size.height * 0.80f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun ChevronIcon(up: Boolean) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.5.dp.toPx()
        val top = if (up) size.height * 0.36f else size.height * 0.64f
        val bottom = if (up) size.height * 0.64f else size.height * 0.36f
        drawLine(
            color = HfColors.Champagne,
            start = Offset(size.width * 0.20f, bottom),
            end = Offset(size.width * 0.50f, top),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = HfColors.Champagne,
            start = Offset(size.width * 0.50f, top),
            end = Offset(size.width * 0.80f, bottom),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

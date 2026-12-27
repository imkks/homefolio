package com.homefolio.app.feature.privacy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.homefolio.app.feature.backup.BackupSection
import com.homefolio.app.feature.manual.FormField
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.HomefolioSwitch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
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
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            Column(modifier = Modifier.hfEntrance()) {
                DoubleArchMark(modifier = Modifier.size(width = 36.dp, height = 44.dp))
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    text = "Nothing personal leaves this phone",
                    modifier = Modifier.semantics { heading() },
                    color = HfColors.Ivory,
                    style = HfTextStyles.ScreenTitle,
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = "No account, no server and no analytics. Price requests " +
                        "are the only thing that can leave, they carry no PAN, " +
                        "holdings or amounts, and every one is listed below.",
                    color = HfColors.Secondary,
                    style = HfTextStyles.Body,
                )
            }

            if (statusMessage != null) {
                StatusNote(statusMessage!!)
            }

            Column(modifier = Modifier.hfEntrance(delayMillis = 40)) {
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
                        )
                    }
                }
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                if (privacy.requestLog.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = HfSpace.Xxl),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        DoubleArchMark(
                            modifier = Modifier.size(width = 44.dp, height = 52.dp),
                        )
                        Spacer(Modifier.height(HfSpace.Lg))
                        Text(
                            text = "Nothing has left yet",
                            color = HfColors.Champagne,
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
                                .heightIn(min = HfShape.MinTouchTarget)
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
                                .padding(vertical = HfSpace.Md),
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
                                style = HfTextStyles.Label.copy(fontWeight = FontWeight.SemiBold),
                            )
                            HfIcon(
                                icon = HfIcons.chevronDown,
                                contentDescription = null,
                                modifier = if (fullLogShown) {
                                    Modifier.rotate(180f)
                                } else {
                                    Modifier
                                },
                                tint = HfColors.Champagne,
                            )
                        }
                    }
                }
                Hairline()
            }

            Column(modifier = Modifier.hfEntrance(delayMillis = 80)) {
                SectionTitle("Price feeds")
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                if (consent.state != ConsentState.GRANTED) {
                    Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                        Text(
                            text = "Price feeds are off until you allow them. " +
                                "Requests carry no PAN, holdings or amounts — " +
                                "bulk public files, plus scheme codes or symbols " +
                                "only if you turn on per-holding lookups.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        Spacer(Modifier.height(HfSpace.Lg))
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
                    Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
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
                                "connected. Bulk files only, unless per-holding " +
                                "lookups are on.",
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

            Column(modifier = Modifier.hfEntrance(delayMillis = 120)) {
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
                            style = HfTextStyles.Body,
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

            Column(modifier = Modifier.hfEntrance(delayMillis = 160)) {
                BackupSection(state)
            }

            Column(modifier = Modifier.hfEntrance(delayMillis = 160)) {
                SectionTitle("Your data")
                Spacer(Modifier.height(HfSpace.Md))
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
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = "Deleting is permanent. Save an encrypted " +
                        "backup first if you need a copy — a backup file " +
                        "you already saved cannot be recalled by deleting.",
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                )
            }
            Spacer(Modifier.height(HfSpace.Sm))
        }
    }

    exportPreview?.let { csv ->
        HfDialog(
            onDismissRequest = { exportPreview = null },
            title = "Ledger export (CSV)",
            confirmText = "Share CSV",
            onConfirm = {
                shareText(context, "Homefolio ledger export", csv)
                exportPreview = null
            },
            dismissText = "Close",
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = csv,
                    color = HfColors.Secondary,
                    style = HfTextStyles.MonoCaption,
                )
            }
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
        title = "Delete data",
        confirmText = "Delete",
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
                supportingText = "Deleting is permanent and cannot be undone. " +
                    "The Delete button turns on when the word matches",
            )
        }
    }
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
                .clip(RoundedCornerShape(HfShape.PillRadius))
                .background(HfColors.Champagne),
        )
        Spacer(Modifier.width(HfSpace.Md))
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            color = HfColors.Ivory,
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
                style = HfTextStyles.Body.copy(fontWeight = FontWeight.SemiBold),
            )
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = time,
                modifier = Modifier.alignByBaseline(),
                color = HfColors.MutedSlate,
                style = HfTextStyles.MonoCaption,
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "Sent: $detail",
            color = HfColors.Secondary,
            style = HfTextStyles.MonoCaption,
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
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                style = HfTextStyles.Body,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Lg))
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
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .border(1.dp, HfColors.Hairline, RoundedCornerShape(HfShape.ControlRadius)),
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
                    .padding(horizontal = HfSpace.Xs, vertical = HfSpace.Md),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) HfColors.Champagne else HfColors.Secondary,
                    style = HfTextStyles.Label.copy(fontWeight = if (selected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        }),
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
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = if (subtitle != null) "$label. $subtitle" else label
            }
            .padding(vertical = HfSpace.Md),
        // Chevron (20dp) centres on the Body title line, not the
        // title+subtitle stack, so it stays put when the subtitle wraps.
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                style = HfTextStyles.Body,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Md))
        HfIcon(
            icon = HfIcons.chevronRight,
            contentDescription = null,
            tint = HfColors.MutedSlate,
        )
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
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(vertical = HfSpace.Md),
    ) {
        Text(
            text = label,
            color = HfColors.LossRose,
            style = HfTextStyles.Body.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = subtitle,
            color = HfColors.MutedSlate,
            style = HfTextStyles.Caption,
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

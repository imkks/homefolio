package com.homefolio.app.feature.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.feature.summary.DialogField
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HomefolioSwitch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SectionCard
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            HeroCard {
                Text(
                    text = "Nothing personal leaves this phone.",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "No account, no server, no analytics. Only public price requests, listed below.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                )
            }

            if (statusMessage != null) {
                SectionCard {
                    Text(
                        text = statusMessage!!,
                        color = HfColors.Ivory,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    )
                }
            }

            SectionTitle("What left this phone")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                if (privacy.requestLog.isEmpty()) {
                    Text(
                        text = "No requests yet. When price feeds run, every request " +
                            "is listed here — what was sent, and what came back.",
                        modifier = Modifier.padding(vertical = 16.dp),
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                } else {
                    val entries = privacy.requestLog.asReversed()
                    val shown = if (fullLogShown) entries else entries.take(3)
                    shown.forEachIndexed { index, entry ->
                        if (index > 0) Hairline()
                        LogRow(
                            "${entry.timestamp.instantText()} · ${entry.source.displayName} · " +
                                entry.describe().substringAfter("· sent: "),
                        )
                    }
                    if (entries.size > 3) {
                        Hairline()
                        Text(
                            text = if (fullLogShown) "Show less" else "See full log",
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { fullLogShown = !fullLogShown }
                                .semantics {
                                    contentDescription = if (fullLogShown) {
                                        "Show fewer requests"
                                    } else {
                                        "See full request log"
                                    }
                                }
                                .padding(vertical = 14.dp),
                            color = HfColors.Champagne,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            SectionTitle("Price feeds")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                if (consent.state != ConsentState.GRANTED) {
                    Column(modifier = Modifier.padding(vertical = 14.dp)) {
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
                        Spacer(Modifier.height(14.dp))
                        PrimaryButton(
                            text = "Allow price feeds",
                            onClick = { state.grantFeedConsent() },
                        )
                    }
                    Hairline()
                }
                SwitchRow(
                    label = "AMFI mutual fund NAV",
                    subtitle = FeedSource.AMFI_NAV.identifiersSent,
                    checked = consent.canFetch(FeedSource.AMFI_NAV),
                    onCheckedChange = { state.setFeedEnabled(FeedSource.AMFI_NAV, it) },
                )
                Hairline()
                SwitchRow(
                    label = "NSE equity prices",
                    subtitle = FeedSource.NSE_BHAVCOPY.identifiersSent,
                    checked = consent.canFetch(FeedSource.NSE_BHAVCOPY),
                    onCheckedChange = { state.setFeedEnabled(FeedSource.NSE_BHAVCOPY, it) },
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
                    Column(modifier = Modifier.padding(vertical = 14.dp)) {
                        PrimaryButton(
                            text = if (refresh.running) "Refreshing prices…"
                            else "Refresh prices now",
                            onClick = { state.refreshPrices() },
                            enabled = !refresh.running,
                        )
                        if (refresh.message != null) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = refresh.message!!,
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Automatic refresh runs about twice a day when " +
                                "connected. Bulk files only, unless per-holding " +
                                "lookups are on.",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    Hairline()
                    Text(
                        text = "Revoke feed consent",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = HfShape.MinTouchTarget)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { state.revokeFeedConsent() }
                            .semantics {
                                contentDescription = "Revoke price feed consent"
                            }
                            .padding(vertical = 14.dp),
                        color = HfColors.LossRose,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                }
            }

            SectionTitle("Protection")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                SwitchRow(
                    label = "App lock",
                    subtitle = if (privacy.appLockPolicy.isEnabled) {
                        "Fingerprint or PIN"
                    } else {
                        "Off — anyone with this phone can open Homefolio"
                    },
                    checked = privacy.appLockPolicy.isEnabled,
                    onCheckedChange = { state.setAppLockEnabled(it) },
                )
                if (privacy.appLockPolicy.isEnabled) {
                    Hairline()
                    Column(modifier = Modifier.padding(vertical = 12.dp)) {
                        Text(
                            text = "Auto-lock",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Lock again after Homefolio has been in the background for:",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                0L to "Immediately",
                                60L to "1 min",
                                300L to "5 min",
                                900L to "15 min",
                            ).forEach { (seconds, label) ->
                                val selected =
                                    privacy.appLockPolicy.autoLockAfter.seconds == seconds
                                Text(
                                    text = label,
                                    modifier = Modifier
                                        .heightIn(min = HfShape.MinTouchTarget)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (selected) HfColors.Champagne
                                            else HfColors.Higher,
                                        )
                                        .clickable(role = Role.Button) {
                                            state.setAutoLockTimeout(seconds)
                                        }
                                        .semantics {
                                            contentDescription =
                                                "Auto-lock $label" +
                                                    if (selected) ", selected" else ""
                                        }
                                        .padding(horizontal = 12.dp, vertical = 14.dp),
                                    color = if (selected) HfColors.OnChampagne
                                    else HfColors.Secondary,
                                    fontFamily = HfType.Body,
                                    fontWeight = if (selected) FontWeight.SemiBold
                                    else FontWeight.Normal,
                                    fontSize = 13.sp,
                                )
                            }
                        }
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
                    checked = hideOnOpen,
                    onCheckedChange = { state.setHideAmountsOnOpen(it) },
                )
                Hairline()
                SwitchRow(
                    label = "Hide in recents",
                    checked = privacy.appLockPolicy.hideInRecents,
                    onCheckedChange = { state.setHideInRecents(it) },
                )
            }

            SectionTitle("Your data")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                NavRow(
                    label = "Export ledger (CSV)",
                    subtitle = "${data.events.size} events, masked identifiers only",
                    onClick = { exportPreview = state.ledgerCsv(data) },
                )
                Hairline()
                if (hasSavedCasPassword) {
                    NavRow(
                        label = "Delete remembered statement password",
                        subtitle = "Stored encrypted on this phone; you will be asked again next import",
                        onClick = {
                            state.deleteSavedCasPassword()
                            statusMessage = "Remembered statement password deleted."
                        },
                    )
                    Hairline()
                }
                NavRow(
                    label = "Delete statement files",
                    subtitle = "Homefolio keeps no statement files; imports read the file you pick and store only the ledger rows",
                    onClick = {
                        deleteRequest = state.deletePlan(setOf(DataCategory.IMPORTED_FILES))
                    },
                )
                Hairline()
                Text(
                    text = "Delete all data",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) {
                            deleteRequest = state.deletePlan(DataCategory.entries.toSet())
                        }
                        .semantics {
                            contentDescription = "Delete all data. This is permanent."
                        }
                        .padding(vertical = 16.dp),
                    color = HfColors.LossRose,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                )
            }

            Text(
                text = "Deleting is permanent. Backup is coming later, so export first if you need a copy.",
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    exportPreview?.let { csv ->
        AlertDialog(
            onDismissRequest = { exportPreview = null },
            containerColor = HfColors.Raised,
            title = {
                Text(
                    text = "Ledger export (CSV)",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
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
                        fontFamily = HfType.Mono,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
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
                    Text("Share CSV", color = HfColors.Champagne)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { exportPreview = null },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text("Close", color = HfColors.Secondary)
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
                            "Done. No statement files were kept, so nothing remained to delete."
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
        title = {
            Text(
                text = "Delete data",
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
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
                Text(
                    text = "Type ${plan.confirmationPhrase} to confirm.",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
                DialogField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = "Confirmation",
                    keyboardType = KeyboardType.Text,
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
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text("Cancel", color = HfColors.Secondary)
            }
        },
    )
}

@Composable
private fun LogRow(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        color = HfColors.Secondary,
        fontFamily = HfType.Mono,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontSize = 15.sp,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        HomefolioSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescription = label,
        )
    }
}

@Composable
private fun NavRow(label: String, onClick: () -> Unit, subtitle: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(10.dp))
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
            )
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Icon(
            imageVector = Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = HfColors.MutedSlate,
            modifier = Modifier.size(24.dp),
        )
    }
}

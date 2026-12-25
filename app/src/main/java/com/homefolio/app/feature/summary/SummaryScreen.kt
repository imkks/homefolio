package com.homefolio.app.feature.summary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LegendDot
import com.homefolio.app.ui.components.LineChart
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.RangeSelector
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.percentText
import com.homefolio.app.ui.state.toLongRupeesOrNull
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Summary, wired to the repository snapshot for the shared Family/PAN
 * scope. Every figure is derived (FIFO projection + valuation + XIRR);
 * unknown values render as "—" and hidden amounts as masked.
 */
@Composable
fun SummaryScreen(
    state: HomefolioStateHolder,
    onReviewIncomplete: () -> Unit,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val loaded by state.loaded.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val privacy by state.privacy.collectAsState()
    val refresh by state.priceRefresh.collectAsState()
    var showConsentDialog by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf("1Y") }
    var showAddHolding by remember { mutableStateOf(false) }

    val scopeName = state.scopeName(data, scope)
    val series = remember(data, scope, range) { state.investedSeries(data, scope, range) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Homefolio",
            showArchMark = true,
            trailing = {
                HideAmountsButton(
                    hidden = amountsHidden,
                    onToggle = { state.toggleAmountsHidden() },
                )
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ScopeChips(
                options = state.scopeOptions(data),
                selectedId = scopeId,
                onSelect = { state.selectScopeId(it) },
            )
            val pricesAsOf = state.pricesAsOf(data)
            val todayIst = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
            val staleDays = pricesAsOf?.let {
                java.time.temporal.ChronoUnit.DAYS.between(it, todayIst)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HfShape.PageMargin),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append(
                            if (pricesAsOf != null) {
                                "Prices as of ${pricesAsOf.dateShortText()}"
                            } else {
                                "Prices as of ${snapshot.asOf.dateShortText()}"
                            },
                        )
                        if (snapshot.isSample) {
                            append(" · Sample data")
                        } else if (staleDays != null && staleDays > 1) {
                            append(" · $staleDays days old")
                        }
                    },
                    modifier = Modifier.weight(1f),
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                )
                Text(
                    text = if (refresh.running) "Refreshing…" else "Refresh",
                    modifier = Modifier
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, enabled = !refresh.running) {
                            if (privacy.feedConsent.state ==
                                com.homefolio.feeds.ConsentState.GRANTED
                            ) {
                                state.refreshPrices()
                            } else {
                                showConsentDialog = true
                            }
                        }
                        .semantics { contentDescription = "Refresh prices" }
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                    color = HfColors.Champagne,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
            if (refresh.message != null && !snapshot.isSample) {
                Text(
                    text = refresh.message!!,
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            if (showConsentDialog) {
                AlertDialog(
                    onDismissRequest = { showConsentDialog = false },
                    containerColor = HfColors.Raised,
                    title = {
                        Text(
                            text = "Allow price feeds?",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    text = {
                        Text(
                            text = "Homefolio downloads bulk public files — AMFI " +
                                "mutual fund NAVs and NSE closing prices. Nothing " +
                                "about you is sent: no PAN, holdings or amounts. " +
                                "Every request is listed in Privacy centre. " +
                                "Per-holding lookups stay off unless you turn " +
                                "them on there.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showConsentDialog = false
                                state.grantConsentAndRefresh()
                            },
                            modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                        ) {
                            Text("Allow and refresh", color = HfColors.Champagne)
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showConsentDialog = false },
                            modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                        ) {
                            Text("Not now", color = HfColors.Secondary)
                        }
                    },
                )
            }

            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (snapshot.holdings.isEmpty()) {
                    SectionCard {
                        SectionTitle(if (loaded) "Nothing here yet" else "Loading your ledger…")
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Add a holding by hand, import a statement from the " +
                                "Inbox, or explore the sample family portfolio. " +
                                "Everything stays on this phone.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        PrimaryButton(
                            text = "Add a holding manually",
                            onClick = { showAddHolding = true },
                        )
                        Spacer(Modifier.height(12.dp))
                        SecondaryButton(
                            text = "Explore sample data",
                            onClick = { state.loadSampleData() },
                        )
                    }
                } else {
                    // Net worth hero with arch top corners and the champagne line.
                    HeroCard {
                        Text(
                            text = "Net worth · $scopeName",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = snapshot.netWorth.moneyText(hidden = amountsHidden),
                            modifier = Modifier.semantics {
                                contentDescription = if (amountsHidden) {
                                    "Net worth hidden"
                                } else {
                                    "Net worth ${snapshot.netWorth.moneyText()}"
                                }
                            },
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 38.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        if (snapshot.dayChangeAmount != null) {
                            DeltaText(
                                amount = snapshot.dayChangeAmount.toLongRupeesOrNull(),
                                percent = snapshot.dayChangePercent
                                    ?.multiply(BigDecimal(100))
                                    ?.toDouble(),
                                suffix = " today",
                                hidden = amountsHidden,
                            )
                        } else {
                            Text(
                                text = "Day change —",
                                color = HfColors.MutedSlate,
                                fontFamily = HfType.Body,
                                fontSize = 15.sp,
                            )
                        }
                        Spacer(Modifier.height(20.dp))
                        LineChart(
                            points = series,
                            contentDescription = "Invested over $range, " +
                                if (amountsHidden) {
                                    "amounts hidden"
                                } else {
                                    "now ${snapshot.invested.moneyText()} invested"
                                },
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Invested over time · prices as of ${snapshot.asOf.dateText()}",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        Hairline()
                        RangeSelector(
                            options = listOf("1M", "6M", "1Y", "All"),
                            selected = range,
                            onSelect = { range = it },
                        )
                    }

                    // Invested / gain / returns, all derived from the ledger.
                    SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                        KeyValueRow(
                            label = "Invested",
                            value = snapshot.invested.moneyText(hidden = amountsHidden),
                        )
                        Hairline()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Gain",
                                modifier = Modifier.weight(1f),
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 15.sp,
                            )
                            Spacer(Modifier.width(16.dp))
                            if (snapshot.gain != null) {
                                DeltaText(
                                    amount = snapshot.gain.toLongRupeesOrNull(),
                                    percent = snapshot.gainPercent?.toDouble(),
                                    hidden = amountsHidden,
                                    fontSize = 16,
                                )
                            } else {
                                Text(
                                    text = "—",
                                    color = HfColors.Ivory,
                                    fontFamily = HfType.Display,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.sp,
                                )
                            }
                        }
                        Hairline()
                        KeyValueRow(
                            label = "Your money (XIRR)",
                            value = snapshot.xirrPercent.percentText(
                                hidden = amountsHidden,
                                suffix = " p.a.",
                            ),
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Holdings",
                            value = buildString {
                                append(snapshot.holdings.size)
                                if (snapshot.incompleteCount > 0) {
                                    append(" · ${snapshot.incompleteCount} incomplete")
                                }
                            },
                            valueSerif = false,
                        )
                    }

                    // Asset mix: segmented bar (ivory, champagne, slate, mauve) + legend.
                    if (snapshot.assetMix.isNotEmpty()) {
                        SectionCard {
                            SectionTitle("Asset mix")
                            Spacer(Modifier.height(18.dp))
                            val segmentColors = listOf(
                                HfColors.SegmentIvory,
                                HfColors.Champagne,
                                HfColors.SegmentSlate,
                                HfColors.SegmentMauve,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .semantics {
                                        contentDescription = "Asset mix: " +
                                            snapshot.assetMix.joinToString(", ") { slice ->
                                                "${slice.label} " +
                                                    "${slice.sharePercent.setScale(0, RoundingMode.HALF_UP)} percent"
                                            }
                                    },
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                snapshot.assetMix.forEachIndexed { index, slice ->
                                    Box(
                                        modifier = Modifier
                                            .weight(slice.sharePercent.toFloat().coerceAtLeast(0.1f))
                                            .height(14.dp)
                                            .background(segmentColors[index % segmentColors.size]),
                                    )
                                }
                            }
                            Spacer(Modifier.height(18.dp))
                            snapshot.assetMix.chunked(2).forEach { pair ->
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    pair.forEach { slice ->
                                        val index = snapshot.assetMix.indexOf(slice)
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            LegendDot(segmentColors[index % segmentColors.size])
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                text = slice.label,
                                                modifier = Modifier.weight(1f),
                                                color = HfColors.Secondary,
                                                fontFamily = HfType.Body,
                                                fontSize = 14.sp,
                                            )
                                            Text(
                                                text = slice.sharePercent
                                                    .percentPointsText(decimals = 0)
                                                    .removePrefix("+"),
                                                color = HfColors.Ivory,
                                                fontFamily = HfType.Body,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.sp,
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // Data-quality note with a Review action into Holdings.
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (snapshot.incompleteCount > 0) {
                                    val reasons = snapshot.holdings
                                        .filter { it.isIncomplete }
                                        .flatMap { it.quality.reasons }
                                        .distinct()
                                        .joinToString(", ") { it.label() }
                                    "Incomplete — ${snapshot.incompleteCount} " +
                                        if (snapshot.incompleteCount == 1) {
                                            "holding needs attention"
                                        } else {
                                            "holdings need attention"
                                        } +
                                        if (reasons.isNotEmpty()) " ($reasons)." else "." +
                                        " Totals exclude unknown values, never count them as ₹0."
                                } else {
                                    "Complete — every holding has a purchase date, cost and price."
                                },
                                modifier = Modifier.weight(1f),
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                            if (snapshot.incompleteCount > 0) {
                                Spacer(Modifier.width(16.dp))
                                Text(
                                    text = "Review",
                                    modifier = Modifier
                                        .heightIn(min = HfShape.MinTouchTarget)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(role = Role.Button) { onReviewIncomplete() }
                                        .semantics {
                                            contentDescription = "Review incomplete holdings"
                                        }
                                        .padding(horizontal = 10.dp, vertical = 14.dp),
                                    color = HfColors.Champagne,
                                    fontFamily = HfType.Body,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showAddHolding) {
        com.homefolio.app.feature.manual.AddHoldingFormDialog(
            state = state,
            data = data,
            onDismiss = { showAddHolding = false },
            onSaved = { showAddHolding = false },
        )
    }
}

/** Shared dialog text field (also used by holding detail). */
@Composable
internal fun DialogField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, color = HfColors.Secondary) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics { contentDescription = label },
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = HfColors.Background,
            unfocusedContainerColor = HfColors.Background,
            focusedBorderColor = HfColors.Champagne,
            unfocusedBorderColor = HfColors.Hairline,
            focusedTextColor = HfColors.Ivory,
            unfocusedTextColor = HfColors.Ivory,
            cursorColor = HfColors.Champagne,
        ),
    )
}

internal fun String.toBigDecimalOrNull(): BigDecimal? =
    trim().replace(",", "").takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }

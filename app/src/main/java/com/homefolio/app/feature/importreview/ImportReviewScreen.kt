package com.homefolio.app.feature.importreview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction

/**
 * Import review, wired to the real ingest pipeline + import repository
 * against sample state: counts come from classification, commit appends
 * New rows to the ledger (Summary/Holdings totals move), undo appends
 * reversals. Decisions (keep one/both, assign holder) live in the state
 * holder, so they survive navigation.
 */
@Composable
fun ImportReviewScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
) {
    val importState by state.importState.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    if (importState.preview == null && importState.phase == ImportPhase.IDLE) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HfColors.Background),
        ) {
            BackHeader(title = "Review import", onBack = onBack)
            Hairline()
            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SectionCard {
                    Text(
                        text = importState.message
                            ?: "Choose a statement from the Inbox to review it here.",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    )
                }
                PrimaryButton(text = "Back to Inbox", onClick = onBack)
            }
        }
        return
    }
    val preview = importState.preview
        ?: com.homefolio.ingest.ImportPreview(source = com.homefolio.ingest.SourceKind.UNKNOWN)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(title = "Review import", onBack = onBack, trailingText = "Step 2 of 2")
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (importState.phase) {
                ImportPhase.COMMITTED -> {
                    val result = importState.commitResult
                    SectionCard {
                        Text(
                            text = "Import committed",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = buildString {
                                val inserted = result?.inserted ?: 0
                                append(
                                    "$inserted transactions were added to your ledger on this phone. ",
                                )
                                if (result != null) {
                                    append(
                                        "${result.duplicatesSkipped} duplicates and " +
                                            "${result.conflictsSkipped} conflicts were skipped. ",
                                    )
                                }
                                append("Summary and Holdings already include them.")
                            },
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                        if (importState.message != null) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = importState.message!!,
                                color = HfColors.MutedSlate,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                    PrimaryButton(text = "Done", onClick = onBack)
                    SecondaryButton(
                        text = if (importState.busy) "Undoing…" else "Undo this import",
                        onClick = { state.undoImport() },
                        enabled = !importState.busy,
                    )
                    return@Column
                }

                ImportPhase.UNDONE -> {
                    SectionCard {
                        Text(
                            text = "Import undone",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = importState.message
                                ?: "Your ledger is back to how it was before this import.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                    }
                    PrimaryButton(
                        text = "Import another statement",
                        onClick = { state.resetImport(); onBack() },
                    )
                    SecondaryButton(text = "Done", onClick = onBack)
                    return@Column
                }

                ImportPhase.PREVIEW, ImportPhase.IDLE -> Unit
            }

            // Source statement.
            SectionCard {
                Text(
                    text = StatementIdentityResolver.sourceLabel(preview.source) +
                        " · Statement",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, HfColors.Hairline, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = preview.fileName ?: "statement.pdf",
                        color = HfColors.Champagne,
                        fontFamily = HfType.Mono,
                        fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = buildString {
                        append("Read on this phone")
                        if (preview.periodStart != null || preview.periodEnd != null) {
                            append(" · ${preview.periodStart.dateText()} to ")
                            append(preview.periodEnd.dateText())
                        }
                        append(" · ${preview.transactions.size} transactions")
                        if (preview.holdings.isNotEmpty()) {
                            append(" · ${preview.holdings.size} holdings")
                        }
                        if (preview.skippedRows > 0) {
                            append(" · ${preview.skippedRows} rows skipped")
                        }
                    },
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }

            // New / duplicate / conflict counts from classification.
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CountCard(
                    modifier = Modifier.weight(1f),
                    symbol = "+",
                    count = preview.newCount,
                    label = "New, will be added",
                    accent = HfColors.Champagne,
                )
                CountCard(
                    modifier = Modifier.weight(1f),
                    symbol = "=",
                    count = preview.duplicateCount,
                    label = "Duplicate, already in your ledger",
                    accent = HfColors.Secondary,
                )
                CountCard(
                    modifier = Modifier.weight(1f),
                    symbol = "!",
                    count = preview.conflictCount,
                    label = "Conflict, need your decision",
                    accent = HfColors.LossRose,
                )
            }

            SectionTitle("Accounts")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                val byHolder = (preview.transactions.map { it.transaction.panMasked } +
                    preview.holdings.map { it.panMasked })
                    .groupingBy { it }.eachCount()
                if (byHolder.isEmpty()) {
                    Text(
                        text = "No holder identified on this statement.",
                        modifier = Modifier.padding(vertical = 16.dp),
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                    )
                }
                byHolder.entries.forEachIndexed { index, (masked, count) ->
                    if (index > 0) Hairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                append(if (masked == null) "Holder not identified " else "Holder ")
                                if (masked != null) {
                                    withStyle(SpanStyle(fontFamily = HfType.Mono, fontSize = 13.sp)) {
                                        append(masked)
                                    }
                                }
                                append(" · $count rows")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .semantics {
                                    contentDescription = "Holder, PAN ending " +
                                        "${masked?.filter { it.isDigit() }?.takeLast(4) ?: "unknown"}, $count rows"
                                },
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }

            if (preview.warnings.isNotEmpty()) {
                SectionTitle("Please check")
                SectionCard {
                    preview.warnings.distinct().take(6).forEachIndexed { index, warning ->
                        if (index > 0) Spacer(Modifier.height(8.dp))
                        Text(
                            text = warning,
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                }
            }

            if (preview.holdings.isNotEmpty()) {
                SectionTitle("Holdings on this statement")
                SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                    preview.holdings.forEachIndexed { index, holding ->
                        if (index > 0) Hairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = holding.instrument.name
                                        ?: holding.instrument.symbol
                                        ?: holding.instrument.isin
                                        ?: "Unknown instrument",
                                    modifier = Modifier.weight(1f),
                                    color = HfColors.Ivory,
                                    fontFamily = HfType.Body,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = holding.currentValue.moneyText(hidden = amountsHidden),
                                    color = HfColors.Ivory,
                                    fontFamily = HfType.Display,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = buildString {
                                    holding.quantity?.let {
                                        append("${it.quantityText()} units")
                                    }
                                    holding.panMasked?.let {
                                        if (isNotEmpty()) append(" · ")
                                        append(it)
                                    }
                                    val hasTransactions = preview.transactions.any {
                                        it.transaction.instrument.identityKey() ==
                                            holding.instrument.identityKey()
                                    }
                                    if (isNotEmpty()) append(" · ")
                                    append(
                                        if (hasTransactions) {
                                            "Covered by transactions above"
                                        } else {
                                            "Will be added as an opening holding"
                                        },
                                    )
                                },
                                color = HfColors.MutedSlate,
                                fontFamily = HfType.Body,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }

            if (preview.transactions.isNotEmpty()) {
            SectionTitle("Transactions")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                preview.transactions.forEachIndexed { index, row ->
                    if (index > 0) Hairline()
                    TransactionRow(row = row, amountsHidden = amountsHidden)
                }
            }
            }

            if (preview.conflictCount > 0) {
                SectionTitle("Needs your decision")
                SectionCard {
                    Text(
                        text = "These rows look like transactions already in your ledger, but some details differ",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = preview.transactions
                            .firstOrNull { it.classification is Classification.Conflict }
                            ?.let { (it.classification as Classification.Conflict).reason }
                            ?: "",
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (importState.keepOne == true) {
                                PrimaryButton(
                                    text = "Keep one",
                                    onClick = { state.setKeepOne(true) },
                                )
                            } else {
                                SecondaryButton(
                                    text = "Keep one",
                                    onClick = { state.setKeepOne(true) },
                                )
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            if (importState.keepOne == false) {
                                PrimaryButton(
                                    text = "Keep both",
                                    onClick = { state.setKeepOne(false) },
                                )
                            } else {
                                SecondaryButton(
                                    text = "Keep both",
                                    onClick = { state.setKeepOne(false) },
                                )
                            }
                        }
                    }
                    if (importState.keepOne != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = when {
                                importState.keepOne == true ->
                                    "Decision saved: each transaction will be counted once."
                                else ->
                                    "Decision saved: both versions will be kept."
                            },
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }

            if (importState.message != null) {
                Text(
                    text = importState.message!!,
                    color = HfColors.LossRose,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }

        if (importState.phase == ImportPhase.PREVIEW) {
            Hairline()
            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Nothing is added until you commit. You can undo this import later.",
                    modifier = Modifier.fillMaxWidth(),
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
                PrimaryButton(
                    text = if (importState.busy) {
                        "Committing…"
                    } else {
                        "Commit ${importState.commitCount} transactions"
                    },
                    onClick = { state.commitImport() },
                    enabled = !importState.busy && importState.commitCount > 0,
                )
                SecondaryButton(
                    text = "Cancel import",
                    onClick = {
                        state.cancelImport()
                        onBack()
                    },
                    enabled = !importState.busy,
                )
            }
        }
    }
}

@Composable
private fun TransactionRow(row: ClassifiedTransaction, amountsHidden: Boolean) {
    val tx = row.transaction
    val status = when (row.classification) {
        Classification.New -> "New"
        is Classification.Duplicate -> "Duplicate — skipped"
        is Classification.Conflict -> "Conflict — needs decision"
    }
    val statusColor = when (row.classification) {
        Classification.New -> HfColors.Champagne
        is Classification.Duplicate -> HfColors.MutedSlate
        is Classification.Conflict -> HfColors.LossRose
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
            .semantics {
                contentDescription = buildString {
                    append("${tx.instrument.name ?: "Transaction"}, $status, ")
                    append("${tx.tradeDate.dateText()}, ")
                    append(
                        if (amountsHidden) {
                            "amount hidden"
                        } else {
                            tx.amount.moneyText()
                        },
                    )
                }
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = tx.instrument.name ?: "Unknown instrument",
                modifier = Modifier.weight(1f),
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = tx.amount.moneyText(hidden = amountsHidden),
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = buildString {
                append(tx.tradeDate.dateText())
                tx.quantity?.let { append(" · ${it.quantityText()} units") }
                tx.panMasked?.let { append(" · $it") }
                append(" · ")
                append(status)
            },
            color = statusColor,
            fontFamily = HfType.Body,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun CountCard(
    symbol: String,
    count: Int,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    SectionCard(
        modifier = modifier,
        contentDescription = "$count transactions: $label",
    ) {
        Text(
            text = "$symbol $count",
            color = accent,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

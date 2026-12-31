package com.homefolio.app.feature.datahealth

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import java.util.UUID

/**
 * Batch instrument questions in Quality (Chavanni DataHealth:
 * question groups always fully shown, per-row toggle answers,
 * bulk set-all, one Save answers with busy/error states).
 * Answers persist through the state holder — tax overrides
 * and instrument asset class — and the questions disappear
 * because the underlying fact is now known, not because
 * they were dismissed.
 */
@Composable
fun InstrumentQuestionsSection(
    state: HomefolioStateHolder,
    taxQuestions: List<InstrumentQuestions.TaxClassQuestion>,
    kindQuestions: List<InstrumentQuestions.KindQuestion>,
) {
    if (taxQuestions.isEmpty() && kindQuestions.isEmpty()) return

    // Not keyed by the question list: a price refresh
    // re-emitting data must not wipe answers being tapped.
    // Stale ids are harmless; save maps over current questions.
    var taxSelections by remember {
        mutableStateOf<Map<UUID, InstrumentQuestions.TaxClassAnswer>>(
            emptyMap(),
        )
    }
    var kindSelections by remember {
        mutableStateOf<Map<UUID, InstrumentQuestions.KindAnswer>>(
            emptyMap(),
        )
    }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    val answered = taxQuestions.count {
        taxSelections.containsKey(it.instrument.id)
    } + kindQuestions.count {
        kindSelections.containsKey(it.instrument.id)
    }

    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
        SectionTitle("Questions only you can answer")
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(
            "These facts cannot be read from a statement. Answer " +
                "what you know and save once; unanswered questions " +
                "stay here and tax keeps using the cautious guess.",
        )

        if (taxQuestions.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                text = "Fund tax class",
                modifier = Modifier.semantics { heading() },
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            ) {
                InstrumentQuestions.TaxClassAnswer.entries.forEach { answer ->
                    HfChip(
                        label = "All ${answer.label.lowercase()}",
                        selected = taxQuestions.isNotEmpty() &&
                            taxQuestions.all {
                                taxSelections[it.instrument.id] == answer
                            },
                        enabled = !saving,
                        onClick = {
                            taxSelections = taxQuestions.associate {
                                it.instrument.id to answer
                            }
                            message = null
                        },
                        contentDescription =
                            "Answer all fund tax class questions: " +
                                answer.label,
                    )
                }
            }
            taxQuestions.forEach { question ->
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                    BodyText(
                        "Is ${question.instrument.name} equity-oriented, " +
                            "specified, or other?",
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = "Currently guessed: " +
                            question.currentGuessNote,
                        style = HfTextStyles.Caption
                            .copy(color = HfColors.MutedSlate),
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement =
                            Arrangement.spacedBy(HfSpace.Sm),
                    ) {
                        InstrumentQuestions.TaxClassAnswer.entries
                            .forEach { answer ->
                                HfChip(
                                    label = answer.label,
                                    selected = taxSelections[
                                        question.instrument.id,
                                    ] == answer,
                                    enabled = !saving,
                                    onClick = {
                                        taxSelections =
                                            if (taxSelections[
                                                    question.instrument.id,
                                                ] == answer
                                            ) {
                                                taxSelections -
                                                    question.instrument.id
                                            } else {
                                                taxSelections + (
                                                    question.instrument.id to
                                                        answer
                                                    )
                                            }
                                        message = null
                                    },
                                    contentDescription =
                                        "${question.instrument.name}: " +
                                            answer.label,
                                )
                            }
                    }
                }
            }
            Hairline()
        }

        if (kindQuestions.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                text = "What kind of holding is it?",
                modifier = Modifier.semantics { heading() },
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            ) {
                InstrumentQuestions.KindAnswer.entries.forEach { answer ->
                    HfChip(
                        label = "All: ${answer.label}",
                        selected = kindQuestions.isNotEmpty() &&
                            kindQuestions.all {
                                kindSelections[it.instrument.id] == answer
                            },
                        enabled = !saving,
                        onClick = {
                            kindSelections = kindQuestions.associate {
                                it.instrument.id to answer
                            }
                            message = null
                        },
                        contentDescription =
                            "Answer all holding-kind questions: " +
                                answer.label,
                    )
                }
            }
            kindQuestions.forEach { question ->
                Spacer(Modifier.height(HfSpace.Md))
                Hairline()
                Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                    BodyText(
                        "Is ${question.instrument.name} a company " +
                            "share, an ETF, or a mutual fund?",
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement =
                            Arrangement.spacedBy(HfSpace.Sm),
                    ) {
                        InstrumentQuestions.KindAnswer.entries
                            .forEach { answer ->
                                HfChip(
                                    label = answer.label,
                                    selected = kindSelections[
                                        question.instrument.id,
                                    ] == answer,
                                    enabled = !saving,
                                    onClick = {
                                        kindSelections =
                                            if (kindSelections[
                                                    question.instrument.id,
                                                ] == answer
                                            ) {
                                                kindSelections -
                                                    question.instrument.id
                                            } else {
                                                kindSelections + (
                                                    question.instrument.id to
                                                        answer
                                                    )
                                            }
                                        message = null
                                    },
                                    contentDescription =
                                        "${question.instrument.name}: " +
                                            answer.label,
                                )
                            }
                    }
                }
            }
            Hairline()
        }

        Spacer(Modifier.height(HfSpace.Lg))
        PrimaryButton(
            text = when {
                saving -> "Saving…"
                answered == 0 -> "Save answers"
                answered == 1 -> "Save 1 answer"
                else -> "Save $answered answers"
            },
            enabled = !saving && answered > 0,
            onClick = {
                saving = true
                message = null
                state.answerInstrumentQuestions(
                    taxAnswers = taxQuestions.mapNotNull { question ->
                        taxSelections[question.instrument.id]?.let {
                            question.instrument to it
                        }
                    }.toMap(),
                    kindAnswers = kindQuestions.mapNotNull { question ->
                        kindSelections[question.instrument.id]?.let {
                            question.instrument to it
                        }
                    }.toMap(),
                ) { success, resultMessage ->
                    saving = false
                    failed = !success
                    message = resultMessage
                    if (success) {
                        taxSelections = emptyMap()
                        kindSelections = emptyMap()
                    }
                }
            },
        )
        message?.let {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = it,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = HfTextStyles.BodySmall.copy(
                    color = if (failed) {
                        HfColors.LossRose
                    } else {
                        HfColors.Secondary
                    },
                ),
            )
        }
    }
}

/**
 * ISIN-link confirm for one "Possible same holding twice"
 * item (Chavanni: Link old ISIN to new → inline Confirm link
 * box → link only on confirm). Linking reverses and recreates
 * the no-ISIN holding's entries under the ISIN instrument;
 * the confirm text says so before anything changes.
 */
@Composable
fun IsinLinkConfirm(
    state: HomefolioStateHolder,
    item: DataHealthItem,
) {
    val sourceId = item.instrumentId ?: return
    val targetId = item.linkInstrumentId ?: return
    val isin = item.linkIsin ?: return
    var confirming by remember(item.id) { mutableStateOf(false) }
    var linking by remember(item.id) { mutableStateOf(false) }
    var message by remember(item.id) { mutableStateOf<String?>(null) }
    var failed by remember(item.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = HfSpace.Md),
    ) {
        if (!confirming) {
            SecondaryButton(
                text = "Link old ISIN to new",
                enabled = !linking,
                onClick = {
                    confirming = true
                    message = null
                },
            )
        } else {
            Column(
                modifier = Modifier.semantics {
                    contentDescription = "Confirm ISIN link"
                },
            ) {
                Text(
                    text = "Confirm link",
                    modifier = Modifier.semantics { heading() },
                    style = HfTextStyles.CardTitle
                        .copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                BodyText(
                    "Link ${item.title} to " +
                        "${item.linkInstrumentName ?: "the ISIN holding"} " +
                        "($isin)? The two will read as one holding. " +
                        "Existing entries stay in history: each is " +
                        "reversed and recreated under the ISIN " +
                        "instrument with the same date, quantity " +
                        "and cost. Nothing is linked unless you " +
                        "confirm.",
                )
                Spacer(Modifier.height(HfSpace.Md))
                PrimaryButton(
                    text = if (linking) "Linking…" else "Confirm link",
                    enabled = !linking,
                    onClick = {
                        linking = true
                        message = null
                        state.linkInstruments(sourceId, targetId) {
                            success, resultMessage ->
                            linking = false
                            failed = !success
                            message = resultMessage
                            if (success) confirming = false
                        }
                    },
                )
                Spacer(Modifier.height(HfSpace.Sm))
                SecondaryButton(
                    text = "Cancel",
                    enabled = !linking,
                    onClick = { confirming = false },
                )
            }
        }
        message?.let {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = it,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = HfTextStyles.BodySmall.copy(
                    color = if (failed) {
                        HfColors.LossRose
                    } else {
                        HfColors.Secondary
                    },
                ),
            )
        }
    }
}

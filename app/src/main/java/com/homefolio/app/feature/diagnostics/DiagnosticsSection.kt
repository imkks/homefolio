package com.homefolio.app.feature.diagnostics

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.homefolio.app.BuildConfig
import com.homefolio.app.CrashLog
import com.homefolio.app.data.backup.ScheduledBackupConfig
import com.homefolio.app.data.backup.ScheduledBackupStore
import com.homefolio.app.data.diagnostics.DiagnosticsFacts
import com.homefolio.app.data.diagnostics.DiagnosticsReport
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.NavRow
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.database.HomefolioDatabase
import com.homefolio.feeds.RequestOutcome
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Diagnostics report (Chavanni `core/diagnostics.py`): preview the
 * exact plain text, then share it only on the user's tap. Counts
 * and states only; the last crash trace is redacted before it is
 * stored and again while the report is built.
 */
@Composable
fun DiagnosticsSection(state: HomefolioStateHolder) {
    val context = LocalContext.current
    val data by state.data.collectAsState()
    val privacy by state.privacy.collectAsState()
    val scheduledStore = remember(context) { ScheduledBackupStore(context) }
    val scheduled by scheduledStore.config.collectAsState(
        initial = ScheduledBackupConfig(),
    )
    var preview by remember { mutableStateOf<String?>(null) }

    Column {
        SectionTitle("Diagnostics")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        NavRow(
            label = "Diagnostics report",
            subtitle = "Counts and states only, for a bug report. " +
                "No names, PANs, holdings or amounts; you preview " +
                "the exact text before sharing.",
            onClick = {
                val summary = privacy.requestLog
                    .groupBy { it.source.displayName }
                    .entries
                    .sortedBy { it.key }
                    .map { (source, entries) ->
                        val ok = entries.count {
                            it.outcome == RequestOutcome.SUCCESS
                        }
                        "$source: $ok ok, ${entries.size - ok} not ok " +
                            "(${entries.size} logged)"
                    }
                preview = DiagnosticsReport.build(
                    DiagnosticsFacts(
                        generatedAtIst = DateTimeFormatter
                            .ofPattern("yyyy-MM-dd HH:mm:ss")
                            .withZone(ZoneId.of("Asia/Kolkata"))
                            .format(Instant.now()),
                        appVersion = "${BuildConfig.VERSION_NAME} " +
                            "(${BuildConfig.VERSION_CODE})",
                        androidVersion = "${Build.VERSION.RELEASE} " +
                            "(API ${Build.VERSION.SDK_INT})",
                        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                        databaseSchemaVersion = HomefolioDatabase.VERSION,
                        dataMode = if (data.isSample) "sample" else "real",
                        peopleCount = data.people.size,
                        accountCount = data.accounts.size,
                        instrumentCount = data.instruments.size,
                        eventCount = data.events.size,
                        priceCount = data.prices.size,
                        feedConsentState = privacy.feedConsent.state.name,
                        requestLogSummary = summary,
                        scheduledBackupStatus = when {
                            scheduled.isConfigured ->
                                "on" + (scheduled.lastSuccessDate
                                    ?.let { ", last copy $it" } ?: "")
                            scheduled.enabled -> "on, folder not set"
                            else -> "off"
                        },
                        lastCrash = CrashLog.peek(context),
                    ),
                )
            },
        )
        Hairline()
    }

    preview?.let { report ->
        HfDialog(
            onDismissRequest = { preview = null },
            title = "Diagnostics report",
            confirmText = "Share diagnostics report",
            onConfirm = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Homefolio diagnostics")
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                context.startActivity(
                    Intent.createChooser(intent, "Share diagnostics report"),
                )
                preview = null
            },
            dismissText = "Close",
        ) {
            Column(modifier = Modifier.padding(vertical = HfSpace.Sm)) {
                BodyText(
                    "This is the exact text that will be shared.",
                )
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = report,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    color = HfColors.Secondary,
                    style = HfTextStyles.MonoCaption,
                    softWrap = true,
                )
            }
        }
    }
}

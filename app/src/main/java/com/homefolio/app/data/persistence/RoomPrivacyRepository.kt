package com.homefolio.app.data.persistence

import com.homefolio.app.data.repository.PrivacyRepository
import com.homefolio.app.data.repository.PrivacyState
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.RequestLogEntity
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.RequestOutcome
import com.homefolio.feeds.RequestPurpose
import com.homefolio.feeds.SentIdentifier
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.AppLockPolicy
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import com.homefolio.privacy.DisclosureBuilder
import com.homefolio.privacy.LockMethod
import com.homefolio.privacy.NetworkDisclosure
import com.homefolio.privacy.SourceDisclosure
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Room-backed [PrivacyRepository]: feed consent + per-source toggles +
 * app-lock policy in the encrypted settings tables, request log in Room,
 * hide-amounts in DataStore (shared with Summary/Holdings). State is
 * restored on restart; mutations write through immediately.
 */
class RoomPrivacyRepository(
    private val db: HomefolioDatabase,
    private val preferences: AppPreferences,
    private val scope: CoroutineScope,
    private val clock: () -> Instant = Instant::now,
    /** Async DB failures surface here (startup error screen), never silently. */
    private val onError: (Throwable) -> Unit = {},
    /** Wired by the app to wipe Room tables / prefs per delete plan. */
    private val onDeleteData: suspend (DeleteDataPlan) -> Unit = {},
) : PrivacyRepository {

    private val mutableState = MutableStateFlow(PrivacyState())
    override val state: StateFlow<PrivacyState> = mutableState.asStateFlow()

    init {
        scope.launch {
            combine(
                db.settingsDao().observe(),
                db.settingsDao().observeFeedToggles(),
                db.requestLogDao().observeRecent(500),
                preferences.prefs,
            ) { settings, toggles, log, prefs ->
                PrivacyState(
                    amountVisibility = if (prefs.amountsHidden) {
                        AmountVisibility.MASKED
                    } else {
                        AmountVisibility.SHOWN
                    },
                    feedConsent = FeedConsent(
                        state = settings?.feedConsentState
                            ?.let { runCatching { ConsentState.valueOf(it) }.getOrNull() }
                            ?: ConsentState.NOT_ASKED,
                        decidedAt = settings?.feedConsentDecidedAt,
                        toggles = toggles.mapNotNull { toggle ->
                            runCatching { FeedSource.valueOf(toggle.source) }.getOrNull()
                                ?.let { it to toggle.enabled }
                        }.toMap(),
                    ),
                    appLockPolicy = AppLockPolicy(
                        method = settings?.appLockMethod
                            ?.let { runCatching { LockMethod.valueOf(it) }.getOrNull() }
                            ?: LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL,
                        autoLockAfter = Duration.ofSeconds(settings?.autoLockSeconds ?: 60),
                        hideInRecents = settings?.hideInRecents ?: true,
                        maskAmountsWhileLocked = settings?.maskAmountsWhileLocked ?: true,
                    ),
                    // DAO is newest-first; PrivacyState contract is newest last.
                    requestLog = log.asReversed().mapNotNull { it.toDomainOrNull() },
                    loaded = true,
                )
            }.distinctUntilChanged()
                .catch { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    // Surface the failure (error screen) instead of
                    // silently masking it as loaded defaults; loaded=true
                    // only so the app-lock gate does not hang forever
                    // behind the error screen.
                    onError(error)
                    mutableState.value = PrivacyState(loaded = true)
                }
                .collect { mutableState.value = it }
        }
    }

    override fun setAmountVisibility(visibility: AmountVisibility) {
        scope.launch {
            preferences.setAmountsHidden(visibility == AmountVisibility.MASKED)
        }
    }

    override fun grantFeedConsent() = updateSettings { settings ->
        settings.copy(
            feedConsentState = ConsentState.GRANTED.name,
            feedConsentDecidedAt = clock(),
        )
    }

    override fun revokeFeedConsent() {
        scope.launch {
            db.settingsDao().clearFeedToggles()
            updateSettingsNow { settings ->
                settings.copy(
                    feedConsentState = ConsentState.DENIED.name,
                    feedConsentDecidedAt = clock(),
                )
            }
        }
    }

    override fun setFeedSourceEnabled(source: FeedSource, enabled: Boolean) {
        scope.launch {
            db.settingsDao().upsertFeedToggle(
                com.homefolio.database.FeedSourceToggleEntity(
                    source = source.name,
                    enabled = enabled,
                    updatedAt = clock(),
                ),
            )
        }
    }

    override fun setAppLockPolicy(policy: AppLockPolicy) = updateSettings { settings ->
        settings.copy(
            appLockMethod = policy.method.name,
            autoLockSeconds = policy.autoLockAfter.seconds,
            hideInRecents = policy.hideInRecents,
            maskAmountsWhileLocked = policy.maskAmountsWhileLocked,
        )
    }

    override fun recordRequest(entry: RequestLogEntry) {
        scope.launch {
            db.requestLogDao().insert(entry.toEntity())
            db.requestLogDao().pruneToNewest(500)
        }
    }

    override fun networkDisclosure(): NetworkDisclosure =
        DisclosureBuilder.build(
            FeedSource.entries.map { source ->
                SourceDisclosure(
                    displayName = source.displayName,
                    host = source.host,
                    whatIsSent = source.identifiersSent,
                    purpose = when (source) {
                        FeedSource.AMFI_NAV -> "daily mutual fund NAVs"
                        FeedSource.MFAPI_HISTORY -> "mutual fund NAV history"
                        FeedSource.NSE_BHAVCOPY -> "daily stock closing prices"
                        FeedSource.YAHOO_CHART -> "fallback stock prices"
                        FeedSource.BENCHMARK_NIFTY50 -> "Nifty 50 benchmark history"
                    },
                    enabledByDefault = source.enabledByDefaultAfterConsent,
                )
            },
        )

    override fun deletePlan(categories: Set<DataCategory>): DeleteDataPlan =
        DeleteDataPlan.planFor(categories)

    override suspend fun executeDelete(
        plan: DeleteDataPlan,
        typedConfirmation: String,
    ): Boolean {
        if (!plan.isConfirmed(typedConfirmation)) return false
        onDeleteData(plan)
        return true
    }

    private fun updateSettings(
        transform: (com.homefolio.database.SettingsEntity) -> com.homefolio.database.SettingsEntity,
    ) {
        scope.launch { updateSettingsNow(transform) }
    }

    private suspend fun updateSettingsNow(
        transform: (com.homefolio.database.SettingsEntity) -> com.homefolio.database.SettingsEntity,
    ) {
        val now = clock()
        val existing = db.settingsDao().get()
            ?: com.homefolio.database.SettingsEntity(createdAt = now, updatedAt = now)
                .also { db.settingsDao().insertIfAbsent(it) }
        db.settingsDao().update(transform(existing).copy(updatedAt = now))
    }

    private fun RequestLogEntry.toEntity(): RequestLogEntity = RequestLogEntity(
        id = UUID.randomUUID(),
        timestamp = timestamp,
        source = source.name,
        purpose = purpose.name,
        identifiersSent = identifiersSent.joinToString(",") { identifier ->
            when (identifier) {
                SentIdentifier.NoneBulk -> RequestLogEntity.IDENTIFIERS_NONE_BULK
                is SentIdentifier.SchemeCode -> "SCHEME:${identifier.code}"
                is SentIdentifier.Symbol -> "SYMBOL:${identifier.symbol}"
            }
        },
        responseBytes = responseBytes,
        outcome = outcome.name,
        httpStatus = httpStatus,
    )

    private fun RequestLogEntity.toDomainOrNull(): RequestLogEntry? = runCatching {
        RequestLogEntry(
            timestamp = timestamp,
            source = FeedSource.valueOf(source),
            purpose = RequestPurpose.valueOf(purpose),
            identifiersSent = identifiersSent.split(",").map { token ->
                when {
                    token == RequestLogEntity.IDENTIFIERS_NONE_BULK -> SentIdentifier.NoneBulk
                    token.startsWith("SCHEME:") ->
                        SentIdentifier.SchemeCode(token.removePrefix("SCHEME:"))
                    token.startsWith("SYMBOL:") ->
                        SentIdentifier.Symbol(token.removePrefix("SYMBOL:"))
                    else -> error("Unknown identifier token")
                }
            },
            responseBytes = responseBytes,
            outcome = RequestOutcome.valueOf(outcome),
            httpStatus = httpStatus,
        )
    }.getOrNull()
}

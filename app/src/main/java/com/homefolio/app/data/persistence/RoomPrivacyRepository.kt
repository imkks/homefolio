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
import com.homefolio.privacy.LockMethod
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
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    /**
     * Serialises every mutation. Settings updates are read-modify-write
     * on the singleton row: without this, concurrent grant-consent /
     * app-lock / ledger-version writes overwrite each other with stale
     * copies (consent or lock policy silently reverting), and a feed
     * toggle launched just before revoke could land after the toggle
     * clear, resurrecting a per-holding lookup on the next grant.
     */
    private val mutationMutex = Mutex()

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
        launchMutation {
            preferences.setAmountsHidden(visibility == AmountVisibility.MASKED)
        }
    }

    override fun grantFeedConsent() {
        launchMutation {
            val now = clock()
            ensureSettingsRow(now)
            db.settingsDao().updateFeedConsent(ConsentState.GRANTED.name, now, now)
        }
    }

    override fun revokeFeedConsent() {
        launchMutation {
            // One transaction: a crash between clearing toggles and
            // recording DENIED must not leave consent GRANTED with
            // default toggles (per-holding lookups back on).
            db.withTransaction {
                val now = clock()
                ensureSettingsRow(now)
                db.settingsDao().clearFeedToggles()
                db.settingsDao().updateFeedConsent(ConsentState.DENIED.name, now, now)
            }
        }
    }

    override fun grantFeedConsentWithToggles(
        toggles: Map<FeedSource, Boolean>,
    ) {
        // One mutation, one transaction: consent and its toggles land
        // together or not at all. Separate grant/toggle launches could
        // be reordered by the dispatcher, briefly (or, on crash,
        // permanently) leaving GRANTED with default-on sources the
        // user never switched on.
        launchMutation {
            db.withTransaction {
                val now = clock()
                ensureSettingsRow(now)
                toggles.forEach { (source, enabled) ->
                    db.settingsDao().upsertFeedToggle(
                        com.homefolio.database.FeedSourceToggleEntity(
                            source = source.name,
                            enabled = enabled,
                            updatedAt = now,
                        ),
                    )
                }
                db.settingsDao().updateFeedConsent(
                    ConsentState.GRANTED.name, now, now,
                )
            }
        }
    }

    override fun setFeedSourcesEnabled(toggles: Map<FeedSource, Boolean>) {
        launchMutation {
            db.withTransaction {
                val now = clock()
                toggles.forEach { (source, enabled) ->
                    db.settingsDao().upsertFeedToggle(
                        com.homefolio.database.FeedSourceToggleEntity(
                            source = source.name,
                            enabled = enabled,
                            updatedAt = now,
                        ),
                    )
                }
            }
        }
    }

    override fun setAppLockPolicy(policy: AppLockPolicy) {
        launchMutation {
            val now = clock()
            ensureSettingsRow(now)
            db.settingsDao().updateAppLock(
                method = policy.method.name,
                autoLockSeconds = policy.autoLockAfter.seconds,
                hideInRecents = policy.hideInRecents,
                // Compatibility column; masking is unconditional (AppLock.kt).
                maskAmountsWhileLocked = true,
                at = now,
            )
        }
    }

    override fun recordRequest(entry: RequestLogEntry) {
        launchMutation {
            db.withTransaction {
                db.requestLogDao().insert(entry.toEntity())
                db.requestLogDao().pruneToNewest(500)
            }
        }
    }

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

    /**
     * Run a mutation serialised under [mutationMutex]; failures surface
     * via [onError] instead of escaping a root launch and crashing the
     * process on a settings tap. Cancellation is never swallowed.
     */
    private fun launchMutation(block: suspend () -> Unit) {
        scope.launch {
            try {
                mutationMutex.withLock { block() }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                onError(error)
            }
        }
    }

    private suspend fun ensureSettingsRow(now: Instant) {
        db.settingsDao().insertIfAbsent(
            com.homefolio.database.SettingsEntity(createdAt = now, updatedAt = now),
        )
    }

    private fun RequestLogEntry.toEntity(): RequestLogEntity = RequestLogEntity(
        id = UUID.randomUUID(),
        timestamp = timestamp,
        source = source.name,
        purpose = purpose.name,
        identifiersSent = encodeIdentifiersSent(identifiersSent, finalHost),
        responseBytes = responseBytes,
        outcome = outcome.name,
        httpStatus = httpStatus,
    )

    private fun RequestLogEntity.toDomainOrNull(): RequestLogEntry? = runCatching {
        RequestLogEntry(
            timestamp = timestamp,
            source = FeedSource.valueOf(source),
            purpose = RequestPurpose.valueOf(purpose),
            identifiersSent = identifiersSent.split(",")
                .filter { !it.startsWith("HOST:") }
                .map { token ->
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
            finalHost = identifiersSent.split(",")
                .firstOrNull { it.startsWith("HOST:") }
                ?.removePrefix("HOST:")?.takeIf { it.isNotBlank() },
        )
    }.getOrNull()
}

/**
 * Encode what left the phone for the request log. An empty set means a
 * bulk download sent nothing user-derived; encoding it as "" violated
 * the entity's non-blank invariant and crashed the recording launch.
 */
internal fun encodeIdentifiersSent(
    identifiers: Collection<SentIdentifier>,
    finalHost: String? = null,
): String {
    val tokens = if (identifiers.isEmpty()) {
        listOf(RequestLogEntity.IDENTIFIERS_NONE_BULK)
    } else {
        identifiers.map { identifier ->
            when (identifier) {
                SentIdentifier.NoneBulk -> RequestLogEntity.IDENTIFIERS_NONE_BULK
                is SentIdentifier.SchemeCode -> "SCHEME:${identifier.code}"
                is SentIdentifier.Symbol -> "SYMBOL:${identifier.symbol}"
            }
        }
    }
    // Answering host rides as a HOST token (host only, never a
    // URL) so the persisted log names the real recipient after
    // a redirect, with no schema migration.
    return (tokens + listOfNotNull(
        finalHost?.takeIf { it.isNotBlank() }?.let { "HOST:$it" },
    )).joinToString(",")
}

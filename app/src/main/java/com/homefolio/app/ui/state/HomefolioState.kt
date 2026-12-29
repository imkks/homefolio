package com.homefolio.app.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.homefolio.app.feature.healthdepth.InstrumentDepth
import com.homefolio.app.feature.healthdepth.PeopleDepth
import com.homefolio.app.feature.manual.CorporateActionKind
import com.homefolio.app.feature.manual.MAX_RATIO_PART
import com.homefolio.app.feature.manual.maskIdentifier
import com.homefolio.app.data.mapper.LedgerTaxMapper
import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.app.data.mapper.TaxOverrideStore
import com.homefolio.app.data.mapper.TaxInstrumentInfo
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.app.data.repository.DefaultPortfolioRepository
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportCommitResult
import com.homefolio.app.data.repository.ImportRepository
import com.homefolio.app.data.backup.PreRestoreSnapshot
import com.homefolio.app.data.backup.RoomBackupStore
import com.homefolio.app.data.backup.ScheduledBackupStore
import com.homefolio.app.data.export.CsvSafety
import com.homefolio.app.data.persistence.AppPreferences
import com.homefolio.app.data.persistence.RoomPortfolioDataSource
import com.homefolio.app.data.persistence.RoomImportRepository
import com.homefolio.app.data.persistence.RoomPrivacyRepository
import com.homefolio.app.data.importing.CAS_PASSWORD_HINT
import com.homefolio.app.data.importing.CasPasswordStore
import com.homefolio.app.data.importing.ImportStage
import com.homefolio.app.data.importing.StatementImportException
import com.homefolio.app.data.importing.PdfBoxTextExtractor
import com.homefolio.app.data.importing.StatementFormatDetector
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.StatementParser
import com.homefolio.app.data.importing.CommittedColumnMappingSave
import com.homefolio.app.data.importing.MapperLifecycle
import com.homefolio.app.data.importing.NeedsReviewEdit
import com.homefolio.app.data.importing.PendingColumnMappingSave
import com.homefolio.app.data.importing.SavedColumnMappingSummary
import com.homefolio.app.data.importing.SavedMappingVerdict
import com.homefolio.app.data.importing.blockingAnswerable
import com.homefolio.app.data.importing.blockingNeedsAcknowledgement
import com.homefolio.app.data.importing.NeedsReviewRow
import com.homefolio.app.data.importing.RowConflictChoice
import com.homefolio.app.data.importing.existingTransactions
import com.homefolio.app.data.importing.needsReviewRows
import com.homefolio.app.data.importing.planImportRows
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.data.repository.ImportCommitOptions
import com.homefolio.ingest.PdfExtractionException
import com.homefolio.ingest.WrongPdfPasswordException
import com.homefolio.ingest.sanitizeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.homefolio.database.DatabaseFactory
import com.homefolio.app.data.feeds.PriceRefreshResult
import com.homefolio.app.data.feeds.PriceRefreshRunner
import com.homefolio.app.data.feeds.PriceRefreshWorker
import com.homefolio.app.data.repository.PortfolioRepository
import com.homefolio.app.data.repository.PrivacyRepository
import com.homefolio.app.data.repository.PrivacyState
import com.homefolio.app.data.sample.SampleData
import com.homefolio.app.ui.components.ScopeOption
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedSource
import com.homefolio.ingest.AmountBasis
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ColumnMapper
import com.homefolio.ingest.ColumnMapping
import com.homefolio.ingest.DateOrder
import com.homefolio.ingest.ExistingTransaction
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.MappedField
import com.homefolio.ingest.MappedFileKind
import com.homefolio.ingest.MappingQuestion
import com.homefolio.ingest.MappingQuestionKind
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.SavedColumnMapping
import com.homefolio.ingest.SheetChoiceRequiredException
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.SpreadsheetSheetInfo
import com.homefolio.ingest.TabularData
import com.homefolio.ingest.TypeSource
import com.homefolio.ingest.buildPreview
import com.homefolio.ledger.ClosedPosition
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.ledger.Lot
import com.homefolio.ledger.PortfolioAnalytics
import com.homefolio.ledger.Returns
import com.homefolio.ledger.ValuePoint
import com.homefolio.ledger.Xirr
import com.homefolio.ledger.XirrResult
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.Dividend
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.PanMasking
import com.homefolio.model.Person
import com.homefolio.model.QualityReason
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import com.homefolio.privacy.LockMethod
import com.homefolio.tax.FiscalYear
import com.homefolio.tax.Harvesting
import com.homefolio.tax.HarvestingReport
import com.homefolio.tax.IncomeEvent
import com.homefolio.tax.IncomeKind
import com.homefolio.tax.IncomeSummariser
import com.homefolio.tax.IncomeSummary
import com.homefolio.tax.Schedule112A
import com.homefolio.tax.SectionKind
import com.homefolio.tax.TaxDisclaimer
import com.homefolio.tax.TaxEstimate
import com.homefolio.tax.TaxEstimator
import com.homefolio.tax.TaxRulesCatalog
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * App-level state holder (no Hilt): owns the Room/SQLCipher-backed
 * repositories, the shared Family/PAN scope, and the shared hide-amounts
 * flag. Portfolio data, feed consent, app-lock policy and the request log
 * persist in the encrypted database; scope/hide-amounts/onboarding flags
 * persist in DataStore. Restart restores state from disk — sample data is
 * seeded only on the explicit first-run choice, never on launch.
 *
 * "Today" is pinned to [SampleData.DEFAULT_AS_OF] while sample data is the
 * data source, so derived figures stay at the approved design values
 * (₹1,84,26,540 / XIRR ≈ 14.8%) instead of drifting with the clock.
 */
class HomefolioStateHolder(application: Application) : AndroidViewModel(application) {

    /**
     * Effective "today" for projections, tax, and manual timestamps:
     * pinned to [SampleData.DEFAULT_AS_OF] only while exploring sample
     * data, and the live IST calendar date for real user portfolios.
     */
    fun effectiveAsOf(isSample: Boolean): LocalDate =
        if (isSample) {
            SampleData.DEFAULT_AS_OF
        } else {
            LocalDate.now(com.homefolio.app.data.feeds.PriceRefresher.IST)
        }

    /**
     * First async startup failure (Room/SQLCipher/DataStore), if any.
     * Declared before every repository so their error callbacks can
     * write it even if a collector fails during construction. The UI
     * observes this and shows the startup error screen; without it,
     * failures in root launch/stateIn collectors crash the process
     * and bypass that screen entirely.
     */
    private val _startupError = MutableStateFlow<Throwable?>(null)
    val startupError: StateFlow<Throwable?> = _startupError.asStateFlow()

    /** First error wins; also persisted so the next launch can show it. */
    private fun reportStartupError(error: Throwable) {
        if (_startupError.value != null) return
        _startupError.value = error
        runCatching {
            com.homefolio.app.CrashLog.record(getApplication(), error)
        }
    }

    /**
     * Launch a mutation whose failure must not escape a root launch
     * (which crashes the process, bypassing the startup error screen).
     * DB/DataStore failures on a tap land on that screen instead.
     * Cancellation is never swallowed.
     */
    private fun safeLaunch(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportStartupError(error)
            }
        }
    }

    /**
     * Relaunch the app in a fresh process (delete-all completion).
     * Checkpoint is reset to FIRST_SCREEN first so the new process
     * does not mistake the deliberate exit for a crash.
     */
    private fun restartProcess() {
        val app = getApplication<android.app.Application>()
        com.homefolio.app.StartupCheckpoint.write(
            app, com.homefolio.app.StartupCheckpoint.FIRST_SCREEN,
        )
        val intent = app.packageManager.getLaunchIntentForPackage(app.packageName)
            ?.apply {
                addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK,
                )
            }
        if (intent != null) app.startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    private val preferences = AppPreferences(application, onError = ::reportStartupError)
    private val database = DatabaseFactory.createVerified(application) { step ->
        com.homefolio.app.StartupCheckpoint.write(application, step)
    }
    private val source = RoomPortfolioDataSource(
        db = database,
        isSample = preferences.prefs.map { it.isSample },
        scope = viewModelScope,
        onError = ::reportStartupError,
    )
    val asOf: LocalDate
        get() = effectiveAsOf(source.current.isSample)
    private val portfolioRepository: PortfolioRepository =
        DefaultPortfolioRepository(source) { asOf }
    private val importRepository: ImportRepository = RoomImportRepository(database)
    private val privacyRepository: PrivacyRepository = RoomPrivacyRepository(
        db = database,
        preferences = preferences,
        scope = viewModelScope,
        onError = ::reportStartupError,
        onDeleteData = { plan ->
            val categories = plan.categories.toSet()
            source.wipe(categories)
            if (categories.containsAll(DataCategory.entries)) {
                // Delete-all: tables wiped above, prefs cleared so the
                // app returns to first-run. IMPORTED_FILES: no
                // statement files are kept on disk, nothing extra.
                PriceRefreshWorker.cancel(getApplication())
                preferences.clearAll()
                taxOverrideStore.clearAll()
                casPasswordStore.delete()
                // Scheduled backups + the pre-restore snapshot hold
                // ledger access/data: neither may survive delete-all
                // (copies already in the user's folder are theirs).
                ScheduledBackupStore(getApplication()).clearAll()
                PreRestoreSnapshot.clearAll(getApplication())
                _hasSavedCasPassword.value = false
                // Destroy the database file + wrapped key, not just
                // its rows: mark a pending wipe and restart the
                // process; DatabaseFactory.create() consumes the
                // marker before opening anything, so the next launch
                // mints a fresh key over a fresh file. Deleting the
                // file under this process's live Room instance would
                // break every collector instead.
                // Share-cache exports, crash reports and SAF grants
                // must not survive delete-all either.
                runCatching {
                    val app = getApplication<android.app.Application>()
                    java.io.File(app.cacheDir, "backup").deleteRecursively()
                    com.homefolio.app.CrashLog.clear(app)
                    app.contentResolver.persistedUriPermissions.forEach { perm ->
                        runCatching {
                            app.contentResolver.releasePersistableUriPermission(
                                perm.uri,
                                (if (perm.isReadPermission) {
                                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                } else {
                                    0
                                }) or (if (perm.isWritePermission) {
                                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                } else {
                                    0
                                }),
                            )
                        }
                    }
                }
                DatabaseFactory.requestPendingWipe(getApplication())
                restartProcess()
            } else {
                if (DataCategory.CONSENT_AND_SETTINGS in categories) {
                    PriceRefreshWorker.cancel(getApplication())
                }
                if (DataCategory.HOLDINGS_AND_TRANSACTIONS in categories) {
                    preferences.setIsSample(false)
                }
            }
        },
    )

    /** Null until prefs load; false = show first-run, true = go to Summary. */
    val onboarded: StateFlow<Boolean?> = preferences.prefs
        .map { it.onboarded }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var hideOnOpenApplied = false

    private val _scope = MutableStateFlow<PanScope>(PanScope.Family)
    val scope: StateFlow<PanScope> = _scope.asStateFlow()

    private val _hideAmountsOnOpen = MutableStateFlow(false)
    val hideAmountsOnOpen: StateFlow<Boolean> = _hideAmountsOnOpen.asStateFlow()

    init {
        com.homefolio.app.StartupCheckpoint.write(
            getApplication(), "holder_init",
        )
        // NOTE: collect privacyRepository.state, NOT the `privacy`
        // property declared further down (~line 720). viewModelScope
        // is Main.immediate, so this launch can run before that
        // property is initialised; reading it then NPEs inside a root
        // launch and crashes the app on every start. Guarded by
        // InitOrderRegressionTest.
        viewModelScope.launch {
            privacyRepository.state
                .catchStartupError(::reportStartupError)
                .collect { state ->
                    if (state.feedConsent.state == ConsentState.GRANTED) {
                        PriceRefreshWorker.schedule(getApplication())
                    }
                }
        }
        viewModelScope.launch {
            preferences.prefs
                .catchStartupError(::reportStartupError)
                .collect { prefs ->
                    _scope.value = if (prefs.scopeId == FAMILY_SCOPE_ID) {
                        PanScope.Family
                    } else {
                        runCatching {
                            PanScope.PersonScope(UUID.fromString(prefs.scopeId))
                        }.getOrDefault(PanScope.Family)
                    }
                    _hideAmountsOnOpen.value = prefs.hideAmountsOnOpen
                    if (!hideOnOpenApplied) {
                        hideOnOpenApplied = true
                        if (prefs.hideAmountsOnOpen && !prefs.amountsHidden) {
                            preferences.setAmountsHidden(true)
                        }
                    }
                }
        }
    }

    // ------------------------------------------------------------ scope


    val scopeId: StateFlow<String> = _scope
        .map { scope ->
            when (scope) {
                PanScope.Family -> FAMILY_SCOPE_ID
                is PanScope.PersonScope -> scope.personId.toString()
            }
        }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, FAMILY_SCOPE_ID)

    fun selectScopeId(id: String) {
        _scope.value = if (id == FAMILY_SCOPE_ID) {
            PanScope.Family
        } else {
            runCatching { PanScope.PersonScope(UUID.fromString(id)) }
                .getOrDefault(PanScope.Family)
        }
        // Persist the normalised scope, not the raw input: an invalid
        // id previously stayed in prefs forever, resetting to Family
        // on every launch while claiming a person scope was saved.
        val normalized = when (val scope = _scope.value) {
            PanScope.Family -> FAMILY_SCOPE_ID
            is PanScope.PersonScope -> scope.personId.toString()
        }
        safeLaunch { preferences.setScopeId(normalized) }
    }

    /** Family chip + one chip per person, with masked identifiers only. */
    fun scopeOptions(data: PortfolioData): List<ScopeOption> =
        listOf(ScopeOption(id = FAMILY_SCOPE_ID, name = "Family")) +
            data.people.map { person ->
                ScopeOption(
                    id = person.id.toString(),
                    name = person.displayName,
                    maskedPan = data.accounts
                        .firstOrNull { it.personId == person.id && it.identifierMasked != null }
                        ?.identifierMasked
                        ?: person.panMasked,
                )
            }

    fun scopeName(data: PortfolioData, scope: PanScope): String = when (scope) {
        PanScope.Family -> "Family"
        is PanScope.PersonScope ->
            data.peopleById[scope.personId]?.displayName ?: "Family"
    }

    // -------------------------------------------------------- portfolio

    val data: StateFlow<PortfolioData> = portfolioRepository.observeData()
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, source.current)

    /** False until Room first emits; screens show a loading state, not empty. */
    val loaded: StateFlow<Boolean> = source.currentFlow
        .map { it != null }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val snapshot: StateFlow<PortfolioSnapshot> = _scope
        .flatMapLatest { portfolioRepository.observeSnapshot(it) }
        .catchStartupError(::reportStartupError)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            PortfolioSnapshotBuilder.build(source.current, asOf),
        )

    /** Unscoped snapshot for holding detail (a holding is a holding). */
    val familySnapshot: StateFlow<PortfolioSnapshot> =
        portfolioRepository.observeSnapshot(PanScope.Family)
            .catchStartupError(::reportStartupError)
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                PortfolioSnapshotBuilder.build(source.current, asOf),
            )

    /** Guards first-run actions against double taps racing replaceAll. */
    private val firstRunInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /** First-run: seed sample data once (explicit choice only). */
    fun exploreSampleData() {
        if (!firstRunInFlight.compareAndSet(false, true)) return
        safeLaunch {
            try {
            val current = awaitCurrent()
            if (current.isSample || current.events.isEmpty()) {
                source.replaceAll(SampleData.portfolioData(SampleData.DEFAULT_AS_OF))
                preferences.setOnboarded(onboarded = true, isSample = true)
            } else {
                preferences.setOnboarded(onboarded = true, isSample = current.isSample)
            }
            _scope.value = PanScope.Family
            preferences.setScopeId(FAMILY_SCOPE_ID)
            resetImport()
            } finally {
                firstRunInFlight.set(false)
            }
        }
    }

    fun loadSampleData() = exploreSampleData()

    /** Manual start: empty database; real data is never wiped here. */
    fun startManually() = startEmpty()

    /** Import start: empty database, ready for a statement import. */
    fun startImport() = startEmpty()

    private fun startEmpty() {
        if (!firstRunInFlight.compareAndSet(false, true)) return
        safeLaunch {
            try {
            val current = awaitCurrent()
            if (current.isSample || current.events.isEmpty()) {
                source.replaceAll(PortfolioData())
                preferences.setOnboarded(onboarded = true, isSample = false)
            } else {
                preferences.setOnboarded(onboarded = true, isSample = current.isSample)
            }
            _scope.value = PanScope.Family
            preferences.setScopeId(FAMILY_SCOPE_ID)
            resetImport()
            } finally {
                firstRunInFlight.set(false)
            }
        }
    }

    /** Wait for the first Room emission so first-run guards see real state. */
    private suspend fun awaitCurrent(): PortfolioData = source.awaitLoaded()

    // ----------------------------------------------------- manual entry

    /**
     * Add/edit a person. [rawPan] is masked immediately and never stored
     * or logged; blank keeps the existing masked value on edit. Returns
     * false when a non-blank PAN is not a valid PAN shape.
     */
    fun savePerson(
        existingId: UUID?,
        name: String,
        relationship: String?,
        rawPan: String?,
    ): Boolean {
        if (name.isBlank()) return false
        val masked = when {
            rawPan.isNullOrBlank() ->
                existingId?.let { id -> data.value.peopleById[id]?.panMasked }
            else -> PanMasking.mask(rawPan) ?: return false
        }
        val person = Person(
            id = existingId ?: UUID.randomUUID(),
            displayName = name.trim(),
            panMasked = masked,
            relationship = relationship?.trim()?.ifBlank { null },
        )
        safeLaunch { source.upsertPerson(person) }
        return true
    }

    /**
     * Archive a person only when they have no accounts and no ledger
     * events: archived people leave the scope options, so archiving a
     * person with events would strand those holdings in a scope the
     * user can no longer select.
     */
    fun archivePerson(personId: UUID): Boolean {
        if (data.value.accounts.any { it.personId == personId }) return false
        if (data.value.events.any { it.meta.personId == personId }) return false
        safeLaunch {
            source.archivePerson(personId)
            if (scopeId.value == personId.toString()) selectScopeId(FAMILY_SCOPE_ID)
        }
        return true
    }

    /**
     * Add/edit an account. [identifier] may be a full folio/DP number or
     * just its last digits; only a masked display ("••••4821") is stored.
     */
    fun saveAccount(
        existingId: UUID?,
        personId: UUID,
        type: AccountType,
        label: String,
        institution: String?,
        identifier: String?,
    ): Boolean {
        if (label.isBlank()) return false
        val masked = when {
            identifier.isNullOrBlank() ->
                existingId?.let { id -> data.value.accountsById[id]?.identifierMasked }
            else -> maskIdentifier(identifier)
        }
        val account = Account(
            id = existingId ?: UUID.randomUUID(),
            personId = personId,
            type = type,
            label = label.trim(),
            institution = institution?.trim()?.ifBlank { null },
            identifierMasked = masked,
        )
        val previous = existingId?.let { data.value.accountsById[it] }
        if (previous != null && previous.personId != personId) {
            // Reassign (Chavanni reassign-pan): the account's entries
            // move with it, or per-person scope and tax would keep
            // filing them under the old owner. NPS accounts sharing a
            // masked PRAN move together. Append-only: each effective
            // entry is reversed and recreated under the new person;
            // the copy keeps the original fingerprint as a prefix, so
            // re-importing the same statement still dedups instead of
            // double-counting.
            safeLaunch { reassignAccount(previous, account) }
        } else {
            safeLaunch { source.upsertAccount(account) }
        }
        return true
    }

    private suspend fun reassignAccount(previous: Account, updated: Account) {
        val current = awaitCurrent()
        val moveIds = PeopleDepth.reassignAccountIds(previous, current.accounts)
            .toSet()
        val reversedIds = current.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val toMove = current.events.filter { event ->
            event !is Reversal && event.id !in reversedIds &&
                event.meta.accountId in moveIds &&
                event.meta.personId != updated.personId
        }
        for (event in toMove) {
            val reversal = Reversal(
                meta = EventMeta(
                    accountId = event.meta.accountId,
                    instrumentId = event.meta.instrumentId,
                    personId = event.meta.personId,
                    businessDate = asOf,
                    source = EventSource.MANUAL,
                    dedupKey = "manual-reversal:${event.id}",
                ),
                reversesEventId = event.id,
                reason = "Account reassigned to another person",
            )
            // Reversal + copy in ONE transaction: a crash between
            // them would lose the entry (reversed, never recreated)
            // or double-count it. The copy's identity is
            // deterministic, so a retry after a partial failure is a
            // duplicate no-op rather than a second copy.
            source.appendEvents(
                listOf(reversal, copyEventWithPerson(event, updated.personId)),
            )
        }
        for (accountId in moveIds) {
            val account = current.accountsById[accountId] ?: continue
            source.upsertAccount(
                if (accountId == updated.id) {
                    updated
                } else {
                    account.copy(personId = updated.personId)
                },
            )
        }
    }

    private fun copyEventWithPerson(event: LedgerEvent, personId: UUID): LedgerEvent {
        val meta = event.meta.copy(
            id = UUID.nameUUIDFromBytes(
                "reassign:${event.id}:$personId".toByteArray(Charsets.UTF_8),
            ),
            personId = personId,
            // Storage identity must differ from the reversed original
            // (unique dedup index), but the original fingerprint stays
            // as the prefix so import dedup still recognises the copy.
            dedupKey = event.meta.dedupKey?.let { "$it:reassign:${event.id}" },
        )
        return when (event) {
            is Buy -> event.copy(meta = meta)
            is Sell -> event.copy(meta = meta)
            is OpeningLot -> event.copy(meta = meta)
            is Dividend -> event.copy(meta = meta)
            is Interest -> event.copy(meta = meta)
            is Fee -> event.copy(meta = meta)
            is Bonus -> event.copy(meta = meta)
            is Split -> event.copy(meta = meta)
            is TransferIn -> event.copy(meta = meta)
            is TransferOut -> event.copy(meta = meta)
            is Reversal -> event.copy(meta = meta)
        }
    }

    /**
     * Archive an account only when no ledger events reference it —
     * including as a transfer source/destination, which the accountId
     * check alone missed.
     */
    fun archiveAccount(accountId: UUID): Boolean {
        if (data.value.events.any { event ->
                event.meta.accountId == accountId ||
                    (event as? TransferIn)?.fromAccountId == accountId ||
                    (event as? TransferOut)?.toAccountId == accountId
            }
        ) {
            return false
        }
        safeLaunch { source.archiveAccount(accountId) }
        return true
    }

    /**
     * Full manual holding: person + account (existing or newly described),
     * instrument, and an opening lot. Unknown cost/date stay null (shown
     * as —, never ₹0). [currentPricePerUnit] is a user-entered price
     * observation (e.g. SGB ₹/gram); null means value unknown until a feed.
     */
    fun addManualHoldingFull(
        personId: UUID?,
        newPersonName: String?,
        accountId: UUID?,
        newAccountLabel: String?,
        newAccountType: AccountType,
        assetClass: AssetClass,
        name: String,
        symbolOrSchemeCode: String?,
        quantity: BigDecimal,
        totalCost: BigDecimal?,
        acquiredDate: LocalDate?,
        currentPricePerUnit: BigDecimal?,
        priceAsOf: LocalDate?,
    ) {
        if (name.isBlank() || quantity.signum() <= 0) return
        safeLaunch {
            val current = awaitCurrent()
            val person = personId?.let { current.peopleById[it] }
                ?: Person(
                    displayName = newPersonName?.trim()?.ifBlank { null } ?: "You",
                    relationship = "Self",
                )
            val account = accountId?.let { current.accountsById[it] }
                ?: Account(
                    personId = person.id,
                    type = newAccountType,
                    label = newAccountLabel?.trim()?.ifBlank { null }
                        ?: "${person.displayName} — Manual",
                )
            val code = symbolOrSchemeCode?.trim()?.uppercase()?.ifBlank { null }
            val instrument = Instrument(
                assetClass = assetClass,
                name = name.trim(),
                schemeCode = if (assetClass == AssetClass.MUTUAL_FUND) code else null,
                symbol = if (assetClass == AssetClass.MUTUAL_FUND) null else code,
            )
            val reasons = mutableListOf<QualityReason>()
            if (totalCost == null) reasons += QualityReason.UNKNOWN_COST
            if (acquiredDate == null) reasons += QualityReason.UNKNOWN_DATE
            val event = OpeningLot(
                meta = EventMeta(
                    accountId = account.id,
                    instrumentId = instrument.id,
                    personId = person.id,
                    businessDate = acquiredDate,
                    source = EventSource.MANUAL,
                    dedupKey = "manual:${UUID.randomUUID()}",
                    quality = if (reasons.isEmpty()) {
                        DataQuality.COMPLETE
                    } else {
                        DataQuality.partial(*reasons.toTypedArray())
                    },
                ),
                quantity = quantity,
                totalCost = totalCost?.let { Money(it) },
                acquiredDate = acquiredDate,
            )
            source.ensureReferenceData(
                people = listOf(person),
                accounts = listOf(account),
                instruments = listOf(instrument),
            )
            source.appendEvents(listOf(event))
            if (currentPricePerUnit != null && currentPricePerUnit.signum() > 0) {
                source.upsertManualPrice(
                    instrument.id,
                    currentPricePerUnit,
                    priceAsOf ?: asOf,
                )
            }
            if (current.isSample) preferences.setIsSample(false)
            preferences.setOnboarded(onboarded = true, isSample = false)
        }
    }

    /**
     * Manual balance (EPF/PPF/NPS/FD): one unit priced at the balance as
     * of [balanceAsOf], so net worth includes it honestly. Invested may
     * be unknown (null -> gain shows —). Updating a balance later is an
     * edit (reversal + corrected lot) from holding detail.
     */
    fun addManualBalance(
        personId: UUID?,
        newPersonName: String?,
        accountId: UUID?,
        newAccountLabel: String?,
        assetClass: AssetClass,
        name: String,
        balance: BigDecimal,
        balanceAsOf: LocalDate,
        invested: BigDecimal?,
    ) {
        if (balance.signum() < 0) return
        addManualHoldingFull(
            personId = personId,
            newPersonName = newPersonName,
            accountId = accountId,
            newAccountLabel = newAccountLabel,
            newAccountType = when (assetClass) {
                AssetClass.EPF -> AccountType.EPF
                AssetClass.PPF -> AccountType.PPF
                AssetClass.NPS -> AccountType.NPS
                AssetClass.FIXED_DEPOSIT -> AccountType.FIXED_DEPOSIT
                AssetClass.CASH -> AccountType.BANK
                else -> AccountType.OTHER
            },
            assetClass = assetClass,
            name = name,
            symbolOrSchemeCode = null,
            quantity = BigDecimal.ONE,
            totalCost = invested,
            acquiredDate = balanceAsOf,
            currentPricePerUnit = balance.takeIf { it.signum() > 0 },
            priceAsOf = balanceAsOf,
        )
    }

    enum class ManualTxType { BUY, SELL, OPENING_LOT, DIVIDEND, INTEREST, FEE }

    /**
     * Append a manual transaction to an existing holding. Amount and
     * date may be unknown (null). A sell larger than the held quantity
     * is refused (returns false) rather than creating an oversold lot.
     */
    fun addManualTransaction(
        row: HoldingRow,
        type: ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        date: LocalDate?,
    ): Boolean {
        if (quantity.signum() <= 0) return false
        if (type == ManualTxType.SELL && quantity > row.quantity) return false
        if (type in setOf(
                ManualTxType.DIVIDEND, ManualTxType.INTEREST, ManualTxType.FEE,
            ) && (amount == null || amount.signum() < 0)
        ) {
            return false
        }
        safeLaunch {
            source.appendEvents(
                listOf(manualEvent(row, type, quantity, amount, date)),
            )
        }
        return true
    }

    /**
     * Repeat-monthly (Chavanni EPF/PPF/FD + SIP helper): append the same
     * entry on monthly dates, skipping dates that already carry an entry
     * of this type for the holding. Returns how many were planned.
     */
    fun addRepeatMonthly(
        row: HoldingRow,
        type: ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        startDate: LocalDate,
        months: Int,
    ): Int {
        if (months !in 2..120 || quantity.signum() <= 0) return 0
        if (type == ManualTxType.SELL) return 0
        val existingDates = data.value.events
            .filter {
                it.meta.accountId == row.accountId &&
                    it.meta.instrumentId == row.instrumentId
            }
            .mapNotNull { it.meta.businessDate }
            .toSet()
        val dates = InstrumentDepth.monthlyDates(startDate, months, existingDates)
        if (dates.isEmpty()) return 0
        safeLaunch {
            source.appendEvents(
                dates.map { date -> manualEvent(row, type, quantity, amount, date) },
            )
        }
        return dates.size
    }

    /** Dismissed offline alert keys, persisted in preferences. */
    val dismissedAlertKeys: StateFlow<Set<String>> = preferences.prefs
        .map { it.dismissedAlertKeys }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun dismissAlert(key: String) {
        safeLaunch {
            preferences.setDismissedAlertKeys(dismissedAlertKeys.value + key)
        }
    }

    fun reopenAllAlerts() {
        safeLaunch { preferences.setDismissedAlertKeys(emptySet()) }
    }

    val snoozedAlerts: StateFlow<Map<String, String>> = preferences.prefs
        .map { it.snoozedAlerts }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun snoozeAlert(key: String, until: LocalDate) {
        safeLaunch {
            preferences.setSnoozedAlerts(
                snoozedAlerts.value + (key to until.toString()),
            )
        }
    }

    val concentrationLimitPct: StateFlow<Int> = preferences.prefs
        .map { it.concentrationLimitPct }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, 25)

    fun setConcentrationLimitPct(pct: Int) {
        safeLaunch { preferences.setConcentrationLimitPct(pct) }
    }

    /**
     * Append a manual bonus/split to an existing holding. The ratio is
     * validated again here (the form validates too): parts are whole
     * numbers, a split is never 1:1, the effective date is required so
     * the ledger orders it against buys/sells, and a closed (zero
     * quantity) holding has no lots to adjust. Total cost is unchanged
     * by construction — Bonus/Split only scale lot quantities in the
     * FIFO projection. Returns false instead of appending when invalid.
     */
    fun addCorporateAction(
        row: HoldingRow,
        kind: CorporateActionKind,
        ratioNumerator: Int,
        ratioDenominator: Int,
        date: LocalDate?,
    ): Boolean {
        if (date == null || row.quantity.signum() <= 0) return false
        if (ratioNumerator !in 1..MAX_RATIO_PART) return false
        if (ratioDenominator !in 1..MAX_RATIO_PART) return false
        if (kind == CorporateActionKind.SPLIT && ratioNumerator == ratioDenominator) {
            return false
        }
        val meta = EventMeta(
            accountId = row.accountId,
            instrumentId = row.instrumentId,
            personId = row.personId,
            businessDate = date,
            source = EventSource.MANUAL,
            dedupKey = "manual:${UUID.randomUUID()}",
            quality = DataQuality.COMPLETE,
        )
        val event: LedgerEvent = when (kind) {
            CorporateActionKind.BONUS -> Bonus(meta, ratioNumerator, ratioDenominator)
            CorporateActionKind.SPLIT -> Split(meta, ratioNumerator, ratioDenominator)
        }
        safeLaunch { source.appendEvents(listOf(event)) }
        return true
    }

    private fun manualEvent(
        row: HoldingRow,
        type: ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        date: LocalDate?,
    ): LedgerEvent {
        val reasons = mutableListOf<QualityReason>()
        if (amount == null) reasons += QualityReason.UNKNOWN_COST
        if (date == null) reasons += QualityReason.UNKNOWN_DATE
        val meta = EventMeta(
            accountId = row.accountId,
            instrumentId = row.instrumentId,
            personId = row.personId,
            businessDate = date,
            source = EventSource.MANUAL,
            dedupKey = "manual:${UUID.randomUUID()}",
            quality = if (reasons.isEmpty()) {
                DataQuality.COMPLETE
            } else {
                DataQuality.partial(*reasons.toTypedArray())
            },
        )
        return when (type) {
            ManualTxType.BUY -> Buy(meta, quantity, totalCost = amount?.let { Money(it) })
            ManualTxType.SELL -> Sell(meta, quantity, totalProceeds = amount?.let { Money(it) })
            ManualTxType.OPENING_LOT -> OpeningLot(
                meta, quantity,
                totalCost = amount?.let { Money(it) },
                acquiredDate = date,
            )
            // Income/fee entries carry an amount, not a quantity; the
            // form passes the amount in both slots and requires it.
            ManualTxType.DIVIDEND -> Dividend(meta, Money(amount ?: quantity))
            ManualTxType.INTEREST -> Interest(meta, Money(amount ?: quantity))
            ManualTxType.FEE -> Fee(meta, Money(amount ?: quantity))
        }
    }

    /**
     * Delete = append a reversal. The original event stays in the ledger
     * (append-only); projections exclude reversed events.
     */
    fun reverseEvent(event: LedgerEvent, reason: String = "Removed manually") {
        if (event is Reversal) return
        if (data.value.events.any {
                it is Reversal && it.reversesEventId == event.id
            }
        ) {
            return
        }
        safeLaunch {
            source.appendEvents(
                listOf(
                    Reversal(
                        meta = EventMeta(
                            accountId = event.meta.accountId,
                            instrumentId = event.meta.instrumentId,
                            personId = event.meta.personId,
                            businessDate = asOf,
                            source = EventSource.MANUAL,
                            dedupKey = "manual-reversal:${event.id}",
                        ),
                        reversesEventId = event.id,
                        reason = reason,
                    ),
                ),
            )
        }
    }

    /**
     * Edit = reversal of the original + corrected event, appended
     * together. No destructive edit of ledger history.
     */
    fun editManualEvent(
        row: HoldingRow,
        original: LedgerEvent,
        type: ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        date: LocalDate?,
    ): Boolean {
        if (quantity.signum() <= 0) return false
        if (original is Reversal) return false
        if (data.value.events.any {
                it is Reversal && it.reversesEventId == original.id
            }
        ) {
            // Already reversed: appending the corrected event alone
            // would duplicate the holding quantity.
            return false
        }
        safeLaunch {
            val reversal = Reversal(
                meta = EventMeta(
                    accountId = original.meta.accountId,
                    instrumentId = original.meta.instrumentId,
                    personId = original.meta.personId,
                    businessDate = asOf,
                    source = EventSource.MANUAL,
                    dedupKey = "manual-reversal:${original.id}",
                ),
                reversesEventId = original.id,
                reason = "Corrected manually",
            )
            // Sequential, checking the reversal actually landed: in one
            // batch an ignored/rejected reversal still let the
            // corrected event append, duplicating quantity. A crash
            // between the two leaves the original reversed and the
            // correction missing — visible and re-enterable, never a
            // silent double-count.
            val reversalResult = source.appendEvents(listOf(reversal)).firstOrNull()
            if (reversalResult is com.homefolio.ledger.AppendResult.Appended) {
                source.appendEvents(
                    listOf(manualEvent(row, type, quantity, amount, date)),
                )
            }
        }
        return true
    }

    // ---------------------------------------------------------- privacy

    val privacy: StateFlow<PrivacyState> = privacyRepository.state

    /** Shared hide-amounts state: Summary, Holdings, Detail, Tax, Privacy. */
    val amountsHidden: StateFlow<Boolean> = privacy
        .map { it.amountsMasked }
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setAmountsHidden(hidden: Boolean) {
        privacyRepository.setAmountVisibility(
            if (hidden) AmountVisibility.MASKED else AmountVisibility.SHOWN,
        )
    }

    fun toggleAmountsHidden() = setAmountsHidden(!amountsHidden.value)


    fun setHideAmountsOnOpen(value: Boolean) {
        _hideAmountsOnOpen.value = value
        safeLaunch { preferences.setHideAmountsOnOpen(value) }
    }

    /**
     * Turning a feed on is the consent moment — for that feed only.
     * Granting via one switch must not silently enable every
     * default-on source: from NOT_ASKED/DENIED the grant writes an
     * explicit toggle for every source (this one on, the rest off) in
     * the same ordered operation as the consent state. The "Allow
     * price feeds" button is the only path that grants the defaults.
     * Turning one off never revokes consent for the others. Switches
     * display `canFetch`, so nothing looks "on" before consent exists.
     */
    fun setFeedEnabled(feed: FeedSource, enabled: Boolean) {
        setFeedsEnabled(mapOf(feed to enabled))
    }

    /** Per-holding lookups = scheme-code history + symbol fallback prices. */
    fun setPerHoldingLookups(enabled: Boolean) {
        setFeedsEnabled(
            mapOf(
                FeedSource.MFAPI_HISTORY to enabled,
                FeedSource.YAHOO_CHART to enabled,
            ),
        )
    }

    private fun setFeedsEnabled(toggles: Map<FeedSource, Boolean>) {
        val turningOn = toggles.values.any { it }
        if (turningOn &&
            privacy.value.feedConsent.state != ConsentState.GRANTED
        ) {
            // Single-switch grant: only the named sources come on.
            val explicit = FeedSource.entries.associateWith { source ->
                toggles[source] ?: false
            }
            privacyRepository.grantFeedConsentWithToggles(explicit)
        } else {
            privacyRepository.setFeedSourcesEnabled(toggles)
        }
        if (turningOn) PriceRefreshWorker.schedule(getApplication())
    }

    fun grantFeedConsent() {
        privacyRepository.grantFeedConsent()
        PriceRefreshWorker.schedule(getApplication())
    }

    fun revokeFeedConsent() {
        // Stop an in-flight manual refresh too: revoking must not
        // leave a running pass fetching/writing under the old consent.
        // (The refresher also re-reads consent before each source and
        // before writing, covering the background worker.)
        priceRefreshJob?.cancel()
        privacyRepository.revokeFeedConsent()
        PriceRefreshWorker.cancel(getApplication())
    }

    // ------------------------------------------------------ price refresh

    data class PriceRefreshUi(
        val running: Boolean = false,
        val message: String? = null,
    )

    private val _priceRefresh = MutableStateFlow(PriceRefreshUi())
    val priceRefresh: StateFlow<PriceRefreshUi> = _priceRefresh.asStateFlow()

    /**
     * Manual refresh. Consent gate lives in the refresher/gateway: with
     * no consent this makes zero network requests and says so. Bulk
     * files by default; per-scheme lookups only if explicitly enabled.
     */
    private var priceRefreshJob: kotlinx.coroutines.Job? = null

    fun refreshPrices() {
        if (_priceRefresh.value.running) return
        _priceRefresh.value = PriceRefreshUi(running = true)
        priceRefreshJob = viewModelScope.launch {
            val result: PriceRefreshResult = try {
                PriceRefreshRunner.run(database)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _priceRefresh.value = PriceRefreshUi(running = false)
                throw e
            } catch (e: Exception) {
                PriceRefreshResult(
                    message = "Price refresh failed. Showing last known prices.",
                )
            }
            _priceRefresh.value = PriceRefreshUi(running = false, message = result.message)
        }
    }

    /** Grant consent, wait for the Room write to land, then refresh. */
    fun grantConsentAndRefresh() {
        grantFeedConsent()
        viewModelScope.launch {
            withTimeoutOrNull(3_000) {
                privacyRepository.state.first {
                    it.feedConsent.state == ConsentState.GRANTED
                }
            }
            refreshPrices()
        }
    }

    /** Latest price as-of across holdings, for Summary staleness copy. */
    fun pricesAsOf(data: PortfolioData): LocalDate? =
        data.prices.values.mapNotNull { it.asOfDate }.maxOrNull()

    fun setAppLockEnabled(enabled: Boolean) {
        val policy = privacy.value.appLockPolicy
        privacyRepository.setAppLockPolicy(
            policy.copy(
                method = if (enabled) {
                    LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL
                } else {
                    LockMethod.NONE
                },
            ),
        )
    }

    fun setAutoLockTimeout(seconds: Long) {
        val policy = privacy.value.appLockPolicy
        privacyRepository.setAppLockPolicy(
            policy.copy(autoLockAfter = java.time.Duration.ofSeconds(seconds)),
        )
    }

    fun setHideInRecents(value: Boolean) {
        val policy = privacy.value.appLockPolicy
        privacyRepository.setAppLockPolicy(policy.copy(hideInRecents = value))
    }

    fun deletePlan(categories: Set<DataCategory>): DeleteDataPlan =
        privacyRepository.deletePlan(categories)

    fun executeDelete(
        plan: DeleteDataPlan,
        typedConfirmation: String,
        onResult: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            val deleted = try {
                privacyRepository.executeDelete(plan, typedConfirmation)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportStartupError(error)
                false
            }
            if (deleted && DataCategory.HOLDINGS_AND_TRANSACTIONS in plan.categories) {
                _scope.value = PanScope.Family
                resetImport()
            }
            onResult(deleted)
        }
    }

    /**
     * Encrypted backup store, built on demand. A method, not a
     * property: nothing new runs during holder construction, so the
     * init-order crash class cannot return through backup wiring.
     */
    fun backupStore(): RoomBackupStore =
        RoomBackupStore(database, preferences, taxOverrideStore, getApplication())

    // ------------------------------------------------------------- tax

    fun currentFinancialYear(data: PortfolioData = this.data.value): FiscalYear =
        FiscalYear.of(effectiveAsOf(data.isSample))

    fun availableFinancialYears(data: PortfolioData = this.data.value): List<FiscalYear> {
        val current = currentFinancialYear(data)
        val years = linkedSetOf(
            current,
            current.previous(),
            current.previous().previous(),
        )
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        data.events
            .filter {
                it !is Reversal && it.id !in reversedIds &&
                    (it is Sell || it is Dividend || it is Interest)
            }
            .mapNotNull { it.meta.businessDate }
            .forEach { date ->
                val fy = FiscalYear.of(date)
                if (fy.startYear in 2018..current.startYear) years += fy
            }
        return years.sortedByDescending { it.startYear }
    }

    val availableFinancialYears: List<FiscalYear>
        get() = availableFinancialYears(data.value)

    private val _financialYear = MutableStateFlow(FiscalYear.of(asOf))
    val financialYear: StateFlow<FiscalYear> = _financialYear.asStateFlow()
    private var financialYearUserSelected = false

    init {
        // The initial value above is computed before Room/DataStore
        // load, when isSample is still unknown (empty data reads as
        // real, so sample portfolios got the live FY instead of the
        // pinned sample FY). Follow the effective FY until the user
        // explicitly picks one. Declared after _financialYear/data so
        // the init-order crash class cannot return.
        viewModelScope.launch {
            data.map { it.isSample }
                .catchStartupError(::reportStartupError)
                .collect { isSample ->
                    if (!financialYearUserSelected) {
                        _financialYear.value =
                            FiscalYear.of(effectiveAsOf(isSample))
                    }
                }
        }
    }

    fun selectFinancialYear(fy: FiscalYear) {
        financialYearUserSelected = true
        _financialYear.value = fy
    }

    /**
     * User-set tax facts per instrument (class, 2018 FMV, STT/SGB flags),
     * set on the holding page. Declared here, before its collector, so
     * the launch below never reads an uninitialised property (see the
     * init-order note at the top of this class).
     */
    private val _taxOverrides = MutableStateFlow<Map<String, TaxOverride>>(emptyMap())
    val taxOverrides: StateFlow<Map<String, TaxOverride>> = _taxOverrides.asStateFlow()
    private val taxOverrideStore = TaxOverrideStore(application)

    init {
        viewModelScope.launch {
            taxOverrideStore.overrides
                .catchStartupError(::reportStartupError)
                .collect { _taxOverrides.value = it }
        }
    }

    /** Persist a per-holding tax override on viewModelScope (survives dialog close). */
    fun saveTaxOverride(override: TaxOverride) {
        safeLaunch { taxOverrideStore.save(override) }
    }

    /**
     * Tax is always per PAN: Family scope computes one estimate per person
     * and the UI sums realised gains but keeps 112A headroom per person.
     */
    fun taxState(data: PortfolioData, scope: PanScope, fy: FiscalYear): TaxUiState {
        val effectiveDate = effectiveAsOf(data.isSample)
        val currentFy = FiscalYear.of(effectiveDate)
        val people = when (scope) {
            PanScope.Family -> data.people
            is PanScope.PersonScope -> data.people.filter { it.id == scope.personId }
        }
        val perPerson = people.map { person ->
            val personScope = PanScope.PersonScope(person.id)
            val projection = HoldingsProjector.project(
                data.events, asOf = effectiveDate, scope = personScope,
            )
            val overrides = _taxOverrides.value
            val info: (UUID) -> TaxInstrumentInfo? = { instrumentId ->
                data.instrumentsById[instrumentId]?.let { instrument ->
                    TaxInstrumentInfo.from(
                        instrument,
                        amfiCategory = data.amfiCategories[instrumentId],
                        override = overrides[TaxOverride.keyFor(instrument)],
                    )
                }
            }
            val mapped = LedgerTaxMapper.mapRealizedGains(projection.realizedGains, info)
            val estimate = TaxEstimator.estimate(
                mapped.lots, fy,
                excludedSaleCount = mapped.excluded.size,
            )
            val harvesting = if (fy == currentFy) {
                val (openLots, _) = LedgerTaxMapper.mapOpenLots(
                    projection.holdings,
                    { instrumentId -> data.prices[instrumentId]?.pricePerUnit },
                    info,
                    asOf = effectiveDate,
                )
                Harvesting.analyse(
                    openLots = openLots,
                    realisedThisFy = mapped.lots.filter { it.saleDate in fy },
                    asOf = effectiveDate,
                )
            } else {
                null
            }
            // Effective (non-reversed) income events only, categorised by
            // instrument asset class through core:tax's IncomeSummariser.
            val incomeEvents = projection.appliedEvents.mapNotNull { event ->
                val date = event.meta.businessDate ?: return@mapNotNull null
                val instrument = data.instrumentsById[event.meta.instrumentId]
                val assetClass = instrument?.assetClass ?: AssetClass.OTHER
                when (event) {
                    is Dividend -> IncomeEvent(
                        id = event.id.toString(),
                        date = date,
                        kind = if (assetClass == AssetClass.MUTUAL_FUND) {
                            IncomeKind.MF_IDCW
                        } else {
                            IncomeKind.DIVIDEND_EQUITY
                        },
                        amount = event.amount.amount,
                        sourceName = instrument?.name.orEmpty(),
                        // Domestic payer from ISIN (INE/IN9 company,
                        // INF fund); foreign ISIN is not domestic,
                        // no ISIN stays unidentified (taxable pre-2020).
                        payerDomestic = instrument?.isin?.uppercase()?.let { isin ->
                            isin.startsWith("INE") || isin.startsWith("IN9") ||
                                isin.startsWith("INF")
                        },
                    )
                    is Interest -> IncomeEvent(
                        id = event.id.toString(),
                        date = date,
                        kind = when (assetClass) {
                            AssetClass.PPF -> IncomeKind.PPF_INTEREST
                            AssetClass.EPF -> IncomeKind.EPF_INTEREST
                            AssetClass.SGB -> IncomeKind.SGB_INTEREST
                            AssetClass.FIXED_DEPOSIT -> IncomeKind.FD_INTEREST
                            AssetClass.CASH -> IncomeKind.SAVINGS_INTEREST
                            // Interest credited inside NPS is not an
                            // annuity payout; taxed on withdrawal.
                            AssetClass.NPS -> IncomeKind.NPS_INTEREST
                            else -> IncomeKind.BOND_INTEREST
                        },
                        amount = event.amount.amount,
                        sourceName = instrument?.name.orEmpty(),
                    )
                    else -> null
                }
            }
            val incomeSummary = IncomeSummariser.summarise(incomeEvents, fy)
            val dividendsAndInterest = incomeSummary.slabTaxableTotal +
                incomeSummary.exemptTotal + incomeSummary.conditionalTotal +
                incomeSummary.specialRateTaxableTotal
            PersonTaxState(
                personId = person.id,
                personName = person.displayName,
                maskedIdentifier = data.accounts
                    .firstOrNull { it.personId == person.id && it.identifierMasked != null }
                    ?.identifierMasked,
                estimate = estimate,
                // Tax-free booking room after loss set-off; can differ
                // from the pure unused exemption in the estimate.
                effectiveHeadroom = TaxEstimator.exemptionHeadroom(mapped.lots, fy),
                harvesting = harvesting,
                dividendsAndInterest = dividendsAndInterest,
                incomeSummary = incomeSummary,
                excludedCount = mapped.excluded.size,
                worksheetCsv = Schedule112A.worksheet(mapped.lots, fy).toCsv(),
            )
        }
        return TaxUiState(
            financialYear = fy,
            currentFinancialYear = currentFy,
            isFamilyScope = scope == PanScope.Family,
            people = perPerson,
            disclaimer = TaxDisclaimer.ESTIMATE_ONLY,
            rulesCheckedDate = TaxRulesCatalog.RULES_CHECKED_DATE,
        )
    }

    fun taxSummaryCsv(state: TaxUiState): String = buildString {
        appendLine("person,masked_identifier,financial_year,realised_gains,long_term_equity,short_term_equity,other_gains,dividends_and_interest,income_slab_taxable,income_exempt,income_conditional,estimated_special_rate_tax,exemption_112a_limit,exemption_112a_used,exemption_112a_headroom")
        state.people.forEach { person ->
            appendLine(
                listOf(
                    csvCell(person.personName),
                    csvCell(person.maskedIdentifier ?: ""),
                    csvCell("FY ${state.financialYear.label}"),
                    person.realisedTotal.toPlainString(),
                    person.longTermEquity.toPlainString(),
                    person.shortTermEquity.toPlainString(),
                    person.otherGains.toPlainString(),
                    person.dividendsAndInterest.toPlainString(),
                    person.incomeSummary.slabTaxableTotal.toPlainString(),
                    person.incomeSummary.exemptTotal.toPlainString(),
                    person.incomeSummary.conditionalTotal.toPlainString(),
                    person.estimate.knownTax.toPlainString(),
                    person.estimate.exemptionLimit.toPlainString(),
                    person.estimate.exemptionUsed.toPlainString(),
                    person.estimate.exemptionHeadroom.toPlainString(),
                ).joinToString(","),
            )
        }
        appendLine("# ${state.disclaimer}")
    }

    /** Full ledger export. Masked identifiers only; unknown stays blank. */
    fun ledgerCsv(data: PortfolioData): String = buildString {
        appendLine("date,person,account_masked,instrument,type,quantity,amount_inr,source")
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        data.events
            .filter { it !is Reversal && it.id !in reversedIds }
            .sortedWith(compareBy({ it.meta.businessDate }, { it.meta.recordedAt }))
            .forEach { event ->
                val person = event.meta.personId?.let { data.peopleById[it]?.displayName } ?: ""
                val account = data.accountsById[event.meta.accountId]
                val instrument = data.instrumentsById[event.meta.instrumentId]
                val (type, quantity, amount) = when (event) {
                    is Buy -> Triple(
                        "Buy",
                        event.quantity.toPlainString(),
                        event.resolvedTotalCost?.amount?.toPlainString() ?: "",
                    )
                    is Sell -> Triple(
                        "Sell",
                        event.quantity.toPlainString(),
                        event.resolvedProceeds?.amount?.toPlainString() ?: "",
                    )
                    is Dividend -> Triple("Dividend", "", event.amount.amount.toPlainString())
                    is Interest -> Triple("Interest", "", event.amount.amount.toPlainString())
                    is Fee -> Triple("Fee", "", event.amount.amount.toPlainString())
                    is OpeningLot -> Triple(
                        "Opening lot",
                        event.quantity.toPlainString(),
                        event.resolvedTotalCost?.amount?.toPlainString() ?: "",
                    )
                    is TransferIn -> Triple(
                        "Transfer in",
                        event.quantity.toPlainString(),
                        event.resolvedTotalCost?.amount?.toPlainString() ?: "",
                    )
                    is TransferOut -> Triple(
                        "Transfer out",
                        event.quantity.toPlainString(),
                        "",
                    )
                    is Split -> Triple(
                        "Split ${event.ratioNumerator}:${event.ratioDenominator}",
                        "",
                        "",
                    )
                    is Bonus -> Triple(
                        "Bonus ${event.ratioNumerator}:${event.ratioDenominator}",
                        "",
                        "",
                    )
                    else -> Triple(event::class.simpleName ?: "Event", "", "")
                }
                appendLine(
                    listOf(
                        event.meta.businessDate?.toString() ?: "",
                        csvCell(person),
                        csvCell(account?.identifierMasked ?: ""),
                        csvCell(instrument?.name ?: ""),
                        csvCell(type),
                        quantity,
                        amount,
                        event.meta.source.name,
                    ).joinToString(","),
                )
            }
    }

    /** Spreadsheet-formula-safe cell (Chavanni export_format escape). */
    private fun csvCell(value: String): String = CsvSafety.escapeCell(value)

    // --------------------------------------------------- holding detail

    /** Composite row identity used in navigation: "instrumentId|accountId". */
    fun holdingId(row: HoldingRow): String = "${row.instrumentId}|${row.accountId}"

    /**
     * Closed (sold-to-zero) positions for [scope], latest sale first.
     * Derived from the same FIFO projection as open holdings; no stored
     * state, so it can never disagree with the ledger.
     */
    fun closedPositions(
        data: PortfolioData,
        scope: PanScope,
    ): List<ClosedPosition> =
        HoldingsProjector.project(data.events, asOf = asOf, scope = scope)
            .closedPositions

    fun holdingDetail(
        data: PortfolioData,
        familySnapshot: PortfolioSnapshot,
        holdingId: String,
    ): HoldingDetailState? {
        val parts = holdingId.split("|")
        val projection = HoldingsProjector.project(data.events, asOf = asOf, scope = PanScope.Family)
        val openRow = familySnapshot.holdings.firstOrNull { candidate ->
            candidate.instrumentId.toString() == parts.firstOrNull() &&
                (parts.size < 2 || candidate.accountId.toString() == parts[1])
        }
        // A closed position has no open row; synthesise a zero-quantity
        // row from its realised totals so its detail (events, realised
        // gain, buy-back entry) stays reachable from Holdings.
        val closed = if (openRow == null) {
            projection.closedPositions.firstOrNull { candidate ->
                candidate.key.instrumentId.toString() == parts.firstOrNull() &&
                    (parts.size < 2 || candidate.key.accountId.toString() == parts[1])
            }
        } else {
            null
        }
        val row = openRow ?: closed?.let { position ->
            val instrument = data.instrumentsById[position.key.instrumentId]
            val account = data.accountsById[position.key.accountId]
            val personId = position.key.personId ?: account?.personId
            val realisedGain = position.realisedGain
            val invested = if (position.unknownCostQuantity.signum() == 0) {
                position.costBasisKnown
            } else {
                null
            }
            HoldingRow(
                instrumentId = position.key.instrumentId,
                accountId = position.key.accountId,
                personId = personId,
                name = instrument?.name ?: "—",
                assetClass = instrument?.assetClass ?: AssetClass.OTHER,
                accountLabel = account?.label,
                personName = personId?.let { data.peopleById[it]?.displayName },
                maskedIdentifier = account?.identifierMasked,
                quantity = BigDecimal.ZERO,
                avgCost = null,
                invested = invested,
                currentPrice = null,
                marketValue = BigDecimal.ZERO,
                gain = realisedGain,
                gainPercent = if (realisedGain != null &&
                    invested != null && invested.signum() != 0
                ) {
                    realisedGain.multiply(BigDecimal(100))
                        .divide(invested, 2, java.math.RoundingMode.HALF_UP)
                } else {
                    null
                },
                dayChangeAmount = null,
                dayChangePercent = null,
                quality = position.quality,
            )
        } ?: return null
        val lots = projection.holdings
            .firstOrNull {
                it.key.instrumentId == row.instrumentId && it.key.accountId == row.accountId
            }
            ?.lots
            .orEmpty()
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val events = data.events
            .filter {
                it.meta.instrumentId == row.instrumentId &&
                    it.meta.accountId == row.accountId &&
                    it !is Reversal && it.id !in reversedIds
            }
            .sortedWith(
                compareByDescending<LedgerEvent> { it.meta.businessDate }
                    .thenByDescending { it.meta.recordedAt },
            )
        // Skipped-flow suppression: if any flow for this holding has
        // unknown amount/date, the terminal value includes value whose
        // cost never entered the series — showing that XIRR would
        // inflate the return, so it is suppressed entirely (the
        // summary left-out rule, per holding).
        // XIRR over every leg of this instrument for this person
        // (both sides of an own-account transfer), with the terminal
        // value aggregated the same way; account-filtered events
        // would suppress or distort the return when units moved.
        val instrumentEvents = data.events.filter {
            it.meta.instrumentId == row.instrumentId &&
                (row.personId == null || it.meta.personId == row.personId ||
                    it.meta.personId == null)
        }
        val instrumentRows = familySnapshot.holdings.filter {
            it.instrumentId == row.instrumentId &&
                (row.personId == null || it.personId == row.personId)
        }
        // Open but unpriced: no terminal value may be invented (never
        // zero, never priced-rows-only); XIRR is left out with a reason.
        val unpricedOpen = instrumentRows.any {
            it.marketValue == null && it.quantity.signum() > 0
        }
        val instrumentTerminal = if (unpricedOpen) {
            null
        } else {
            instrumentRows.mapNotNull { it.marketValue }
                .takeIf { it.isNotEmpty() }
                ?.fold(BigDecimal.ZERO, BigDecimal::add)
                // Fully closed: terminal value is a genuine zero.
                ?: BigDecimal.ZERO.takeIf { closed != null }
        }
        val xirrResult = instrumentTerminal?.let { terminal ->
            val extraction = Returns.cashFlows(
                instrumentEvents, terminalValue = terminal, terminalDate = asOf,
                personByAccount = data.accounts.associate { it.id to it.personId },
            )
            if (extraction.skippedUnknownCount > 0) {
                null
            } else {
                Xirr.calculate(extraction.flows)
                    as? XirrResult.Success
            }
        }
        return HoldingDetailState(
            row = row,
            lots = lots,
            events = events,
            xirrPercent = xirrResult?.rate?.times(100.0),
            xirrAnnualised = xirrResult?.annualised ?: true,
            xirrLeftOutReason = if (unpricedOpen) {
                "Left out of XIRR: no current price for this holding"
            } else {
                null
            },
            account = data.accountsById[row.accountId],
            instrument = data.instrumentsById[row.instrumentId],
            closed = closed,
        )
    }

    /**
     * Cumulative net invested (buys/opening lots in, sale proceeds out) as a
     * normalised 0f..1f series for the line chart. There is no historical
     * price series in the data layer yet, so the chart honestly shows
     * invested-over-time rather than an invented net-worth history.
     */
    fun investedSeries(
        data: PortfolioData,
        scope: PanScope,
        range: String,
        instrumentId: UUID? = null,
        accountId: UUID? = null,
    ): List<Float> {
        val windowStart = when (range) {
            "1M" -> asOf.minusDays(30)
            "6M" -> asOf.minusDays(182)
            "1Y" -> asOf.minusDays(365)
            else -> null
        }
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val dated = data.events
            .filter { event ->
                event !is Reversal && event.id !in reversedIds &&
                    scope.includes(event.meta.personId) &&
                    (instrumentId == null || event.meta.instrumentId == instrumentId) &&
                    (accountId == null || event.meta.accountId == accountId)
            }
            .mapNotNull { event ->
                val date = event.meta.businessDate ?: return@mapNotNull null
                val delta = when (event) {
                    is Buy -> event.resolvedTotalCost?.amount
                    is OpeningLot -> event.resolvedTotalCost?.amount
                    is TransferIn -> event.resolvedTotalCost?.amount
                    is Sell -> event.resolvedProceeds?.amount?.negate()
                    else -> null
                } ?: return@mapNotNull null
                date to delta
            }
            .sortedBy { it.first }
        if (dated.isEmpty()) return listOf(0f, 0f)
        var cumulative = BigDecimal.ZERO
        val points = mutableListOf<BigDecimal>()
        if (windowStart != null) {
            dated.filter { it.first.isBefore(windowStart) }
                .forEach { cumulative += it.second }
            points += cumulative
        }
        dated.filter { windowStart == null || !it.first.isBefore(windowStart) }
            .forEach { (_, delta) ->
                cumulative += delta
                points += cumulative
            }
        if (points.size < 2) points += cumulative
        val min = points.minOrNull() ?: BigDecimal.ZERO
        val max = points.maxOrNull() ?: BigDecimal.ZERO
        if (max == min) return listOf(0.5f, 0.5f)
        val span = (max - min).toDouble()
        return points.map { ((it - min).toDouble() / span).toFloat().coerceIn(0f, 1f) }
    }

    /**
     * Per-holding value history from stored prices for [instrumentId] in
     * [accountId]. Returns empty when fewer than two known value points
     * exist in the requested range so the detail screen can fall back to
     * the invested-over-time chart honestly.
     */
    fun holdingValueSeries(
        data: PortfolioData,
        instrumentId: UUID,
        accountId: UUID,
        range: String,
    ): List<ValuePoint> {
        val effectiveDate = effectiveAsOf(data.isSample)
        val holdingEvents = data.events.filter {
            it.meta.instrumentId == instrumentId && it.meta.accountId == accountId
        }
        val holdingPrices = data.priceHistory.filter { it.instrumentId == instrumentId }
        if (holdingPrices.size < 2 || holdingEvents.isEmpty()) return emptyList()
        val reversedIds = holdingEvents.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val from = when (range) {
            "1M" -> effectiveDate.minusMonths(1)
            "6M" -> effectiveDate.minusMonths(6)
            "1Y" -> effectiveDate.minusYears(1)
            "3Y" -> effectiveDate.minusYears(3)
            else -> {
                val first = holdingEvents
                    .filter { it !is Reversal && it.id !in reversedIds }
                    .mapNotNull { it.meta.businessDate }
                    .minOrNull()
                when {
                    first == null -> effectiveDate.minusYears(1)
                    first.isBefore(effectiveDate) -> first
                    else -> effectiveDate.minusDays(1)
                }
            }
        }
        val series = PortfolioAnalytics.valueSeries(
            events = holdingEvents,
            prices = holdingPrices,
            scope = PanScope.Family,
            from = from,
            to = effectiveDate,
        )
        return if (series.count { it.knownValue != null } >= 2) series else emptyList()
    }

    // ----------------------------------------------------------- import

    private val statementParser = StatementParser(PdfBoxTextExtractor(application))
    private val casPasswordStore = CasPasswordStore(application)

    private val _importState = MutableStateFlow(ImportUiState())
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    /** Persisted import history (survives restart), newest first. */
    val importBatches: StateFlow<List<ImportBatch>> = importRepository.observeBatches()
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _passwordPrompt = MutableStateFlow<PasswordPromptState?>(null)
    val passwordPrompt: StateFlow<PasswordPromptState?> = _passwordPrompt.asStateFlow()

    private val _sheetChoicePrompt = MutableStateFlow<SheetChoicePromptState?>(null)
    val sheetChoicePrompt: StateFlow<SheetChoicePromptState?> = _sheetChoicePrompt.asStateFlow()

    private val _columnMappingPrompt = MutableStateFlow<ColumnMappingPromptState?>(null)
    val columnMappingPrompt: StateFlow<ColumnMappingPromptState?> = _columnMappingPrompt.asStateFlow()

    /**
     * Single holder for everything an in-flight import is waiting
     * on (picked file, chosen sheet, mapper table, stashed
     * remember-this-mapping, saved mapping in use). One holder =
     * one clear: cancel/reset/new-pick/discard can never leave a
     * stale sheet choice or prompt state behind for the next file.
     */
    private class PendingImport {
        var file: PendingStatementFile? = null
        var selectedSheet: String? = null
        var mappingData: TabularData? = null
        var mappingSourceFileKind: String? = null
        var mappingSheetName: String? = null
        /** Remember-this-mapping, persisted only after commit. */
        var pendingSave: PendingColumnMappingSave? = null
        /** Signature of the saved mapping this preview used. */
        var usedSavedSignature: String? = null
        /** Mapping behind the current preview (for edit). */
        var previewMapping: ColumnMapping? = null
        /** Mapper dialog is editing the staged preview. */
        var editingFromPreview: Boolean = false

        fun clear() {
            file = null
            selectedSheet = null
            mappingData = null
            mappingSourceFileKind = null
            mappingSheetName = null
            pendingSave = null
            usedSavedSignature = null
            previewMapping = null
            editingFromPreview = false
        }
    }

    private val pending = PendingImport()

    /** Mapping saved by the last commit; undoing it deletes it. */
    private var committedMappingSave: CommittedColumnMappingSave? = null

    /** Saved + quarantined column mappings, newest first. */
    val savedColumnMappings: StateFlow<List<SavedColumnMappingSummary>> =
        preferences.prefs
            .map { prefs ->
                prefs.savedColumnMappings.entries
                    .sortedByDescending {
                        prefs.savedColumnMappingSavedAt[it.key] ?: 0L
                    }
                    .map { MapperLifecycle.summarize(it.key, it.value) } +
                    prefs.quarantinedColumnMappings.entries
                        .map {
                            MapperLifecycle.summarize(
                                it.key, it.value, quarantined = true,
                            )
                        }
            }
            .catchStartupError(::reportStartupError)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Forget a saved/quarantined mapping (Settings/Inbox/preview). */
    fun forgetSavedColumnMapping(signature: String) {
        if (pending.usedSavedSignature == signature) {
            pending.usedSavedSignature = null
        }
        if (pending.pendingSave?.signature == signature) {
            pending.pendingSave = null
        }
        if (committedMappingSave?.signature == signature) {
            committedMappingSave = null
        }
        _importState.update { state ->
            state.copy(
                usedSavedMappingSignature =
                    state.usedSavedMappingSignature
                        ?.takeIf { it != signature },
                pendingMappingRemember =
                    state.pendingMappingRemember &&
                        pending.pendingSave != null,
            )
        }
        safeLaunch { preferences.deleteColumnMapping(signature) }
    }

    /**
     * Rename the account label of a saved mapping (Settings list
     * edit). The mapping answers are untouched; the label is
     * PAN-stripped before it is stored again.
     */
    fun renameSavedColumnMapping(signature: String, accountName: String) {
        safeLaunch {
            val encoded = preferences.prefs.first()
                .savedColumnMappings[signature] ?: return@safeLaunch
            val summary = MapperLifecycle.summarize(signature, encoded)
            val mapping = summary.mapping ?: return@safeLaunch
            preferences.saveColumnMapping(
                signature,
                MapperLifecycle.encodeForSave(
                    mapping.copy(accountName = accountName.trim()),
                ),
            )
        }
    }

    /** Clear every prompt and all pending import state at once. */
    private fun clearPendingImport() {
        pending.clear()
        _passwordPrompt.value = null
        _sheetChoicePrompt.value = null
        _columnMappingPrompt.value = null
    }

    private val _hasSavedCasPassword = MutableStateFlow(casPasswordStore.hasSavedPassword())
    val hasSavedCasPassword: StateFlow<Boolean> = _hasSavedCasPassword.asStateFlow()

    /** Picked file awaiting a password; bytes live only in memory. */

    private data class PendingStatementFile(
        val bytes: ByteArray,
        val fileName: String?,
        val mimeType: String?,
    )

    /**
     * Import a picked statement file: read bytes via ContentResolver,
     * detect format by content, parse on IO, classify against the live
     * ledger, and land in PREVIEW for review. Encrypted PDFs try the
     * remembered password first, then prompt. Any failure writes
     * nothing and surfaces a plain-language message.
     */
    fun importPickedFile(uri: android.net.Uri) {
        // Double-pick guard: a second pick while reading (or while
        // a prompt from the previous file is still being answered
        // through a busy submit) must not race the first.
        if (_importState.value.busy) return
        if (_passwordPrompt.value?.busy == true ||
            _sheetChoicePrompt.value?.busy == true ||
            _columnMappingPrompt.value?.busy == true
        ) {
            return
        }
        // New pick: clear every stale prompt/pending state from
        // the previous file (sheet choice, mapper table, stashed
        // remember-this-mapping) before reading the new one.
        clearPendingImport()
        _importState.value = ImportUiState(busy = true)
        viewModelScope.launch {
            try {
                val picked = withContext(Dispatchers.IO) { readPickedFile(uri) }
                pending.file = picked
                tryParsePending(password = null, useSavedPassword = true)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: StatementImportException) {
                clearPendingImport()
                // Staged, plain-language read failure (too large,
                // permission lost, unreadable stream) — show it as
                // written instead of flattening it to a generic line.
                _importState.value = ImportUiState(
                    message = error.message?.takeIf { it.isNotBlank() }
                        ?: "That file could not be read (stage: read). " +
                        "Pick the original statement file and try again. " +
                        "Nothing was added.",
                )
            } catch (error: SecurityException) {
                clearPendingImport()
                _importState.value = ImportUiState(
                    message = "Homefolio no longer has permission to " +
                        "read that file (stage: read). Pick the " +
                        "statement file again and try again. " +
                        "Nothing was added.",
                )
            } catch (error: Exception) {
                clearPendingImport()
                _importState.value = ImportUiState(
                    message = "That file could not be read (stage: read). " +
                        "Pick the original statement file and try again. " +
                        "Nothing was added.",
                )
            }
        }
    }

    /** Password dialog submitted; wrong password re-prompts, writes nothing. */
    fun submitImportPassword(password: CharArray, remember: Boolean) {
        val prompt = _passwordPrompt.value ?: run { password.fill('\u0000'); return }
        if (prompt.busy) {
            // Double-submit guard.
            password.fill('\u0000')
            return
        }
        _passwordPrompt.value = prompt.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val parsed = tryParsePending(password = password, useSavedPassword = false)
                if (parsed && remember) {
                    // save() reports failure as false instead of
                    // throwing; honour it — claiming a password is
                    // remembered when the keystore write failed would
                    // strand the user at the next import.
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { casPasswordStore.save(password) }
                            .getOrDefault(false)
                    }
                    if (saved) {
                        _hasSavedCasPassword.value = true
                    } else {
                        _hasSavedCasPassword.value =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    casPasswordStore.hasSavedPassword()
                                }.getOrDefault(false)
                            }
                        _importState.update { state ->
                            val note = "The statement opened, but the " +
                                "password could not be remembered on " +
                                "this phone. You can enter it again " +
                                "next time."
                            state.copy(
                                message = listOfNotNull(state.message, note)
                                    .joinToString(" "),
                            )
                        }
                    }
                }
            } finally {
                password.fill('\u0000')
            }
        }
    }

    fun cancelPasswordPrompt() {
        clearPendingImport()
        _importState.value = ImportUiState(message = "Import cancelled. Nothing was added.")
    }

    fun submitSelectedSheet(sheetName: String) {
        val prompt = _sheetChoicePrompt.value ?: return
        if (prompt.busy) return // double-submit guard
        val picked = pending.file ?: run { clearPendingImport(); return }
        // Sheet validation: only a sheet the picker actually
        // listed, with content, may be chosen. An empty sheet is
        // refused in place instead of failing the parse later.
        val chosen = prompt.sheets.firstOrNull { it.name == sheetName }
        if (chosen == null) {
            _sheetChoicePrompt.value = prompt.copy(
                error = "That sheet is not in this workbook. Choose one of the sheets listed.",
            )
            return
        }
        if (!chosen.hasContent) {
            _sheetChoicePrompt.value = prompt.copy(
                error = "That sheet is empty. Choose a sheet with statement rows.",
            )
            return
        }
        pending.selectedSheet = sheetName
        _sheetChoicePrompt.value = prompt.copy(busy = true, error = null)
        _importState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            pending.file = picked
            val done = tryParsePending(password = null, useSavedPassword = true)
            if (done) _sheetChoicePrompt.value = null
        }
    }

    fun cancelSheetChoice() {
        clearPendingImport()
        _importState.value = ImportUiState(message = "Import cancelled. Nothing was added.")
    }

    fun updateColumnMappingField(index: Int, field: MappedField) {
        _columnMappingPrompt.update { prompt ->
            if (prompt == null || prompt.busy ||
                index !in prompt.fields.indices
            ) {
                return@update prompt
            }
            val next = prompt.fields.toMutableList()
            next[index] = field
            prompt.copy(fields = next, error = null)
        }
    }

    fun updateColumnMappingFileKind(fileKind: MappedFileKind) {
        _columnMappingPrompt.update {
            if (it == null || it.busy) it
            else it.copy(fileKind = fileKind, error = null)
        }
    }

    fun updateColumnMappingTypeSource(typeSource: TypeSource) {
        _columnMappingPrompt.update {
            if (it == null || it.busy) it
            else it.copy(typeSource = typeSource, error = null)
        }
    }

    fun updateColumnMappingDateOrder(dateOrder: DateOrder) {
        _columnMappingPrompt.update {
            if (it == null || it.busy) it
            else it.copy(dateOrder = dateOrder, error = null)
        }
    }

    fun updateColumnMappingAmountBasis(amountBasis: AmountBasis) {
        _columnMappingPrompt.update {
            if (it == null || it.busy) it
            else it.copy(amountBasis = amountBasis, error = null)
        }
    }

    fun updateColumnMappingAccountName(accountName: String) {
        _columnMappingPrompt.update {
            if (it == null || it.busy) it
            else it.copy(accountName = accountName, error = null)
        }
    }

    /**
     * Mapper submitted. [remember] is opt-in (dialog default off)
     * and only stashes the mapping: it is persisted after the
     * reviewed import commits, dropped if the preview is
     * discarded, and deleted again if that commit is undone.
     * [acknowledgedNeedsReview] is the user's explicit answer to
     * blocking questions the dialog cannot answer directly (type
     * words, instruments, charges) — those are never silently
     * defaulted; without acknowledgement the dialog stays open
     * listing them.
     */
    fun submitColumnMapping(
        remember: Boolean,
        acknowledgedNeedsReview: Boolean = false,
    ) {
        val prompt = _columnMappingPrompt.value ?: return
        if (prompt.busy) return // double-submit guard
        val picked = pending.file ?: run { clearPendingImport(); return }
        val data = pending.mappingData ?: run { clearPendingImport(); return }
        if (!prompt.canSubmit) {
            _columnMappingPrompt.value = prompt.copy(
                error = prompt.missingAnswerMessage(),
            )
            return
        }
        val mapping = (prompt.baseMapping ?: ColumnMapping(
            fields = prompt.fields,
        )).copy(
            fields = prompt.fields,
            fileKind = prompt.fileKind,
            typeSource = prompt.typeSource,
            dateOrder = prompt.dateOrder,
            amountBasis = prompt.amountBasis,
            columns = data.headers,
            sourceFileKind = prompt.sourceFileKind,
            sheet = prompt.sheetName,
            accountName = prompt.accountName.trim(),
            usedSavedMapping = false,
            dateOrderFromSaved = false,
        )
        _columnMappingPrompt.value = prompt.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val analysis = withContext(Dispatchers.IO) {
                    ColumnMapper.analyze(data, mapping)
                }
                if (analysis.errors.isNotEmpty()) {
                    _columnMappingPrompt.value = prompt.copy(
                        busy = false,
                        questions = analysis.questions,
                        error = analysis.errors.joinToString(" "),
                    )
                    return@launch
                }
                val answerable = analysis.questions.blockingAnswerable()
                if (answerable.isNotEmpty()) {
                    _columnMappingPrompt.value = prompt.copy(
                        busy = false,
                        questions = analysis.questions,
                        requiresDateOrder = prompt.requiresDateOrder ||
                            answerable.any {
                                it.kind == MappingQuestionKind.DATE_ORDER
                            },
                        requiresAmountBasis = prompt.requiresAmountBasis ||
                            answerable.any {
                                it.kind == MappingQuestionKind.AMOUNT_BASIS
                            },
                        requiresAccountName = prompt.requiresAccountName ||
                            answerable.any {
                                it.kind == MappingQuestionKind.ACCOUNT_NAME
                            },
                        error = answerable.joinToString(" ") { it.message },
                    )
                    return@launch
                }
                val needsAck =
                    analysis.questions.blockingNeedsAcknowledgement()
                if (needsAck.isNotEmpty() && !acknowledgedNeedsReview) {
                    _columnMappingPrompt.value = prompt.copy(
                        busy = false,
                        questions = analysis.questions,
                        needsAcknowledgement = true,
                        error = "Some rows need your review before they " +
                            "can be added. Tick the acknowledgement " +
                            "below to see them in the preview, or " +
                            "cancel and add those rows manually.",
                    )
                    return@launch
                }
                val parsed = withContext(Dispatchers.IO) {
                    ColumnMapper.parse(data, mapping)
                }
                if (parsed.transactions.isEmpty() && parsed.holdings.isEmpty()) {
                    _columnMappingPrompt.value = prompt.copy(
                        busy = false,
                        questions = analysis.questions,
                        error = parsed.warnings.firstOrNull()
                            ?: "No rows matched with those columns. Check Date, Name/ISIN/Symbol, Quantity, and Price/Amount.",
                    )
                    return@launch
                }
                // Stash, do not save: persistence waits for commit.
                val signature = ColumnMapper.signature(
                    prompt.sourceFileKind, data.headers,
                )
                pending.pendingSave = if (remember) {
                    PendingColumnMappingSave(
                        signature = signature,
                        encoded = MapperLifecycle.encodeForSave(mapping),
                    )
                } else {
                    null
                }
                pending.usedSavedSignature =
                    if (prompt.editingSaved) signature else null
                pending.previewMapping = mapping
                pending.editingFromPreview = false
                val fileHash = StatementFormatDetector.sha256Hex(picked.bytes)
                val alreadyImported = importBatches.value.any {
                    it.fileHash == fileHash &&
                        it.status == ImportBatchStatus.COMMITTED
                }
                val warnings = buildList {
                    if (needsAck.isNotEmpty()) {
                        add(
                            "Rows needing review: " +
                                needsAck.joinToString(" ") { it.message },
                        )
                    }
                    addAll(parsed.warnings)
                }
                stageParsedPreview(
                    parsed.copy(warnings = warnings),
                    picked, fileHash, alreadyImported,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _columnMappingPrompt.value = prompt.copy(
                    busy = false,
                    error = com.homefolio.ingest.maskPansInText(
                        e.message ?: "Could not parse with those column choices.",
                    ),
                )
            }
        }
    }

    fun cancelColumnMapping() {
        if (pending.editingFromPreview) {
            // Editing the staged preview: cancelling returns to
            // the preview untouched, it does not discard it.
            pending.editingFromPreview = false
            _columnMappingPrompt.value = null
            return
        }
        clearPendingImport()
        _importState.value = ImportUiState(message = "Import cancelled. Nothing was added.")
    }

    /**
     * Manual-entry escape from the mapper/sheet dialogs: abandon
     * the file import (nothing saved, nothing added) so the user
     * can add the holding by hand instead.
     */
    fun abandonImportForManualEntry() {
        clearPendingImport()
        _importState.value = ImportUiState(
            message = "Import cancelled. Nothing was added. " +
                "Add the holding manually from Holdings.",
        )
    }

    /**
     * Edit the column mapping behind the staged preview (preview
     * banner). Reopens the mapper pre-filled; submitting restages
     * the preview, cancelling returns to it.
     */
    fun editPreviewColumnMapping() {
        val state = _importState.value
        if (state.phase != ImportPhase.PREVIEW || state.busy) return
        val data = pending.mappingData ?: return
        val picked = pending.file ?: return
        val mapping = pending.previewMapping ?: return
        val analysis = ColumnMapper.analyze(data, mapping)
        pending.editingFromPreview = true
        _columnMappingPrompt.value = mappingPromptState(
            picked = picked,
            data = data,
            sourceFileKind = pending.mappingSourceFileKind
                ?: mapping.sourceFileKind ?: "csv",
            sheetName = pending.mappingSheetName ?: mapping.sheet,
            mapping = mapping,
            analysisQuestions = analysis.questions,
            notice = "Editing the column mapping for this preview. " +
                "Submitting restages the preview; cancelling keeps it.",
            editingSaved = pending.usedSavedSignature != null ||
                pending.pendingSave != null,
        )
    }

    private fun mappingPromptState(
        picked: PendingStatementFile,
        data: TabularData,
        sourceFileKind: String,
        sheetName: String?,
        mapping: ColumnMapping,
        analysisQuestions: List<MappingQuestion>,
        notice: String? = null,
        editingSaved: Boolean = false,
    ): ColumnMappingPromptState {
        val sampleRow = data.rows.firstOrNull()?.fields.orEmpty()
        fun blocking(kind: MappingQuestionKind) =
            analysisQuestions.any { it.blocking && it.kind == kind }
        return ColumnMappingPromptState(
            fileName = sanitizeFileName(picked.fileName) ?: "Statement file",
            sourceFileKind = sourceFileKind,
            sheetName = sheetName,
            headers = data.headers,
            sampleValues = data.headers.indices.map { idx ->
                sampleRow.getOrNull(idx).orEmpty().take(64)
            },
            fields = mapping.fields,
            // Required answers are never silently defaulted: a
            // value is pre-filled only when analysis proved it or
            // a saved/edited mapping answered it; otherwise the
            // chip starts unselected and blocks submit.
            fileKind = mapping.fileKind,
            typeSource = mapping.typeSource,
            dateOrder = mapping.dateOrder,
            amountBasis = mapping.amountBasis,
            accountName = mapping.accountName,
            questions = analysisQuestions,
            notice = notice,
            requiresDateOrder = blocking(MappingQuestionKind.DATE_ORDER),
            requiresAmountBasis = blocking(MappingQuestionKind.AMOUNT_BASIS),
            requiresAccountName = blocking(MappingQuestionKind.ACCOUNT_NAME),
            editingSaved = editingSaved,
            baseMapping = mapping,
        )
    }

    private suspend fun tryAutoMapOrPrompt(
        picked: PendingStatementFile,
        fileHash: String,
        alreadyImported: Boolean,
    ): Boolean {
        val extracted = withContext(Dispatchers.IO) {
            statementParser.extractTabularForMapping(
                picked.bytes, picked.fileName, picked.mimeType, pending.selectedSheet,
            )
        } ?: return false
        val (data, sourceFileKind, sheetName) = extracted
        pending.mappingData = data
        pending.mappingSourceFileKind = sourceFileKind
        pending.mappingSheetName = sheetName
        val signature = ColumnMapper.signature(sourceFileKind, data.headers)
        val savedEncoded = preferences.prefs.first().savedColumnMappings[signature]
        var notice: String? = null
        var prefill: ColumnMapping? = null
        if (savedEncoded != null) {
            when (
                val verdict = MapperLifecycle.validateSavedMapping(
                    savedEncoded, data.headers, sourceFileKind,
                )
            ) {
                is SavedMappingVerdict.Valid -> {
                    val savedParsed = withContext(Dispatchers.IO) {
                        runCatching {
                            ColumnMapper.parseWithSavedMapping(
                                data = data,
                                saved = listOf(
                                    SavedColumnMapping(
                                        id = 1L,
                                        importFileId = null,
                                        fileKind = sourceFileKind,
                                        columns = data.headers,
                                        signature = signature,
                                        mapping = verdict.mapping,
                                        createdAt = "",
                                        committed = true,
                                    ),
                                ),
                                sourceFileKind = sourceFileKind,
                            )
                        }.getOrNull()
                    }
                    if (savedParsed != null &&
                        (savedParsed.transactions.isNotEmpty() ||
                            savedParsed.holdings.isNotEmpty())
                    ) {
                        pending.usedSavedSignature = signature
                        pending.previewMapping = verdict.mapping.copy(
                            columns = data.headers,
                            sourceFileKind = sourceFileKind,
                            sheet = sheetName,
                        )
                        stageParsedPreview(
                            savedParsed.copy(
                                warnings = listOf(
                                    "Used your saved column mapping for this format.",
                                ) + savedParsed.warnings,
                            ),
                            picked, fileHash, alreadyImported,
                        )
                        return true
                    }
                    // Valid mapping, but it reads no rows from this
                    // file: offer the mapper pre-filled rather than
                    // failing silently.
                    prefill = verdict.mapping
                    notice = "Your saved mapping for this format read " +
                        "no rows from this file. Check the columns below."
                }
                is SavedMappingVerdict.Incomplete -> {
                    prefill = verdict.mapping
                    notice = verdict.reason
                }
                is SavedMappingVerdict.Malformed -> {
                    // Quarantine the unreadable entry (visible in
                    // Settings/Inbox, never applied again) and
                    // offer the mapper for this file.
                    runCatching {
                        preferences.quarantineColumnMapping(signature)
                    }
                    notice = "Your saved mapping for this format was " +
                        "unreadable (${verdict.reason}), so it has " +
                        "been quarantined and will not be used again. " +
                        "Match the columns below; you can forget the " +
                        "quarantined entry in Settings."
                }
            }
        }
        val base = prefill?.copy(
            columns = data.headers,
            sourceFileKind = sourceFileKind,
            sheet = sheetName,
        ) ?: ColumnMapper.defaultMapping(data).copy(
            sourceFileKind = sourceFileKind,
            sheet = sheetName,
        )
        val analysis = ColumnMapper.analyze(data, base)
        _importState.update { it.copy(busy = false) }
        _passwordPrompt.value = null
        _sheetChoicePrompt.value = null
        _columnMappingPrompt.value = mappingPromptState(
            picked = picked,
            data = data,
            sourceFileKind = sourceFileKind,
            sheetName = sheetName,
            mapping = analysis.mapping,
            analysisQuestions = analysis.questions,
            notice = notice,
            editingSaved = prefill != null,
        )
        return true
    }

    private suspend fun stageParsedPreview(
        result: ParseResult,
        picked: PendingStatementFile,
        fileHash: String,
        alreadyImported: Boolean,
    ): Boolean {
        val current = awaitCurrent()
        val existing = existingTransactions(current)
        val preview = buildPreview(
            result = result,
            fileName = picked.fileName,
            existing = existing,
        )
        val resolver = StatementIdentityResolver(current, preview.source)
        preview.transactions.forEach { resolver.resolve(it.transaction) }
        preview.holdings.forEach { resolver.resolve(it) }
        // Prompts close, but the pending file/table/mapping are
        // retained while the preview is staged so the banner can
        // edit or forget the mapping; commit/discard/reset clear
        // the whole holder. A non-mapper preview retains nothing.
        if (pending.previewMapping == null) {
            pending.clear()
        } else {
            pending.selectedSheet = null
            pending.editingFromPreview = false
        }
        _passwordPrompt.value = null
        _sheetChoicePrompt.value = null
        _columnMappingPrompt.value = null
        val reviewRows = needsReviewRows(preview, resolver)
        val existingById = existing.associateBy { it.id }
        _importState.value = ImportUiState(
            preview = preview,
            phase = ImportPhase.PREVIEW,
            resolver = resolver,
            fileHash = fileHash,
            needsReview = reviewRows,
            reviewEdits = reviewRows.associate {
                it.index to NeedsReviewEdit.from(it.transaction)
            },
            conflictExisting = preview.transactions.mapNotNull { row ->
                val conflict = row.classification
                    as? Classification.Conflict ?: return@mapNotNull null
                existingById[conflict.existingId]
                    ?.let { row.index to it }
            }.toMap(),
            message = if (alreadyImported) {
                "You have imported this exact file before. " +
                    "Rows already in your ledger are marked Duplicate."
            } else {
                null
            },
            usedSavedMappingSignature = pending.usedSavedSignature,
            pendingMappingRemember = pending.pendingSave != null,
            canEditMapping = pending.previewMapping != null &&
                pending.mappingData != null && pending.file != null,
        )
        return true
    }

    fun deleteSavedCasPassword() {
        safeLaunch {
            withContext(Dispatchers.IO) { casPasswordStore.delete() }
            _hasSavedCasPassword.value = false
        }
    }

    /**
     * Read the picked file's bytes. Every failure is a staged
     * [StatementImportException] with a plain message: the picker
     * grant can expire (SecurityException), some providers return a
     * null stream or a cursor without the display-name column, and
     * an oversized pick must say so instead of dying on a require().
     */
    private suspend fun readPickedFile(uri: android.net.Uri): PendingStatementFile {
        val resolver = getApplication<Application>().contentResolver
        var displayName: String? = null
        try {
            resolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                // Guard the column: providers are not obliged to
                // return DISPLAY_NAME, and getString(0) on a cursor
                // without it (or with a different first column)
                // crashes or mislabels the file.
                val nameColumn = cursor.getColumnIndex(
                    android.provider.OpenableColumns.DISPLAY_NAME,
                )
                if (nameColumn >= 0 && cursor.moveToFirst()) {
                    displayName = runCatching {
                        cursor.getString(nameColumn)
                    }.getOrNull()
                }
            }
        } catch (error: SecurityException) {
            throw StatementImportException(
                ImportStage.READ,
                "Homefolio no longer has permission to read that " +
                    "file (stage: read). Pick the statement file " +
                    "again and try again. Nothing was added.",
                error,
            )
        } catch (error: Exception) {
            // A name lookup failure must not block the import; the
            // format is detected from content, not the file name.
            displayName = null
        }
        val bytes = try {
            val input = resolver.openInputStream(uri)
                ?: throw StatementImportException(
                    ImportStage.READ,
                    "That file could not be opened (stage: read). " +
                        "It may have moved, or the app that shared " +
                        "it is no longer available. Pick the " +
                        "original statement file and try again. " +
                        "Nothing was added.",
                )
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read < 0) break
                    if (out.size() + read > MAX_STATEMENT_BYTES) {
                        throw StatementImportException(
                            ImportStage.READ,
                            "That file is larger than " +
                                "${MAX_STATEMENT_BYTES / (1024 * 1024)} MB " +
                                "(stage: read), so it is unlikely to " +
                                "be a statement. Pick the original " +
                                "statement attachment and try again. " +
                                "Nothing was added.",
                        )
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (error: StatementImportException) {
            throw error
        } catch (error: SecurityException) {
            throw StatementImportException(
                ImportStage.READ,
                "Homefolio no longer has permission to read that " +
                    "file (stage: read). Pick the statement file " +
                    "again and try again. Nothing was added.",
                error,
            )
        } catch (error: Exception) {
            throw StatementImportException(
                ImportStage.READ,
                "That file could not be read (stage: read). Pick " +
                    "the original statement file and try again. " +
                    "Nothing was added.",
                error,
            )
        }
        val mimeType = runCatching { resolver.getType(uri) }.getOrNull()
        return PendingStatementFile(bytes, displayName, mimeType)
    }

    /**
     * Parse [pending.file]; returns true when a preview (or a definitive
     * parse error) was produced, false when a password is still needed.
     */
    private suspend fun tryParsePending(
        password: CharArray?,
        useSavedPassword: Boolean,
    ): Boolean {
        val picked = pending.file ?: return false
        val fileHash = StatementFormatDetector.sha256Hex(picked.bytes)
        val alreadyImported = importBatches.value.any {
            it.fileHash == fileHash && it.status == ImportBatchStatus.COMMITTED
        }
        // Reactive saved-password retry (Chavanni preview.py
        // _run_with_saved_pdf_passwords): parse first, and only on
        // a password demand try the remembered CAS password. The
        // old flow loaded it proactively only when the encryption
        // sniff fired, so an encrypted CAS inside a ZIP (or a PDF
        // whose /Encrypt marker the sniff missed) prompted despite
        // a saved password. parseWithSavedPasswords wipes the
        // loaded array; a supplied-but-wrong password never falls
        // through to the saved one.
        var savedPasswordTried = false
        try {
            val result = withContext(Dispatchers.IO) {
                statementParser.parseWithSavedPasswords(
                    picked.bytes, picked.fileName, picked.mimeType,
                    password,
                    selectedSheet = pending.selectedSheet,
                ) {
                    if (!useSavedPassword) {
                        emptyList()
                    } else {
                        val saved = casPasswordStore.load()
                        savedPasswordTried = saved != null
                        listOfNotNull(saved)
                    }
                }
            }
            if (result.transactions.isEmpty() && result.holdings.isEmpty()) {
                // Before giving up on an unrecognised CSV/XLSX, check saved
                // column mappings or offer the interactive Column Mapper UI.
                if (result.source == SourceKind.UNKNOWN &&
                    tryAutoMapOrPrompt(picked, fileHash, alreadyImported)
                ) {
                    return true
                }
                clearPendingImport()
                _importState.value = ImportUiState(
                    message = result.warnings.firstOrNull()
                        ?: "No transactions or holdings were recognised in that file. " +
                        "Check it is a detailed CAS or broker statement export.",
                )
                return true
            }
            return stageParsedPreview(result, picked, fileHash, alreadyImported)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: SheetChoiceRequiredException) {
            _importState.update { it.copy(busy = false) }
            _passwordPrompt.value = null
            _columnMappingPrompt.value = null
            _sheetChoicePrompt.value = SheetChoicePromptState(
                fileName = sanitizeFileName(picked.fileName) ?: "Statement workbook",
                sheets = error.sheets,
                message = error.message ?: "Choose which sheet to read from this workbook.",
            )
            return false
        } catch (error: WrongPdfPasswordException) {
            _importState.update { it.copy(busy = false) }
            _sheetChoicePrompt.value = null
            _columnMappingPrompt.value = null
            _passwordPrompt.value = PasswordPromptState(
                fileName = sanitizeFileName(picked.fileName) ?: "Statement PDF",
                error = if (password != null || savedPasswordTried) {
                    "That password did not open the statement. " +
                        "$CAS_PASSWORD_HINT Nothing was added."
                } else {
                    null
                },
                busy = false,
            )
            return false
        } catch (error: StatementImportException) {
            // The parser already wrote a staged, actionable message
            // (empty file, web page saved instead of attachment,
            // password-protected ZIP, unreadable spreadsheet...).
            // Surface it verbatim; a generic line would throw away
            // the one clue the user can act on.
            clearPendingImport()
            _importState.value = ImportUiState(
                message = error.message?.takeIf { it.isNotBlank() }
                    ?: "That statement could not be read " +
                    "(stage: ${error.stage.name.lowercase()}). Check " +
                    "it is a supported CAMS, KFintech, MFCentral, " +
                    "NSDL, CDSL or broker statement, then try " +
                    "again. Nothing was added.",
            )
            return true
        } catch (error: PdfExtractionException) {
            // Wrong-password is handled above; this is the staged
            // extraction/decrypt failure (unsupported encryption,
            // corrupt PDF, permissions block, reader failed to
            // start), whose message names its stage already.
            clearPendingImport()
            _importState.value = ImportUiState(
                message = error.message?.takeIf { it.isNotBlank() }
                    ?: "That PDF could not be read (stage: extract). " +
                    "Download the original statement attachment " +
                    "and pick that file. Nothing was added.",
            )
            return true
        } catch (error: Exception) {
            clearPendingImport()
            _importState.value = ImportUiState(
                message = "That statement could not be read " +
                    "(stage: parse). Check it is a supported CAMS, " +
                    "KFintech, MFCentral, NSDL, CDSL or broker " +
                    "statement, then try again. Nothing was added.",
            )
            return true
        }
    }

    /** Per-row conflict decision: keep existing / keep both / replace. */
    fun setConflictChoice(index: Int, choice: RowConflictChoice) {
        _importState.update {
            it.copy(conflictChoices = it.conflictChoices + (index to choice))
        }
    }

    fun applyConflictChoiceToAll(choice: RowConflictChoice) {
        _importState.update { state ->
            val conflicts = state.preview?.transactions
                ?.filter { it.classification is Classification.Conflict }
                ?.map { it.index } ?: emptyList()
            state.copy(
                conflictChoices = state.conflictChoices +
                    conflicts.associateWith { choice },
            )
        }
    }

    /**
     * Answer the depository question for one partly-settled row:
     * [add] true imports the unmatched remainder, false skips it.
     * Only partly-settled rows qualify; anything else is ignored
     * rather than recorded as a stale answer that blocks commit.
     */
    fun setSettledRemainderAnswer(index: Int, add: Boolean) {
        _importState.update { state ->
            if (state.phase != ImportPhase.PREVIEW || state.busy) {
                return@update state
            }
            val row = state.preview?.transactions
                ?.firstOrNull { it.index == index }
                ?: return@update state
            val classification = row.classification
                as? Classification.Settled ?: return@update state
            if (classification.fullySettled) return@update state
            state.copy(
                settledRemainderAnswers =
                    state.settledRemainderAnswers + (index to add),
            )
        }
    }

    /** Edit / include / exclude one needs-review row. */
    fun setReviewEdit(index: Int, edit: NeedsReviewEdit) {
        _importState.update {
            it.copy(reviewEdits = it.reviewEdits + (index to edit))
        }
    }

    fun excludeAllNeedsReview() {
        _importState.update { state ->
            state.copy(
                reviewEdits = state.reviewEdits +
                    state.needsReview.associate { row ->
                        val edit = state.reviewEdits[row.index]
                            ?: NeedsReviewEdit.from(row.transaction)
                        row.index to edit.copy(included = false)
                    },
            )
        }
    }

    /**
     * Reject / un-reject one normal new row in review. Only plain
     * [Classification.New] rows that need no review answer qualify:
     * duplicates never insert anyway, conflicts follow their
     * keep-existing/keep-both/replace choice, and needs-review rows
     * have their own include toggle on the edit. The excluded set
     * flows to commit through [ImportCommitOptions.excludedIndexes]
     * (via [ImportUiState.excludedIndexes]), which the repository
     * already honours in its row plan.
     */
    fun toggleRowExcluded(index: Int) {
        _importState.update { state ->
            if (state.phase != ImportPhase.PREVIEW || state.busy) {
                return@update state
            }
            val row = state.preview?.transactions
                ?.firstOrNull { it.index == index }
                ?: return@update state
            if (row.classification !is Classification.New ||
                state.needsReview.any { it.index == index }
            ) {
                return@update state
            }
            state.copy(
                excludedRowIndexes = if (index in state.excludedRowIndexes) {
                    state.excludedRowIndexes - index
                } else {
                    state.excludedRowIndexes + index
                },
            )
        }
    }

    /**
     * Commit the reviewed preview in one Room transaction. Duplicates
     * are skipped; each conflict follows its per-row choice (undecided
     * keeps the existing row); needs-review rows insert only with a
     * valid edit. Undo reverses exactly what this batch inserted and
     * restores any row a replace decision reversed.
     */
    fun commitImport() {
        val state = _importState.value
        val preview = state.preview ?: return
        val resolver = state.resolver ?: return
        if (state.phase != ImportPhase.PREVIEW || state.busy) return
        _importState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                // Refuse before any write when the plan is blocked:
                // unanswered depository remainder, or a duplicate /
                // replace target that has left the active ledger
                // since preview (currentExistingIds). The Room
                // repository re-checks inside its transaction; this
                // check exists so the user sees the full blocker
                // text, not a truncated commit-stage error.
                val current = awaitCurrent()
                val reversedIds = current.events
                    .filterIsInstance<Reversal>()
                    .map { it.reversesEventId }.toSet()
                val currentExistingIds = current.events
                    .filter { it !is Reversal && it.id !in reversedIds }
                    .map { it.id }.toSet()
                val plan = planImportRows(
                    preview, state.conflictChoices,
                    excludedIndexes = state.excludedIndexes,
                    currentExistingIds = currentExistingIds,
                    settledRemainderIndexes =
                        state.settledRemainderIndexes,
                )
                if (plan.blockers.isNotEmpty()) {
                    _importState.update {
                        it.copy(
                            busy = false,
                            message = plan.blockers.joinToString(" ") +
                                " Nothing was added.",
                        )
                    }
                    return@launch
                }
                val batch = importRepository.preview(preview, resolver)
                val result = importRepository.commit(
                    batch.id,
                    ImportCommitOptions(
                        fileHash = state.fileHash,
                        conflictChoices = state.conflictChoices,
                        reviewEdits = state.reviewEdits,
                        excludedIndexes = state.excludedIndexes,
                        settledRemainderIndexes =
                            state.settledRemainderIndexes,
                    ),
                )
                if (data.value.isSample) preferences.setIsSample(false)
                preferences.setOnboarded(onboarded = true, isSample = false)
                // Save-after-commit: the stashed remember-this-
                // mapping is persisted only now that the import
                // has committed. Undoing this batch deletes it.
                var mappingSaveNote: String? = null
                val pendingSave = pending.pendingSave
                val encodedToSave =
                    pendingSave?.encodedToPersistOnCommit(true)
                if (pendingSave != null && encodedToSave != null) {
                    val savedOk = runCatching {
                        preferences.saveColumnMapping(
                            pendingSave.signature, encodedToSave,
                            savedByBatchId = result.batch.id.toString(),
                        )
                    }.isSuccess
                    if (savedOk) {
                        committedMappingSave = CommittedColumnMappingSave(
                            signature = pendingSave.signature,
                            batchId = result.batch.id,
                        )
                        mappingSaveNote =
                            "Column mapping remembered for this format. " +
                            "Forget it any time in Settings."
                    } else {
                        mappingSaveNote =
                            "The import was added, but the column " +
                            "mapping could not be remembered on this phone."
                    }
                }
                clearPendingImport()
                _importState.value = state.copy(
                    phase = ImportPhase.COMMITTED,
                    batch = result.batch,
                    commitResult = result,
                    busy = false,
                    // Show every skip reason, not just the first:
                    // needs-review rows must not hide conflicts (or
                    // the reverse), or the committed counts cannot
                    // be checked against the approved preview.
                    message = listOfNotNull(
                        mappingSaveNote,
                        result.needsReviewSkipped.takeIf { it > 0 }?.let {
                            "$it " + if (it == 1) {
                                "row needs review and was not added."
                            } else {
                                "rows need review and were not added."
                            }
                        },
                        result.conflictsSkipped.takeIf { it > 0 }?.let {
                            "$it " + if (it == 1) {
                                "conflict kept the existing ledger row."
                            } else {
                                "conflicts kept the existing ledger row."
                            }
                        },
                        // Until the repository populates
                        // supersededCount, the review plan the user
                        // approved is the honest count.
                        maxOf(result.supersededCount, state.supersededCount)
                            .takeIf { it > 0 }?.let {
                                "$it earlier statement " +
                                    if (it == 1) {
                                        "row was superseded by a " +
                                            "corrected row and was " +
                                            "not added."
                                    } else {
                                        "rows were superseded by " +
                                            "corrected rows and were " +
                                            "not added."
                                    }
                            },
                    ).joinToString(" ").ifEmpty { null },
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _importState.update {
                    // Surface the real (PAN-masked) cause: a generic
                    // retry message hid a deterministic commit bug
                    // behind endless identical failures.
                    val cause = com.homefolio.ingest.maskPansInText(
                        error.message ?: error.javaClass.simpleName,
                    ).take(200)
                    it.copy(
                        busy = false,
                        message = "Those transactions could not be added " +
                            "(stage: commit: $cause). Nothing was changed.",
                    )
                }
            }
        }
    }

    /** Append-only undo of the just-committed batch. */
    fun undoImport() {
        val batch = _importState.value.batch ?: return
        undoImportBatch(batch.id)
    }

    /** Undo any committed batch from Inbox history (works after restart). */
    fun undoImportBatch(batchId: UUID) {
        if (_importState.value.busy) return
        _importState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                val undone = importRepository.undo(batchId)
                // Undo deletes the mapping this batch saved. The
                // signature->batch link is persisted, so this works
                // after a restart and for older batches, not just
                // the most recent commit in this session.
                val savedByBatch = committedMappingSave
                if (savedByBatch != null &&
                    savedByBatch.shouldDeleteOnUndo(batchId)
                ) {
                    committedMappingSave = null
                }
                runCatching {
                    val linked = preferences.prefs.first()
                        .columnMappingSavedByBatch
                        .filterValues { it == batchId.toString() }
                        .keys
                    for (signature in linked) {
                        preferences.deleteColumnMapping(signature)
                    }
                }
                _importState.update { state ->
                    if (state.batch?.id == batchId) {
                        state.copy(
                            phase = ImportPhase.UNDONE,
                            batch = undone,
                            busy = false,
                            message = "Import undone. Your ledger is back to how it was before this import.",
                        )
                    } else {
                        state.copy(
                            busy = false,
                            message = "Import undone. Your ledger is back to how it was before that import.",
                        )
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _importState.update {
                    it.copy(busy = false, message = "That import could not be undone (stage: undo). Your ledger is unchanged — try Undo again.")
                }
            }
        }
    }

    fun resetImport() {
        clearPendingImport()
        _importState.value = ImportUiState()
    }

    /** Discard the preview: a stashed mapping is dropped unsaved. */
    fun cancelImport() {
        clearPendingImport()
        _importState.value = ImportUiState(message = "Import cancelled. Nothing was added.")
    }

    companion object {
        const val FAMILY_SCOPE_ID: String = "family"
        private const val MAX_STATEMENT_BYTES = 64 * 1024 * 1024
    }
}

// ------------------------------------------------------------ UI states

data class HoldingDetailState(
    val row: HoldingRow,
    val lots: List<Lot>,
    val events: List<LedgerEvent>,
    /** Percent points; null when unsolvable, value unknown, or a flow
     *  was skipped (unknown amount/date). */
    val xirrPercent: Double?,
    /** False when [xirrPercent] is a sub-year simple return: the UI
     *  must not label it "p.a.". */
    val xirrAnnualised: Boolean = true,
    val xirrLeftOutReason: String? = null,
    val account: Account?,
    val instrument: Instrument?,
    /** Non-null when this is a sold-to-zero position; [row] is then a
     *  synthesised zero-quantity row carrying the realised totals. */
    val closed: ClosedPosition? = null,
)

data class PersonTaxState(
    val personId: UUID,
    val personName: String,
    val maskedIdentifier: String?,
    val estimate: TaxEstimate,
    /** New 112A gain bookable without more tax (exemption + unused losses). */
    val effectiveHeadroom: BigDecimal = estimate.exemptionHeadroom,
    /** Null outside the current FY (harvesting is a today decision). */
    val harvesting: HarvestingReport?,
    val dividendsAndInterest: BigDecimal,
    val incomeSummary: IncomeSummary = IncomeSummariser.summarise(emptyList(), estimate.financialYear),
    val excludedCount: Int,
    val worksheetCsv: String,
) {
    private fun sumWhere(predicate: (SectionKind) -> Boolean): BigDecimal =
        estimate.classified
            .filter { predicate(it.sectionKind) }
            .mapNotNull { it.gain }
            .fold(BigDecimal.ZERO, BigDecimal::add)

    val realisedTotal: BigDecimal
        get() = estimate.classified.mapNotNull { it.gain }
            .fold(BigDecimal.ZERO, BigDecimal::add)
    val longTermEquity: BigDecimal get() = sumWhere { it == SectionKind.EQUITY_LTCG }
    val shortTermEquity: BigDecimal get() = sumWhere { it == SectionKind.EQUITY_STCG }
    val otherGains: BigDecimal
        get() = sumWhere {
            it != SectionKind.EQUITY_LTCG && it != SectionKind.EQUITY_STCG &&
                it != SectionKind.UNKNOWN
        }
    val unknownGainCount: Int
        get() = estimate.classified.count { it.gain == null }
}

data class TaxUiState(
    val financialYear: FiscalYear,
    val currentFinancialYear: FiscalYear = financialYear,
    val isFamilyScope: Boolean,
    val people: List<PersonTaxState>,
    val disclaimer: String,
    val rulesCheckedDate: LocalDate,
) {
    val realisedTotal: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, person -> acc + person.realisedTotal }
    val longTermEquity: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, person -> acc + person.longTermEquity }
    val shortTermEquity: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, person -> acc + person.shortTermEquity }
    val otherGains: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, person -> acc + person.otherGains }
    val dividendsAndInterest: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, person -> acc + person.dividendsAndInterest }
    val slabTaxableIncome: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, p -> acc + p.incomeSummary.slabTaxableTotal }
    val exemptIncome: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, p -> acc + p.incomeSummary.exemptTotal }
    val conditionalIncome: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, p -> acc + p.incomeSummary.conditionalTotal }
    val estimatedKnownTax: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, p -> acc + p.estimate.knownTax }
    val carryForwardShortTermLoss: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, p -> acc + p.estimate.carryForwardShortTermLoss }
    val carryForwardLongTermLoss: BigDecimal
        get() = people.fold(BigDecimal.ZERO) { acc, p -> acc + p.estimate.carryForwardLongTermLoss }
    /** Null when any person's speculative result was not computed. */
    val carryForwardSpeculativeLoss: BigDecimal?
        get() = if (people.any {
                it.estimate.carryForwardSpeculativeLoss == null
            }
        ) {
            null
        } else {
            people.fold(BigDecimal.ZERO) { acc, p ->
                acc + (p.estimate.carryForwardSpeculativeLoss
                    ?: BigDecimal.ZERO)
            }
        }
    val carryForwardUnknown: Boolean
        get() = people.any { it.estimate.carryForwardUnknown }
    val unknownGainCount: Int get() = people.sumOf { it.unknownGainCount }
    /** Equity dividends summed over people, by Schedule OS period. */
    val dividendPeriodTotals: List<Pair<String, BigDecimal>>
        get() = people.firstOrNull()?.incomeSummary?.dividendPeriods
            ?.mapIndexed { index, period ->
                period.label to people.fold(BigDecimal.ZERO) { acc, p ->
                    acc + (p.incomeSummary.dividendPeriods
                        .getOrNull(index)?.dividendTotal ?: BigDecimal.ZERO)
                }
            } ?: emptyList()
}

enum class ImportPhase { IDLE, PREVIEW, COMMITTED, UNDONE }

data class PasswordPromptState(
    val fileName: String,
    val error: String? = null,
    val busy: Boolean = false,
)

data class SheetChoicePromptState(
    val fileName: String,
    val sheets: List<SpreadsheetSheetInfo>,
    val message: String,
    val error: String? = null,
    val busy: Boolean = false,
)

data class ColumnMappingPromptState(
    val fileName: String,
    val sourceFileKind: String,
    val sheetName: String? = null,
    val headers: List<String>,
    val sampleValues: List<String>,
    val fields: List<MappedField>,
    /** Required holdings-kind answer; null until the user picks. */
    val fileKind: MappedFileKind? = null,
    /** Null until proven by a Type column or picked by the user. */
    val typeSource: TypeSource? = null,
    /** Null until proven from the dates or picked by the user. */
    val dateOrder: DateOrder? = null,
    /** Null until proven from quantity x price or picked. */
    val amountBasis: AmountBasis? = null,
    val accountName: String = "",
    val questions: List<MappingQuestion> = emptyList(),
    /** Quarantine / incomplete-saved / editing notice. */
    val notice: String? = null,
    val requiresDateOrder: Boolean = false,
    val requiresAmountBasis: Boolean = false,
    val requiresAccountName: Boolean = false,
    /** Blocking questions the dialog cannot answer directly. */
    val needsAcknowledgement: Boolean = false,
    /** Editing a saved/stashed mapping rather than a fresh one. */
    val editingSaved: Boolean = false,
    /** Answers carried over from a saved mapping (words etc.). */
    val baseMapping: ColumnMapping? = null,
    val error: String? = null,
    val busy: Boolean = false,
) {
    /** Every required answer present; nothing silently defaulted. */
    val canSubmit: Boolean
        get() = !busy && fileKind != null && typeSource != null &&
            (!requiresDateOrder || dateOrder != null) &&
            (!requiresAmountBasis || amountBasis != null) &&
            (!requiresAccountName || accountName.isNotBlank())

    fun missingAnswerMessage(): String = buildList {
        if (fileKind == null) {
            add("Choose whether this file holds shares/ETFs or mutual funds.")
        }
        if (typeSource == null) {
            add("Choose how to tell a buy from a sell.")
        }
        if (requiresDateOrder && dateOrder == null) {
            add("Choose the date order.")
        }
        if (requiresAmountBasis && amountBasis == null) {
            add("Choose whether the Amount column is before or after charges.")
        }
        if (requiresAccountName && accountName.isBlank()) {
            add("Enter an account name.")
        }
    }.joinToString(" ").ifEmpty { "Answer the questions above first." }
}

data class ImportUiState(
    val preview: ImportPreview? = null,
    val phase: ImportPhase = ImportPhase.IDLE,
    val batch: ImportBatch? = null,
    val commitResult: ImportCommitResult? = null,
    /** Per preview index conflict decision; absent = keep existing. */
    val conflictChoices: Map<Int, RowConflictChoice> = emptyMap(),
    /** Rows the mapper could not add without the user's answer. */
    val needsReview: List<NeedsReviewRow> = emptyList(),
    /** Per preview index edit of a needs-review row (pre-filled). */
    val reviewEdits: Map<Int, NeedsReviewEdit> = emptyMap(),
    /** Normal new rows the user rejected in review (toggle off). */
    val excludedRowIndexes: Set<Int> = emptySet(),
    /**
     * Partly-settled depository remainder answers by preview index:
     * true = Add the unmatched remainder, false = Skip it. Absent =
     * unanswered, which blocks commit (the depository question).
     */
    val settledRemainderAnswers: Map<Int, Boolean> = emptyMap(),
    /** The ledger row each conflict row clashes with, when known. */
    val conflictExisting: Map<Int, ExistingTransaction> = emptyMap(),
    val resolver: StatementIdentityResolver? = null,
    val fileHash: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    /** Saved mapping this preview used (banner Forget/Edit). */
    val usedSavedMappingSignature: String? = null,
    /** Mapping will be remembered only if this preview commits. */
    val pendingMappingRemember: Boolean = false,
    /** Mapper behind this preview can be reopened for editing. */
    val canEditMapping: Boolean = false,
) {
    /**
     * Every preview index excluded in review: rejected normal rows
     * plus needs-review rows whose edit toggle is off. This is the
     * set carried into commit as
     * [ImportCommitOptions.excludedIndexes].
     */
    val excludedIndexes: Set<Int>
        get() = excludedRowIndexes +
            reviewEdits.filterValues { !it.included }.keys +
            settledRemainderAnswers.filterValues { !it }.keys

    /** Remainder rows the user answered Add for. */
    val settledRemainderIndexes: Set<Int>
        get() = settledRemainderAnswers.filterValues { it }.keys

    private fun rowPlan() = preview?.let {
        planImportRows(
            it, conflictChoices,
            excludedIndexes = excludedIndexes,
            settledRemainderIndexes = settledRemainderIndexes,
        )
    }

    /**
     * Pre-validation blockers for the current answers (unanswered
     * depository remainder, invalid answer). Commit refuses while
     * this is non-empty; the repository re-checks against the
     * current ledger, which can add stale-target blockers.
     */
    val blockers: List<String>
        get() = rowPlan()?.blockers ?: emptyList()

    /**
     * Earlier statement rows a batch-internal replace decision
     * supersedes, per the current review plan.
     */
    val supersededCount: Int
        get() = rowPlan()?.supersededIndexes?.size ?: 0

    /**
     * Included needs-review rows that still cannot be added. Commit
     * stays blocked until each is fixed or excluded, so a row is
     * never silently dropped.
     */
    val blockingReviewCount: Int
        get() {
            val plan = rowPlan() ?: return 0
            return needsReview.count { row ->
                if (row.index !in plan.insertIndexes) return@count false
                val edit = reviewEdits[row.index]
                    ?: NeedsReviewEdit.from(row.transaction)
                edit.included && (!row.fixableByEdit ||
                    !validateNeedsReviewEdit(row.transaction, edit).isValid)
            }
        }

    /** Rows that will be appended on commit, given current decisions. */
    val commitCount: Int
        get() {
            val current = preview ?: return 0
            val plan = rowPlan() ?: return 0
            // Mirror the repository's opening-lot rule exactly, or
            // the preview promises rows commit then skips: a holding
            // becomes an opening lot only when its identity is known
            // (identity != null — an unidentified holding cannot be
            // resolved to an account/instrument), that identity has
            // no transactions in this statement (identity !in the
            // transaction identity keys), and its quantity is stated
            // and above zero (null/<=0 quantities are skipped).
            val txIdentityKeys = current.transactions
                .mapNotNull { it.transaction.instrument.identityKey() }
                .toSet()
            val holdingsOnly = current.holdings.count { holding ->
                val identity = holding.instrument.identityKey()
                identity != null &&
                    (holding.rawFields["openingLot"] == "true" ||
                        identity !in txIdentityKeys) &&
                    (holding.quantity?.signum() ?: 0) > 0
            }
            val reviewByIndex = needsReview.associateBy { it.index }
            val insertable = plan.insertIndexes.count { index ->
                val row = reviewByIndex[index] ?: return@count true
                val edit = reviewEdits[index] ?: return@count false
                edit.included && row.fixableByEdit &&
                    validateNeedsReviewEdit(row.transaction, edit).isValid
            }
            return insertable + holdingsOnly
        }
}

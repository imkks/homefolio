package com.homefolio.app.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.homefolio.app.feature.healthdepth.Alerts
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
import com.homefolio.app.data.model.MergedRowActions
import com.homefolio.app.data.model.UNATTRIBUTED_PERSON_ID
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.app.data.repository.DefaultPortfolioRepository
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportCommitResult
import com.homefolio.app.data.repository.ImportRepository
import com.homefolio.app.data.backup.PreRestoreSnapshot
import com.homefolio.app.data.backup.RoomBackupStore
import com.homefolio.app.data.chavannicopy.ChavanniCopyImporter
import com.homefolio.app.data.feeds.BulkDownloadController
import com.homefolio.app.data.feeds.BulkDownloadControllerImpl
import com.homefolio.app.data.feeds.BulkSyncRunner
import com.homefolio.app.data.feeds.isUnmeteredConnection
import com.homefolio.feeds.MfDisclosureRow
import com.homefolio.app.data.backup.ScheduledBackupStore
import com.homefolio.app.data.export.CsvSafety
import com.homefolio.app.data.persistence.AppPreferences
import com.homefolio.app.data.persistence.StatementSnapshot
import com.homefolio.app.data.persistence.StatementSnapshotStore
import com.homefolio.app.feature.datahealth.InstrumentQuestions
import com.homefolio.app.feature.healthdepth.FreshnessThresholds
import com.homefolio.app.feature.lookthrough.MfDisclosureSync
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
import com.homefolio.app.data.importing.StatementFormat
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
import com.homefolio.app.data.importing.defaultReviewEdits
import com.homefolio.app.data.importing.needsReviewRows
import com.homefolio.app.data.importing.planImportRows
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.data.repository.ImportCommitOptions
import com.homefolio.ingest.PdfExtractionException
import com.homefolio.ingest.WrongPdfPasswordException
import com.homefolio.ingest.sanitizeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.homefolio.database.DatabaseFactory
import com.homefolio.app.data.feeds.PriceRefreshResult
import com.homefolio.app.data.feeds.PriceRefreshRunner
import com.homefolio.app.data.feeds.PriceRefreshWorker
import com.homefolio.app.data.feeds.isAnyHeldPriceStaleForAppOpen
import com.homefolio.app.data.repository.PortfolioRepository
import com.homefolio.app.data.repository.PrivacyRepository
import com.homefolio.app.data.repository.PrivacyState
import com.homefolio.app.data.sample.SampleData
import com.homefolio.app.feature.scope.ScopeSelection
import com.homefolio.app.ui.components.ScopeOption
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedSource
import com.homefolio.ingest.AmountBasis
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ChavanniCsvParser
import com.homefolio.ingest.ColumnMapper
import com.homefolio.ingest.ColumnMapping
import com.homefolio.ingest.DateOrder
import com.homefolio.ingest.ExistingTransaction
import com.homefolio.ingest.FileImportKey
import com.homefolio.ingest.INGEST_PARSER_VERSION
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
import com.homefolio.ingest.TabularParser
import com.homefolio.ingest.TabularParsers
import com.homefolio.ingest.XlsxImport
import com.homefolio.ingest.GrowwParser
import com.homefolio.ingest.KotakNeoParser
import com.homefolio.ingest.KuveraParser
import com.homefolio.ingest.UpstoxParser
import com.homefolio.ingest.ZerodhaTradebookParser
import com.homefolio.ingest.DepositoryTabularParser
import com.homefolio.ingest.GenericCsvParser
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
import com.homefolio.model.DividendReinvest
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
import com.homefolio.tax.BonusLotHeld
import com.homefolio.tax.BonusStripping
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
import java.math.RoundingMode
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
    private var appOpenPriceCheckDone = false
    private var consentTrapRepairChecked = false

    private val _scope = MutableStateFlow<PanScope>(PanScope.Family)
    val scope: StateFlow<PanScope> = _scope.asStateFlow()

    private val _hideAmountsOnOpen = MutableStateFlow(false)
    val hideAmountsOnOpen: StateFlow<Boolean> = _hideAmountsOnOpen.asStateFlow()

    private val _priceRefresh = MutableStateFlow(PriceRefreshUi())
    val priceRefresh: StateFlow<PriceRefreshUi> = _priceRefresh.asStateFlow()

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
                        // Legacy consent-trap repair, once per process
                        // (persisted flag makes it once ever): disclose
                        // in the refresh message when defaults are
                        // restored under the user.
                        if (!consentTrapRepairChecked &&
                            state.feedConsent
                                .hasLegacyConsentTrapSignature()
                        ) {
                            consentTrapRepairChecked = true
                            viewModelScope.launch {
                                val repaired = runCatching {
                                    PriceRefreshRunner
                                        .repairLegacyConsentTrap(database)
                                }.getOrDefault(false)
                                if (repaired &&
                                    !_priceRefresh.value.running
                                ) {
                                    // Positional, not copy(message = ...):
                                    // InitOrderRegressionTest scans init
                                    // for bare identifiers matching later
                                    // property declarations, and `message`
                                    // is a data-class field below.
                                    _priceRefresh.value = PriceRefreshUi(
                                        false,
                                        PriceRefreshRunner
                                            .CONSENT_TRAP_REPAIR_MESSAGE,
                                        _priceRefresh.value.lastResult,
                                    )
                                }
                            }
                        }
                        // App-open stale check (see helper): per held
                        // instrument, flag not consumed on sample or
                        // empty data.
                        if (!appOpenPriceCheckDone) {
                            maybeAppOpenPriceRefresh(awaitCurrent())
                        }
                    }
                }
        }
        // Portfolio arriving after the consent emission (sample ->
        // real import, empty -> first holding) must still get its
        // app-open check: the flag is only consumed on real held data.
        viewModelScope.launch {
            source.currentFlow
                .catchStartupError(::reportStartupError)
                .collect { current ->
                    if (current != null && !appOpenPriceCheckDone &&
                        privacyRepository.state.value.feedConsent.state ==
                        ConsentState.GRANTED
                    ) {
                        maybeAppOpenPriceRefresh(current)
                    }
                }
        }
        viewModelScope.launch {
            preferences.prefs
                .catchStartupError(::reportStartupError)
                .collect { prefs ->
                    val restoredScope = if (prefs.scopeId == FAMILY_SCOPE_ID) {
                        PanScope.Family
                    } else {
                        runCatching {
                            PanScope.PersonScope(UUID.fromString(prefs.scopeId))
                        }.getOrDefault(PanScope.Family)
                    }
                    // A saved PAN scope whose person is gone
                    // resolves to Family once data has loaded
                    // (web clears a selected PAN meta no longer
                    // lists); before load, keep it and let the
                    // data collector below resolve it.
                    val loadedDataForScope = source.currentFlow.value
                    _scope.value = if (loadedDataForScope != null) {
                        ScopeSelection.resolved(
                            restoredScope, loadedDataForScope.people,
                        )
                    } else {
                        restoredScope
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
        // Stale PAN scope: if the scoped person disappears
        // (archived, deleted, replaced by restore/import), fall
        // back to Family instead of filtering every screen to
        // nobody under a "Family (All PANs)" label. Web clears a
        // selected PAN its meta no longer lists the same way.
        viewModelScope.launch {
            source.currentFlow
                .catchStartupError(::reportStartupError)
                .collect { scopeData ->
                    if (scopeData != null &&
                        ScopeSelection.resolved(
                            _scope.value, scopeData.people,
                        ) != _scope.value
                    ) {
                        selectScopeId(FAMILY_SCOPE_ID)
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

    /**
     * Family (All PANs) + one option per person/PAN, labelled
     * with that person's masked PAN — never an account/folio
     * identifier dressed up as a PAN.
     */
    fun scopeOptions(data: PortfolioData): List<ScopeOption> =
        ScopeSelection.options(data.people)

    /** Web scope label: "Family (All PANs)" / "Name · masked PAN". */
    fun scopeName(data: PortfolioData, scope: PanScope): String =
        ScopeSelection.labelFor(data.people, scope)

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

    /**
     * Import preparation (clear sample/empty start) in flight.
     * [importPickedFiles] joins it before queueing, so a fast
     * pick can never be classified against sample data, wiped
     * by a late replaceAll, or reset by a late resetImport.
     */
    private var firstRunImportPrep: kotlinx.coroutines.Job? = null

    /**
     * Import start from onboarding: clear a sample/empty start
     * ready for a statement, but do NOT mark onboarded — that
     * happens on commit. Flipping onboarded here rerouted the
     * shell to Summary while the system picker was open,
     * uncomposing the picker/password host: the picked file's
     * result was lost, a staged preview/password prompt had no
     * host, and returning from the picker could app-lock.
     * Cancelling the picker now simply stays on first-run.
     */
    fun startImport() {
        // Synchronous reset before the picker launches, only
        // when nothing is in flight: an async reset landing
        // after the pick wiped the queued file/preview.
        // Explicitly choosing Import again discards a staged
        // preview/queue (nothing was added); while reading,
        // doors are disabled and Cancel is the exit.
        if (!_importState.value.busy) {
            resetImport()
        }
        if (firstRunImportPrep?.isActive == true) return
        firstRunImportPrep = viewModelScope.launch {
            try {
                val current = awaitCurrent()
                if (current.isSample || current.events.isEmpty()) {
                    source.replaceAll(PortfolioData())
                }
                _scope.value = PanScope.Family
                preferences.setScopeId(FAMILY_SCOPE_ID)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportStartupError(error)
            }
        }
    }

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
            is DividendReinvest -> event.copy(meta = meta)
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
            refreshPricesAfterLedgerChange()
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
        if (type in setOf(
                ManualTxType.DIVIDEND, ManualTxType.INTEREST, ManualTxType.FEE,
            ) && (amount == null || amount.signum() < 0)
        ) {
            return false
        }
        // A merged row spans accounts: a sell splits across the
        // account rows in row order (never overselling the first
        // account while others hold units); a buy/opening/income
        // lands in the first account row, which the row's
        // "N accounts" label discloses as a merged target.
        val accountRows = currentAccountRows()
        val events = if (type == ManualTxType.SELL) {
            val slices = MergedRowActions.sellSlices(
                row, accountRows, quantity, amount,
            ) ?: return false
            slices.map { slice ->
                manualEvent(
                    row.copy(
                        accountId = slice.accountId,
                        personId = slice.personId,
                    ),
                    type, slice.quantity, slice.amount, date,
                )
            }
        } else {
            listOf(
                manualEvent(
                    MergedRowActions.firstAccountRow(row, accountRows),
                    type, quantity, amount, date,
                ),
            )
        }
        safeLaunch {
            source.appendEvents(events)
            refreshPricesAfterLedgerChange()
        }
        return true
    }

    /** Fresh per-account rows behind merged rows, in current scope. */
    private fun currentAccountRows(): List<HoldingRow> =
        PortfolioSnapshotBuilder.build(data.value, asOf, _scope.value)
            .accountRows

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
        val target = MergedRowActions.firstAccountRow(row, currentAccountRows())
        val existingDates = data.value.events
            .filter {
                it.meta.accountId == target.accountId &&
                    it.meta.instrumentId == row.instrumentId
            }
            .mapNotNull { it.meta.businessDate }
            .toSet()
        val dates = InstrumentDepth.monthlyDates(startDate, months, existingDates)
        if (dates.isEmpty()) return 0
        safeLaunch {
            source.appendEvents(
                dates.map { date -> manualEvent(target, type, quantity, amount, date) },
            )
        }
        return dates.size
    }


    // ---------------------------------------------------------- NPS panel

    /**
     * Manual NAV/price entry (web NpsNavForm): a typed price
     * observation for [date]. Feed prices for other dates are
     * untouched; unknown stays unknown until a price exists.
     */
    fun setManualPrice(
        instrumentId: UUID,
        price: BigDecimal,
        date: LocalDate,
    ): Boolean {
        if (price.signum() <= 0) return false
        if (data.value.instrumentsById[instrumentId] == null) return false
        safeLaunch { source.upsertManualPrice(instrumentId, price, date) }
        return true
    }

    /**
     * NPS contribution (web NpsContributionForm): a purchase with
     * units in the chosen NPS account. The scheme instrument is
     * reused by scheme code (stored as symbol) so repeat
     * contributions land in the same scheme, never a duplicate.
     * Employee/employer/voluntary shares are validated by the form
     * (sum-to-total) but have no ledger field yet — only the total
     * is recorded; that gap is stated in the form, not hidden.
     */
    fun recordNpsContribution(
        accountId: UUID,
        schemeCode: String,
        manager: String,
        assetClass: String?,
        tier: String,
        schemeName: String?,
        date: LocalDate,
        units: BigDecimal,
        nav: BigDecimal,
        total: BigDecimal,
    ): Boolean {
        val current = data.value
        val account = current.accountsById[accountId] ?: return false
        if (units.signum() <= 0 || nav.signum() <= 0 || total.signum() <= 0) {
            return false
        }
        val (details, error) = InstrumentDepth.validateNps(
            schemeCode, manager, assetClass, tier,
        )
        if (details == null || error != null) return false
        val instrument = current.instruments.firstOrNull {
            it.assetClass == AssetClass.NPS &&
                it.symbol?.equals(details.schemeCode, ignoreCase = true) == true
        } ?: Instrument(
            assetClass = AssetClass.NPS,
            name = schemeName?.trim()?.ifBlank { null }
                ?: details.defaultName(),
            symbol = details.schemeCode,
        )
        safeLaunch {
            source.ensureReferenceData(
                people = emptyList(),
                accounts = emptyList(),
                instruments = listOf(instrument),
            )
            source.appendEvents(
                listOf(
                    Buy(
                        meta = EventMeta(
                            accountId = account.id,
                            instrumentId = instrument.id,
                            personId = account.personId,
                            businessDate = date,
                            source = EventSource.MANUAL,
                            dedupKey = "nps-contribution:${UUID.randomUUID()}",
                        ),
                        quantity = units,
                        pricePerUnit = nav,
                        totalCost = Money(total),
                    ),
                ),
            )
            source.upsertManualPrice(instrument.id, nav, date)
            if (current.isSample) preferences.setIsSample(false)
            preferences.setOnboarded(onboarded = true, isSample = false)
            refreshPricesAfterLedgerChange()
        }
        return true
    }

    /** Open FIFO lots for one account+instrument, oldest first. */
    private fun npsOpenLots(accountId: UUID, instrumentId: UUID): List<Lot> {
        val current = data.value
        val projection = HoldingsProjector.project(
            current.events,
            asOf = effectiveAsOf(current.isSample),
            scope = PanScope.Family,
            context = current.projectionContext(),
        )
        return projection.holdings
            .filter {
                it.key.accountId == accountId &&
                    it.key.instrumentId == instrumentId
            }
            .flatMap { it.lots }
            .filter { it.quantityRemaining.signum() > 0 }
    }

    /**
     * NPS scheme change (web NpsSchemeChangeForm): units leave one
     * scheme and arrive in another, cost and purchase dates carried
     * through per FIFO lot slice, never a taxable sale. Encoded as
     * TransferOut + per-slice TransferIn (the ledger has no NPS
     * scheme-change event type yet); a consequence is that returns
     * treat the transfer-out as unvalued, so the scheme is left out
     * of XIRR until a core event type lands — stated in the form.
     * Returns false when [unitsOut] exceeds held units and
     * [confirmShortfall] is false (the form then offers Record
     * anyway); confirmed excess arrives with unknown cost/date.
     */
    fun recordNpsSchemeChange(
        fromAccountId: UUID,
        fromInstrumentId: UUID,
        toAccountId: UUID,
        toSchemeCode: String,
        toManager: String,
        toAssetClass: String?,
        toTier: String,
        toSchemeName: String?,
        date: LocalDate,
        unitsOut: BigDecimal,
        unitsIn: BigDecimal,
        confirmShortfall: Boolean,
    ): Boolean {
        val current = data.value
        val fromAccount = current.accountsById[fromAccountId] ?: return false
        val toAccount = current.accountsById[toAccountId] ?: return false
        if (unitsOut.signum() <= 0 || unitsIn.signum() <= 0) return false
        val (details, error) = InstrumentDepth.validateNps(
            toSchemeCode, toManager, toAssetClass, toTier,
        )
        if (details == null || error != null) return false
        val lots = npsOpenLots(fromAccountId, fromInstrumentId)
        val held = lots.fold(BigDecimal.ZERO) { acc, lot ->
            acc + lot.quantityRemaining
        }
        if (unitsOut > held && !confirmShortfall) return false
        val toInstrument = current.instruments.firstOrNull {
            it.assetClass == AssetClass.NPS &&
                it.symbol?.equals(details.schemeCode, ignoreCase = true) == true
        } ?: Instrument(
            assetClass = AssetClass.NPS,
            name = toSchemeName?.trim()?.ifBlank { null }
                ?: details.defaultName(),
            symbol = details.schemeCode,
        )
        if (toInstrument.id == fromInstrumentId &&
            toAccountId == fromAccountId
        ) {
            return false
        }
        val group = UUID.randomUUID()
        val ratio = unitsIn.divide(unitsOut, 12, java.math.RoundingMode.HALF_UP)
        val events = mutableListOf<LedgerEvent>(
            TransferOut(
                meta = EventMeta(
                    accountId = fromAccount.id,
                    instrumentId = fromInstrumentId,
                    personId = fromAccount.personId,
                    businessDate = date,
                    source = EventSource.MANUAL,
                    dedupKey = "nps-scheme-change:$group:out",
                ),
                quantity = unitsOut,
                toAccountId = toAccount.id,
            ),
        )
        var remaining = unitsOut
        var arrived = BigDecimal.ZERO
        for (lot in lots) {
            if (remaining.signum() <= 0) break
            val take = minOf(lot.quantityRemaining, remaining)
            remaining -= take
            val sliceIn = take.multiply(ratio)
                .setScale(6, java.math.RoundingMode.HALF_UP)
            if (sliceIn.signum() <= 0) continue
            arrived += sliceIn
            val sliceCost = lot.totalCostRemaining?.let { lotCost ->
                if (take.compareTo(lot.quantityRemaining) == 0) {
                    lotCost
                } else {
                    lotCost.multiply(take).divide(
                        lot.quantityRemaining, 2,
                        java.math.RoundingMode.HALF_UP,
                    )
                }
            }
            events += TransferIn(
                meta = EventMeta(
                    accountId = toAccount.id,
                    instrumentId = toInstrument.id,
                    personId = toAccount.personId,
                    businessDate = date,
                    source = EventSource.MANUAL,
                    dedupKey = "nps-scheme-change:$group:in:${lot.sourceEventId}",
                    quality = if (sliceCost == null || lot.acquiredDate == null) {
                        DataQuality.partial(
                            *listOfNotNull(
                                QualityReason.UNKNOWN_COST.takeIf {
                                    sliceCost == null
                                },
                                QualityReason.UNKNOWN_DATE.takeIf {
                                    lot.acquiredDate == null
                                },
                            ).toTypedArray(),
                        )
                    } else {
                        DataQuality.COMPLETE
                    },
                ),
                quantity = sliceIn,
                totalCost = sliceCost?.let { Money(it) },
                acquiredDate = lot.acquiredDate,
                fromAccountId = fromAccount.id,
            )
        }
        // Confirmed shortfall / rounding remainder arrives honestly
        // unknown rather than being dropped or guessed.
        val remainder = unitsIn - arrived
        if (remainder.signum() > 0) {
            events += TransferIn(
                meta = EventMeta(
                    accountId = toAccount.id,
                    instrumentId = toInstrument.id,
                    personId = toAccount.personId,
                    businessDate = date,
                    source = EventSource.MANUAL,
                    dedupKey = "nps-scheme-change:$group:in:remainder",
                    quality = DataQuality.partial(
                        QualityReason.UNKNOWN_COST,
                        QualityReason.UNKNOWN_DATE,
                    ),
                ),
                quantity = remainder,
                totalCost = null,
                acquiredDate = null,
                fromAccountId = fromAccount.id,
            )
        }
        safeLaunch {
            source.ensureReferenceData(
                people = emptyList(),
                accounts = emptyList(),
                instruments = listOf(toInstrument),
            )
            source.appendEvents(events)
            refreshPricesAfterLedgerChange()
        }
        return true
    }

    /**
     * NPS charge (web NpsChargeForm): units cancelled with no
     * taxable sale, their cost kept on the remaining units. Encoded
     * as TransferOut of the whole position + per-lot TransferIn of
     * the surviving fraction at full lot cost/date (no core charge
     * event type yet; same XIRR left-out consequence as scheme
     * change, stated in the form). Returns false on shortfall
     * unless [confirmShortfall].
     */
    fun recordNpsCharge(
        accountId: UUID,
        instrumentId: UUID,
        date: LocalDate,
        unitsCancelled: BigDecimal,
        confirmShortfall: Boolean,
    ): Boolean {
        val current = data.value
        val account = current.accountsById[accountId] ?: return false
        if (unitsCancelled.signum() <= 0) return false
        val lots = npsOpenLots(accountId, instrumentId)
        val held = lots.fold(BigDecimal.ZERO) { acc, lot ->
            acc + lot.quantityRemaining
        }
        if (held.signum() <= 0) return false
        if (unitsCancelled > held && !confirmShortfall) return false
        val group = UUID.randomUUID()
        val surviving = (held - unitsCancelled).max(BigDecimal.ZERO)
        val events = mutableListOf<LedgerEvent>(
            TransferOut(
                meta = EventMeta(
                    accountId = account.id,
                    instrumentId = instrumentId,
                    personId = account.personId,
                    businessDate = date,
                    source = EventSource.MANUAL,
                    dedupKey = "nps-charge:$group:out",
                ),
                quantity = held,
                toAccountId = account.id,
            ),
        )
        if (surviving.signum() > 0) {
            val fraction = surviving.divide(
                held, 12, java.math.RoundingMode.HALF_UP,
            )
            for (lot in lots) {
                val slice = lot.quantityRemaining.multiply(fraction)
                    .setScale(6, java.math.RoundingMode.HALF_UP)
                if (slice.signum() <= 0) continue
                events += TransferIn(
                    meta = EventMeta(
                        accountId = account.id,
                        instrumentId = instrumentId,
                        personId = account.personId,
                        businessDate = date,
                        source = EventSource.MANUAL,
                        dedupKey = "nps-charge:$group:in:${lot.sourceEventId}",
                        quality = lot.quality,
                    ),
                    quantity = slice,
                    totalCost = lot.totalCostRemaining?.let { Money(it) },
                    acquiredDate = lot.acquiredDate,
                    fromAccountId = account.id,
                )
            }
        }
        safeLaunch {
            source.appendEvents(events)
            refreshPricesAfterLedgerChange()
        }
        return true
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
     * Freshness-threshold overrides from Settings → Sync &
     * Backups. Quality statement sources, statement-due items
     * and staleness alerts all read this one flow.
     */
    val freshnessThresholds: StateFlow<FreshnessThresholds> =
        preferences.prefs
            .map { FreshnessThresholds.decode(it.freshnessThresholds) }
            .catchStartupError(::reportStartupError)
            .stateIn(
                viewModelScope, SharingStarted.Eagerly,
                FreshnessThresholds.DEFAULTS,
            )

    fun setFreshnessThresholds(thresholds: FreshnessThresholds) {
        safeLaunch {
            preferences.setFreshnessThresholds(thresholds.encode())
        }
    }

    /** Last Sync MF Holdings pipeline check, if ever run. */
    val mfDisclosureCheck: StateFlow<MfDisclosureSync.CheckResult?> =
        preferences.prefs
            .map { prefs ->
                val outcome = MfDisclosureSync.Outcome
                    .fromCode(prefs.mfDisclosureCheckOutcome)
                val at = prefs.mfDisclosureCheckedAt?.let {
                    runCatching { java.time.Instant.parse(it) }
                        .getOrNull()
                }
                if (outcome != null && at != null) {
                    MfDisclosureSync.CheckResult(outcome, at)
                } else {
                    null
                }
            }
            .catchStartupError(::reportStartupError)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Run the Sync MF Holdings prerequisite check and persist
     * its outcome (see MfDisclosureSync: sample → consent →
     * disclosure source). Returns the result for immediate
     * display; the flow above carries it across visits.
     */
    fun checkMfDisclosureSync(): MfDisclosureSync.CheckResult {
        val result = MfDisclosureSync.check(
            isSample = data.value.isSample,
            consentState = privacy.value.feedConsent.state,
        )
        safeLaunch {
            preferences.setMfDisclosureCheck(
                result.checkedAt.toString(),
                result.outcome.code,
            )
        }
        return result
    }

    /**
     * Persisted alert-rule settings (Inbox Alerts rules panel):
     * enabled rules, per-rule severity and the rule-specific
     * thresholds. Concentration % keeps its older separate pref.
     */
    val alertRuleSettings: StateFlow<AlertRuleSettings> = preferences.prefs
        .map { AlertRuleSettings.decode(it.alertRuleSettings) }
        .catchStartupError(::reportStartupError)
        .stateIn(
            viewModelScope, SharingStarted.Eagerly, AlertRuleSettings(),
        )

    /**
     * Save alert-rule settings after validating against the same
     * bounds the engine enforces. Returns the validation errors;
     * empty means saved. An invalid config is never persisted, so
     * evaluation can never silently go dark from a bad threshold.
     */
    fun setAlertRuleSettings(settings: AlertRuleSettings): List<String> {
        val errors = Alerts.validateConfig(
            settings.toConfig(concentrationLimitPct.value),
        )
        if (errors.isNotEmpty()) return errors
        safeLaunch {
            preferences.setAlertRuleSettings(settings.encode())
        }
        return emptyList()
    }

    fun reopenAlert(key: String) {
        safeLaunch {
            preferences.setDismissedAlertKeys(
                dismissedAlertKeys.value - key,
            )
            preferences.setSnoozedAlerts(snoozedAlerts.value - key)
        }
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
        // Instrument-wide: one event per account holding the
        // instrument (projection corporate actions stay
        // account-scoped, so a single event on the merged row's
        // first account scaled only that account's lots). Price
        // adjustment dedups these copies by kind/ratio/date.
        val events = MergedRowActions
            .corporateActionRows(row, currentAccountRows())
            .map { part ->
                val meta = EventMeta(
                    accountId = part.accountId,
                    instrumentId = row.instrumentId,
                    personId = part.personId ?: row.personId,
                    businessDate = date,
                    source = EventSource.MANUAL,
                    dedupKey = "manual:${UUID.randomUUID()}",
                    quality = DataQuality.COMPLETE,
                )
                when (kind) {
                    CorporateActionKind.BONUS ->
                        Bonus(meta, ratioNumerator, ratioDenominator)
                    CorporateActionKind.SPLIT ->
                        Split(meta, ratioNumerator, ratioDenominator)
                }
            }
        safeLaunch { source.appendEvents(events) }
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
                // The correction stays in the original event's
                // account/person, not the merged row's first account.
                source.appendEvents(
                    listOf(
                        manualEvent(
                            row.copy(
                                accountId = original.meta.accountId,
                                personId = original.meta.personId,
                            ),
                            type, quantity, amount, date,
                        ),
                    ),
                )
                refreshPricesAfterLedgerChange()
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
     * Turning a feed on is the consent moment. From NOT_ASKED/DENIED
     * the grant enables the named source AND every source default
     * (bulk files + per-holding mfapi/Yahoo fallback; NPS stays off)
     * in the same ordered operation as the consent state — the old
     * behaviour wrote every other source off, trapping the user with
     * e.g. AMFI on and NSE/BSE/mfapi/Yahoo silently disabled forever.
     * Turning one off never revokes consent for the others, and any
     * source can be switched off again after the grant. Switches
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
            // Single-switch grant: named sources on, defaults for the
            // rest (explicit pre-grant toggles preserved).
            val explicit = privacy.value.feedConsent
                .grantEnabling(java.time.Instant.now(), toggles)
                .toggles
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
        priceRefreshQueue.clear()
        priceRefreshJob?.cancel()
        privacyRepository.revokeFeedConsent()
        PriceRefreshWorker.cancel(getApplication())
    }

    // ------------------------------------------------------ price refresh

    data class PriceRefreshUi(
        val running: Boolean = false,
        val message: String? = null,
        /** Last completed pass this session, for Data Health. */
        val lastResult: PriceRefreshResult? = null,
    )


    /**
     * Manual refresh. Consent gate lives in the refresher/gateway: with
     * no consent this makes zero network requests and says so. Bulk
     * files first; per-holding lookups only for holdings bulk missed.
     */
    private var priceRefreshJob: kotlinx.coroutines.Job? = null
    // Exactly one queued rerun while a pass is running (Chavanni
    // immediate.py _pending): a refresh requested mid-pass — import
    // commit, manual tap — is never dropped, and never queues more
    // than one extra pass however many requests arrive.
    private val priceRefreshQueue =
        com.homefolio.app.data.feeds.PriceRefreshQueue()

    fun refreshPrices(
        importTriggered: Boolean = false,
        dedupKey: String? = null,
    ) {
        if (_priceRefresh.value.running) {
            // Queue exactly one rerun; grant + app-open asking for
            // the same first pass (same dedup key) queue nothing.
            priceRefreshQueue.requestWhileRunning(
                importTriggered, dedupKey,
            )
            return
        }
        _priceRefresh.value = _priceRefresh.value.copy(
            running = true, message = null,
        )
        priceRefreshJob = viewModelScope.launch {
            var nextImportTriggered = importTriggered
            var nextDedupKey = dedupKey
            try {
                while (true) {
                    priceRefreshQueue.activeDedupKey = nextDedupKey
                    val result: PriceRefreshResult = try {
                        // Bulk-file parse + projection + network:
                        // never on Main (after-Add freeze/ANR).
                        withContext(Dispatchers.IO) {
                            PriceRefreshRunner.run(
                                database,
                                importTriggered = nextImportTriggered,
                            )
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        PriceRefreshResult(
                            message = "Price refresh failed. " +
                                "Showing last known prices.",
                        )
                    }
                    val queued = priceRefreshQueue.takePending()
                    if (queued == null) {
                        _priceRefresh.value = PriceRefreshUi(
                            running = false,
                            message = result.message,
                            lastResult = result,
                        )
                        break
                    }
                    // Queued rerun: stay "running", publish the
                    // finished pass, then run exactly one more.
                    nextImportTriggered = queued.first
                    nextDedupKey = queued.second
                    _priceRefresh.value = PriceRefreshUi(
                        running = true,
                        message = result.message,
                        lastResult = result,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                priceRefreshQueue.clear()
                _priceRefresh.value = PriceRefreshUi(running = false)
                throw e
            } finally {
                priceRefreshQueue.activeDedupKey = null
            }
        }
    }

    /**
     * App-open stale check, once per process on real held data:
     * refresh when ANY held instrument's price is more than one
     * trading day old or missing (a global latest-price max hid
     * unpriced holdings behind fresh ones). Sample data, empty
     * portfolios and no-consent do NOT consume the check, so real
     * data arriving later in the process still gets it.
     */
    private var appOpenPriceCheckInFlight = false

    private fun maybeAppOpenPriceRefresh(current: PortfolioData) {
        if (appOpenPriceCheckDone || appOpenPriceCheckInFlight ||
            current.isSample
        ) {
            return
        }
        if (privacyRepository.state.value.feedConsent.state !=
            ConsentState.GRANTED
        ) {
            return
        }
        // FIFO projection over the whole ledger is CPU work;
        // this ran on Main on every data emission until the
        // check was consumed (after every large Add).
        appOpenPriceCheckInFlight = true
        viewModelScope.launch {
            try {
                val heldIds = withContext(Dispatchers.Default) {
                    runCatching {
                        HoldingsProjector.project(current.events).holdings
                            .filter { it.quantity.signum() > 0 }
                            .map { it.key.instrumentId }
                            .toSet()
                    }.getOrElse {
                        current.events.map { it.meta.instrumentId }.toSet()
                    }
                }
                if (heldIds.isEmpty()) return@launch
                appOpenPriceCheckDone = true
                val heldLatest = heldIds.map { current.prices[it]?.asOfDate }
                if (isAnyHeldPriceStaleForAppOpen(
                        heldLatest,
                        LocalDate.now(
                            com.homefolio.app.data.feeds.PriceRefresher.IST,
                        ),
                    )
                ) {
                    refreshPrices(dedupKey = GRANT_OR_APP_OPEN_DEDUP_KEY)
                }
            } finally {
                appOpenPriceCheckInFlight = false
            }
        }
    }

    /**
     * Chavanni immediate.py parity: after an import commit or a manual
     * add/edit, fetch prices at once instead of leaving new holdings
     * unpriced until a manual Refresh. With consent granted this
     * launches [refreshPrices]; without it, no network happens and
     * the prompt is surfaced (committed-import state / refresh
     * message) so the user can allow feeds in one tap.
     */
    private fun refreshPricesAfterLedgerChange() {
        if (privacy.value.feedConsent.state == ConsentState.GRANTED) {
            refreshPrices(importTriggered = true)
        } else if (!_priceRefresh.value.running) {
            _priceRefresh.value = _priceRefresh.value.copy(
                running = false,
                message = "Saved. Allow price feeds in Privacy centre " +
                    "to fetch prices for your holdings.",
            )
        }
    }

    /**
     * Committed-import Allow: the user accepted the consent
     * disclosure on the committed screen. Clear the prompt flag
     * first so it cannot reappear, then grant + refresh exactly
     * like Summary's Allow.
     */
    fun allowPriceFeedsAfterImport() {
        _importState.update { it.copy(priceRefreshConsentNeeded = false) }
        grantConsentAndRefresh(importTriggered = true)
    }

    /** Grant consent, wait for the Room write to land, then refresh. */
    fun grantConsentAndRefresh(importTriggered: Boolean = false) {
        grantFeedConsent()
        viewModelScope.launch {
            withTimeoutOrNull(3_000) {
                privacyRepository.state.first {
                    it.feedConsent.state == ConsentState.GRANTED
                }
            }
            // Same dedup key as the app-open check the consent
            // emission triggers: whichever asks first runs the pass,
            // the other is covered and queues nothing.
            refreshPrices(
                importTriggered = importTriggered,
                dedupKey = GRANT_OR_APP_OPEN_DEDUP_KEY,
            )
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
                // Wipe + keystore/file deletes + cache clear:
                // IO, never Main (large-ledger delete freeze).
                withContext(Dispatchers.IO) {
                    privacyRepository.executeDelete(plan, typedConfirmation)
                }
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

    /** Chavanni DB/backup copy importer, built on demand. */
    fun chavanniCopyImporter(): ChavanniCopyImporter =
        ChavanniCopyImporter(database, getApplication())

    /**
     * The ONE bulk-download controller for the app, lazily built
     * and owned here — never `remember`ed in the Settings tab,
     * where leaving the tab orphaned a running download and
     * returning minted a second controller (second mutex, same
     * temp file). Lazy, so nothing runs during construction.
     */
    val bulkDownloadController: BulkDownloadController by lazy {
        BulkDownloadControllerImpl(
            db = database,
            cacheDir = getApplication<Application>().cacheDir,
            scope = viewModelScope,
            isUnmetered = { isUnmeteredConnection(getApplication()) },
            onSyncComplete = { refreshBulkReferenceData() },
        )
    }

    /**
     * Stored MF disclosures + instrument sector/caps as flows:
     * refreshed after a bulk sync lands, after a Chavanni copy,
     * and on look-through/summary entry, so an open screen never
     * shows pre-sync look-through.
     */
    private val _mfDisclosures =
        MutableStateFlow<Map<String, List<MfDisclosureRow>>>(emptyMap())
    val mfDisclosures: StateFlow<Map<String, List<MfDisclosureRow>>> =
        _mfDisclosures.asStateFlow()
    private val _sectorCaps = MutableStateFlow<
        Map<java.util.UUID, Pair<String?, String?>>
    >(emptyMap())
    val sectorCaps: StateFlow<
        Map<java.util.UUID, Pair<String?, String?>>
    > = _sectorCaps.asStateFlow()

    fun refreshBulkReferenceData() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    BulkSyncRunner.loadDisclosures(database) to
                        BulkSyncRunner.loadSectorCaps(database)
                }
            }.onSuccess { (disclosures, caps) ->
                _mfDisclosures.value = disclosures
                _sectorCaps.value = caps
            }
        }
    }

    suspend fun loadMfDisclosures(): Map<String, List<MfDisclosureRow>> =
        BulkSyncRunner.loadDisclosures(database).also {
            _mfDisclosures.value = it
        }

    suspend fun loadSectorCaps(): Map<java.util.UUID, Pair<String?, String?>> =
        BulkSyncRunner.loadSectorCaps(database).also {
            _sectorCaps.value = it
        }

    /** After a Chavanni copy lands: real data, onboarding done. */
    fun markCopiedFromChavanni() {
        refreshBulkReferenceData()
        safeLaunch {
            preferences.setOnboarded(onboarded = true, isSample = false)
            _scope.value = PanScope.Family
            preferences.setScopeId(FAMILY_SCOPE_ID)
        }
    }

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
                    (it is Sell || it is Dividend ||
                        it is DividendReinvest || it is Interest)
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
     * Save Quality instrument-question answers in one batch
     * (Chavanni Save answers): fund tax classes as tax
     * overrides (other override fields preserved), instrument
     * kinds as asset-class updates. [onResult] reports success
     * or the failure message; nothing is half-claimed — a
     * failure mid-batch leaves earlier answers saved and says
     * so via the count in the message.
     */
    fun answerInstrumentQuestions(
        taxAnswers: Map<Instrument, InstrumentQuestions.TaxClassAnswer>,
        kindAnswers: Map<Instrument, InstrumentQuestions.KindAnswer>,
        onResult: (Boolean, String) -> Unit,
    ) {
        if (taxAnswers.isEmpty() && kindAnswers.isEmpty()) {
            onResult(false, "No answers selected.")
            return
        }
        safeLaunch {
            var saved = 0
            try {
                for ((instrument, answer) in taxAnswers) {
                    val key = TaxOverride.keyFor(instrument)
                    val existing = _taxOverrides.value[key]
                    taxOverrideStore.save(
                        (existing ?: TaxOverride(key = key)).copy(
                            taxAssetClass = answer.taxAssetClass,
                        ),
                    )
                    saved++
                }
                for ((instrument, answer) in kindAnswers) {
                    val entity = database.instrumentDao()
                        .getById(instrument.id)
                        ?: error("Instrument no longer exists")
                    // Only an unknown kind is answerable; a kind
                    // set since the question was shown wins.
                    if (entity.assetClass == AssetClass.OTHER) {
                        database.instrumentDao().update(
                            entity.copy(
                                assetClass = answer.assetClass,
                                updatedAt = java.time.Instant.now(),
                            ),
                        )
                    }
                    saved++
                }
                onResult(
                    true,
                    "Saved $saved " +
                        if (saved == 1) "answer." else "answers.",
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) {
                    throw error
                }
                onResult(
                    false,
                    "Could not save the answers" +
                        if (saved > 0) {
                            " ($saved saved before the failure)."
                        } else {
                            "."
                        },
                )
            }
        }
    }

    /**
     * Link a no-ISIN instrument into the instrument carrying
     * its ISIN (Quality ISIN-link confirm; Chavanni
     * ISIN_CHANGE). The ledger is append-only, so each live
     * entry of the source is reversed and recreated under the
     * target with the same date, quantity and cost — the
     * account-reassign pattern — in one transaction per entry
     * with deterministic copy ids, so a retry is a duplicate
     * no-op. History stays visible as reversal + recreated
     * entry; the source instrument row remains with no live
     * entries. A tax override on the source carries to the
     * target when the target has none.
     */
    fun linkInstruments(
        sourceInstrumentId: UUID,
        targetInstrumentId: UUID,
        onResult: (Boolean, String) -> Unit,
    ) {
        if (sourceInstrumentId == targetInstrumentId) {
            onResult(false, "Could not link the ISINs.")
            return
        }
        safeLaunch {
            try {
                val current = awaitCurrent()
                val sourceInstrument =
                    current.instrumentsById[sourceInstrumentId]
                val targetInstrument =
                    current.instrumentsById[targetInstrumentId]
                if (sourceInstrument == null ||
                    targetInstrument == null ||
                    !sourceInstrument.isin.isNullOrBlank() ||
                    targetInstrument.isin.isNullOrBlank()
                ) {
                    onResult(false, "Could not link the ISINs.")
                    return@safeLaunch
                }
                val reversedIds = current.events
                    .filterIsInstance<Reversal>()
                    .map { it.reversesEventId }.toSet()
                val toMove = current.events.filter { event ->
                    event !is Reversal && event.id !in reversedIds &&
                        event.meta.instrumentId == sourceInstrumentId
                }
                if (toMove.isEmpty()) {
                    onResult(false, "Could not link the ISINs.")
                    return@safeLaunch
                }
                for (event in toMove) {
                    val reversal = Reversal(
                        meta = EventMeta(
                            accountId = event.meta.accountId,
                            instrumentId = event.meta.instrumentId,
                            personId = event.meta.personId,
                            businessDate = asOf,
                            source = EventSource.MANUAL,
                            dedupKey = "isin-link-reversal:${event.id}",
                        ),
                        reversesEventId = event.id,
                        reason = "Linked to ${targetInstrument.name} " +
                            "(${targetInstrument.isin}) from Quality",
                    )
                    val copyMeta = event.meta.copy(
                        id = UUID.nameUUIDFromBytes(
                            "isin-link:${event.id}:$targetInstrumentId"
                                .toByteArray(Charsets.UTF_8),
                        ),
                        instrumentId = targetInstrumentId,
                        dedupKey = event.meta.dedupKey?.let {
                            "$it:isin-link:${event.id}"
                        } ?: "isin-link:${event.id}",
                    )
                    val copy = when (event) {
                        is Buy -> event.copy(meta = copyMeta)
                        is Sell -> event.copy(meta = copyMeta)
                        is OpeningLot -> event.copy(meta = copyMeta)
                        is com.homefolio.model.DividendReinvest ->
                            event.copy(meta = copyMeta)
                        is Dividend -> event.copy(meta = copyMeta)
                        is Interest -> event.copy(meta = copyMeta)
                        is Fee -> event.copy(meta = copyMeta)
                        is Bonus -> event.copy(meta = copyMeta)
                        is Split -> event.copy(meta = copyMeta)
                        is TransferIn -> event.copy(meta = copyMeta)
                        is TransferOut -> event.copy(meta = copyMeta)
                        is Reversal -> event.copy(meta = copyMeta)
                    }
                    source.appendEvents(listOf(reversal, copy))
                }
                // Carry the source tax override when the target
                // has no class of its own, so linking does not
                // silently drop a confirmed fund tax class.
                val sourceOverride = _taxOverrides.value[
                    TaxOverride.keyFor(sourceInstrument),
                ]
                val targetKey = TaxOverride.keyFor(targetInstrument)
                if (sourceOverride != null &&
                    _taxOverrides.value[targetKey]?.taxAssetClass == null
                ) {
                    taxOverrideStore.save(
                        sourceOverride.copy(key = targetKey),
                    )
                }
                refreshPricesAfterLedgerChange()
                onResult(
                    true,
                    "Linked ${sourceInstrument.name} to " +
                        "${targetInstrument.name} " +
                        "(${targetInstrument.isin}). Its entries now " +
                        "read as one holding.",
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) {
                    throw error
                }
                onResult(false, "Could not link the ISINs.")
            }
        }
    }

    /**
     * Tax is always per PAN: Family scope computes one estimate per person
     * and the UI sums realised gains but keeps 112A headroom per person.
     */
    /**
     * Every projection in this holder passes
     * [PortfolioData.projectionContext] — the same instrument
     * sets and account owners as the snapshot builder — so tax,
     * closed positions and holding detail replay exactly the
     * projection Holdings shows (same-day trades speculative
     * everywhere, disposals pooling the same way).
     */
    fun taxState(data: PortfolioData, scope: PanScope, fy: FiscalYear): TaxUiState {
        val effectiveDate = effectiveAsOf(data.isSample)
        val currentFy = FiscalYear.of(effectiveDate)
        val context = data.projectionContext()
        val people = when (scope) {
            PanScope.Family -> data.people
            is PanScope.PersonScope -> data.people.filter { it.id == scope.personId }
        }

        fun buildPersonTax(
            personId: UUID,
            personName: String,
            maskedIdentifier: String?,
            realizedGains: List<com.homefolio.ledger.RealizedGain>,
            speculativeAll: List<com.homefolio.ledger.SpeculativeMatch>,
            appliedEvents: List<LedgerEvent>,
            harvestingProjection: com.homefolio.ledger.ProjectionResult?,
            isUnattributed: Boolean,
        ): PersonTaxState {
            // Same-day speculative result for this FY: slab income
            // (profit) or speculation loss (carry-forward). Null
            // when a match's amount is unknown — never zero-filled,
            // and the estimator then leaves carry-forward unknown.
            val speculativeMatches = speculativeAll.filter { it.tradeDate in fy }
            val speculativeNetGain = if (
                speculativeMatches.any { it.gain == null }
            ) {
                null
            } else {
                speculativeMatches.mapNotNull { it.gain }
                    .fold(BigDecimal.ZERO, BigDecimal::add)
            }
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
            val mapped = LedgerTaxMapper.mapRealizedGains(realizedGains, info)
            // Bonus stripping (s.94(8)) wiring: the pure evaluator in
            // core:tax was previously uncalled, so a stripped loss
            // still offset other gains here. Sales are replayed in
            // date order (all years, so an earlier stripped loss
            // still raises the cost of bonus units sold this FY):
            // an ignored loss raises the original lot's cost to its
            // proceeds (gain nil) and is spread over the bonus lots
            // still held, raising their cost when they are later
            // sold or harvested. Bonus lots held at the sale are
            // reconstructed as units still open today plus bonus
            // units sold after that sale — the ledger has no
            // point-in-time lot snapshot, so a bonus lot fully sold
            // before today and never recorded as a bonus consumption
            // cannot be seen; that case stays unadjusted rather
            // than guessed. Record date is the Bonus event date
            // (ex-date fallback, said on the note).
            val bonusNotes = mutableListOf<BonusStrippingNote>()
            val bonusUnknownWarnings = mutableListOf<String>()
            val bonusAllocationByLot = mutableMapOf<String, BigDecimal>()
            val adjustedLots = mapped.lots.toMutableList()
            fun adjustLotCost(lotId: String, add: BigDecimal) {
                val idx = adjustedLots.indexOfFirst { it.id == lotId }
                if (idx < 0 || add.signum() == 0) return
                val lot = adjustedLots[idx]
                val cost = lot.costTotal ?: return
                adjustedLots[idx] = lot.copy(costTotal = cost + add)
            }
            run {
                val reversedIds = data.events
                    .filterIsInstance<Reversal>()
                    .map { it.reversesEventId }.toSet()
                fun effectivePerson(event: LedgerEvent): UUID? =
                    data.accountsById[event.meta.accountId]?.personId
                        ?: event.meta.personId
                val bonusEvents = data.events.filterIsInstance<Bonus>()
                    .filter { event ->
                        event.id !in reversedIds &&
                            event.meta.businessDate != null &&
                            if (isUnattributed) {
                                effectivePerson(event) == null
                            } else {
                                effectivePerson(event) == personId
                            }
                    }
                if (bonusEvents.isNotEmpty()) {
                    val openBonusLots = harvestingProjection?.holdings
                        .orEmpty().flatMap { it.lots }
                        .filter { it.isBonusLot }
                    // Every bonus consumption ever, for held-at-sale
                    // reconstruction and total-lot quantities.
                    val bonusSales = realizedGains.flatMap { gain ->
                        gain.consumptions.filter { it.isBonusLot }
                            .map { gain to it }
                    }
                    fun bonusLotTotalQty(lotId: String): BigDecimal {
                        val remaining = openBonusLots
                            .filter { it.sourceEventId.toString() == lotId }
                            .fold(BigDecimal.ZERO) { a, l ->
                                a + l.quantityRemaining
                            }
                        val sold = bonusSales
                            .filter {
                                it.second.lotSourceEventId?.toString() == lotId
                            }
                            .fold(BigDecimal.ZERO) { a, c ->
                                a + c.second.quantity
                            }
                        return remaining + sold
                    }
                    val salesChronological = realizedGains
                        .filter { it.businessDate != null }
                        .sortedBy { it.businessDate }
                    for (gain in salesChronological) {
                        val saleDate = gain.businessDate ?: continue
                        gain.consumptions.forEachIndexed { index, cons ->
                            val lotId = "${gain.sellEventId}:$index:" +
                                (cons.lotSourceEventId?.toString()
                                    ?: "unknown-lot")
                            if (cons.isBonusLot) {
                                // Bonus units sold: cost carries the
                                // stripped loss allocated to this lot,
                                // pro-rata to the quantity sold.
                                val sourceId = cons.lotSourceEventId
                                    ?.toString() ?: return@forEachIndexed
                                val allocated =
                                    bonusAllocationByLot[sourceId]
                                        ?: return@forEachIndexed
                                val totalQty = bonusLotTotalQty(sourceId)
                                if (totalQty.signum() > 0) {
                                    adjustLotCost(
                                        lotId,
                                        (allocated * cons.quantity)
                                            .divide(
                                                totalQty, 2,
                                                RoundingMode.HALF_UP,
                                            ),
                                    )
                                }
                                return@forEachIndexed
                            }
                            val instrument = data.instrumentsById[
                                gain.key.instrumentId,
                            ]
                            for (bonus in bonusEvents.filter {
                                it.meta.instrumentId ==
                                    gain.key.instrumentId
                            }) {
                                val recordDate =
                                    bonus.meta.businessDate ?: continue
                                if (!saleDate.isAfter(recordDate) ||
                                    saleDate.isAfter(
                                        recordDate.plusMonths(9),
                                    )
                                ) {
                                    continue
                                }
                                // Bonus lots from this action still
                                // held at the sale: open today plus
                                // sold after the sale.
                                val heldByLot = linkedMapOf<
                                    String, BonusLotHeld,
                                    >()
                                for (lot in openBonusLots.filter {
                                    it.key.instrumentId ==
                                        gain.key.instrumentId &&
                                        it.acquiredDate == recordDate
                                }) {
                                    val id = lot.sourceEventId.toString()
                                    val prev = heldByLot[id]
                                    heldByLot[id] = BonusLotHeld(
                                        lotId = id,
                                        quantity = (prev?.quantity
                                            ?: BigDecimal.ZERO) +
                                            lot.quantityRemaining,
                                        existingCostTotal =
                                            (prev?.existingCostTotal
                                                ?: BigDecimal.ZERO) +
                                                (lot.totalCostRemaining
                                                    ?: BigDecimal.ZERO),
                                    )
                                }
                                for ((soldGain, soldCons) in bonusSales) {
                                    val soldDate = soldGain.businessDate
                                        ?: continue
                                    if (soldGain.key.instrumentId !=
                                        gain.key.instrumentId ||
                                        soldCons.acquiredDate != recordDate ||
                                        !soldDate.isAfter(saleDate)
                                    ) {
                                        continue
                                    }
                                    val id = soldCons.lotSourceEventId
                                        ?.toString() ?: continue
                                    val prev = heldByLot[id]
                                    heldByLot[id] = BonusLotHeld(
                                        lotId = id,
                                        quantity = (prev?.quantity
                                            ?: BigDecimal.ZERO) +
                                            soldCons.quantity,
                                        existingCostTotal =
                                            (prev?.existingCostTotal
                                                ?: BigDecimal.ZERO) +
                                                (soldCons.costBasis
                                                    ?: BigDecimal.ZERO),
                                    )
                                }
                                if (heldByLot.isEmpty()) continue
                                val result = BonusStripping.evaluate(
                                    acquisitionDate = cons.acquiredDate,
                                    saleDate = saleDate,
                                    costTotal = cons.costBasis,
                                    saleConsiderationTotal =
                                        cons.proceedsAllocated
                                            ?: continue,
                                    isUnit = instrument?.assetClass ==
                                        AssetClass.MUTUAL_FUND ||
                                        instrument?.isin?.uppercase()
                                            ?.startsWith("INF") == true,
                                    recordDate = recordDate,
                                    bonusLotsHeld = heldByLot.values.toList(),
                                )
                                if (result.applies) {
                                    adjustLotCost(
                                        lotId, result.ignoredLoss,
                                    )
                                    result.costAddedByBonusLot
                                        .forEach { (id, add) ->
                                            bonusAllocationByLot[id] =
                                                (bonusAllocationByLot[id]
                                                    ?: BigDecimal.ZERO) + add
                                        }
                                    if (saleDate in fy) {
                                        bonusNotes += BonusStrippingNote(
                                            lotId = lotId,
                                            instrumentName = instrument
                                                ?.name ?: "Holding",
                                            saleDate = saleDate,
                                            recordDate = recordDate,
                                            ignoredLoss =
                                                result.ignoredLoss,
                                            bonusCostAdded =
                                                result.costAddedByBonusLot
                                                    .values.fold(
                                                        BigDecimal.ZERO,
                                                        BigDecimal::add,
                                                    ),
                                            bonusCostUnknown = false,
                                            warnings = result.warnings,
                                        )
                                    }
                                    // Loss ignored once; a second
                                    // bonus action must not ignore
                                    // the same loss again.
                                    break
                                } else if (result.bonusCostUnknown &&
                                    saleDate in fy
                                ) {
                                    bonusNotes += BonusStrippingNote(
                                        lotId = lotId,
                                        instrumentName = instrument
                                            ?.name ?: "Holding",
                                        saleDate = saleDate,
                                        recordDate = recordDate,
                                        ignoredLoss = BigDecimal.ZERO,
                                        bonusCostAdded = BigDecimal.ZERO,
                                        bonusCostUnknown = true,
                                        warnings = result.warnings,
                                    )
                                    bonusUnknownWarnings +=
                                        result.warnings
                                }
                            }
                        }
                    }
                }
            }
            // Stripped-loss cost still sitting in open bonus lots,
            // for harvesting: allocation pro-rata to units left.
            val bonusOpenCostByLotId: Map<String, BigDecimal> =
                bonusAllocationByLot.mapNotNull { (lotId, allocated) ->
                    val openLots = harvestingProjection?.holdings
                        .orEmpty().flatMap { it.lots }
                        .filter {
                            it.isBonusLot &&
                                it.sourceEventId.toString() == lotId
                        }
                    if (openLots.isEmpty()) return@mapNotNull null
                    val remaining = openLots.fold(BigDecimal.ZERO) { a, l ->
                        a + l.quantityRemaining
                    }
                    val sold = realizedGains.flatMap { it.consumptions }
                        .filter {
                            it.isBonusLot &&
                                it.lotSourceEventId?.toString() == lotId
                        }
                        .fold(BigDecimal.ZERO) { a, c -> a + c.quantity }
                    val total = remaining + sold
                    if (total.signum() <= 0) return@mapNotNull null
                    lotId to (allocated * remaining).divide(
                        total, 2, RoundingMode.HALF_UP,
                    )
                }.toMap()
            val rawEstimate = TaxEstimator.estimate(
                adjustedLots, fy,
                speculativeNetGain = speculativeNetGain,
                excludedSaleCount = mapped.excluded.size,
            )
            // The unattributed bucket is not a PAN: it gets no
            // 112A headroom to book against, and its estimate is
            // flagged incomplete until the gains are assigned to
            // a person (the estimator's exemption inside
            // knownTax is therefore not to be relied on).
            val estimateWithBonusWarnings = if (
                bonusUnknownWarnings.isEmpty()
            ) {
                rawEstimate
            } else {
                rawEstimate.copy(
                    warnings = rawEstimate.warnings +
                        bonusUnknownWarnings.distinct(),
                    isComplete = false,
                )
            }
            val estimate = if (isUnattributed) {
                estimateWithBonusWarnings.copy(
                    exemptionHeadroom = BigDecimal.ZERO,
                    isComplete = false,
                    warnings = estimateWithBonusWarnings.warnings +
                        "Unattributed gains: assign them to a person; " +
                        "no section 112A exemption is assumed for this bucket.",
                )
            } else {
                estimateWithBonusWarnings
            }
            val harvesting = if (fy == currentFy && harvestingProjection != null) {
                val (openLots, _) = LedgerTaxMapper.mapOpenLots(
                    harvestingProjection.holdings,
                    { instrumentId -> data.prices[instrumentId]?.pricePerUnit },
                    info,
                    asOf = effectiveDate,
                )
                Harvesting.analyse(
                    openLots = openLots.map { lot ->
                        val add = bonusOpenCostByLotId[lot.id]
                        val costTotal = lot.costTotal
                        if (add == null || costTotal == null) {
                            lot
                        } else {
                            lot.copy(costTotal = costTotal + add)
                        }
                    },
                    realisedThisFy = adjustedLots.filter {
                        it.saleDate in fy
                    },
                    asOf = effectiveDate,
                )
            } else {
                null
            }
            // Effective (non-reversed) income events only, categorised by
            // instrument asset class through core:tax's IncomeSummariser.
            val incomeEvents = appliedEvents.mapNotNull { event ->
                val date = event.meta.businessDate ?: return@mapNotNull null
                val instrument = data.instrumentsById[event.meta.instrumentId]
                val assetClass = instrument?.assetClass ?: AssetClass.OTHER
                when (event) {
                    // Reinvested IDCW is dividend income too
                    // (income.py:52), at the gross reinvested
                    // amount; unknown/non-INR amounts are left
                    // out, never read as rupees.
                    is DividendReinvest -> event.dividendAmount
                        ?.takeIf {
                            it.currency == Money.INR &&
                                it.amount.signum() > 0
                        }
                        ?.let { dividend ->
                            IncomeEvent(
                                id = event.id.toString(),
                                date = date,
                                kind = if (assetClass ==
                                    AssetClass.MUTUAL_FUND
                                ) {
                                    IncomeKind.MF_IDCW
                                } else {
                                    IncomeKind.DIVIDEND_EQUITY
                                },
                                amount = dividend.amount,
                                sourceName = instrument?.name.orEmpty(),
                                payerDomestic = instrument?.isin
                                    ?.uppercase()?.let { isin ->
                                        isin.startsWith("INE") ||
                                            isin.startsWith("IN9") ||
                                            isin.startsWith("INF")
                                    },
                            )
                        }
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
            return PersonTaxState(
                personId = personId,
                personName = personName,
                maskedIdentifier = maskedIdentifier,
                estimate = estimate,
                // Tax-free booking room after loss set-off; can differ
                // from the pure unused exemption in the estimate.
                effectiveHeadroom = if (isUnattributed) {
                    BigDecimal.ZERO
                } else {
                    TaxEstimator.exemptionHeadroom(adjustedLots, fy)
                },
                harvesting = harvesting,
                dividendsAndInterest = dividendsAndInterest,
                speculativeNetGain = speculativeNetGain,
                speculativeMatchCount = speculativeMatches.size,
                incomeSummary = incomeSummary,
                bonusStrippingNotes = bonusNotes,
                bonusCostAddedToOpenLots = bonusOpenCostByLotId.values
                    .fold(BigDecimal.ZERO, BigDecimal::add),
                excludedCount = mapped.excluded.size,
                worksheetCsv = Schedule112A.worksheet(adjustedLots, fy).toCsv(),
                isUnattributed = isUnattributed,
            )
        }

        val perPerson = people.map { person ->
            val projection = HoldingsProjector.project(
                data.events, asOf = effectiveDate,
                scope = PanScope.PersonScope(person.id),
                context = context,
            )
            buildPersonTax(
                personId = person.id,
                personName = person.displayName,
                // The person's masked PAN, never an account/
                // folio identifier presented as one.
                maskedIdentifier = person.panMasked,
                realizedGains = projection.realizedGains,
                speculativeAll = projection.speculativeMatches,
                appliedEvents = projection.appliedEvents,
                harvestingProjection = projection,
                isUnattributed = false,
            )
        }
        // Family-unattributed bucket: slices/matches/income with
        // no account owner and no attributed person. Visible in
        // tax totals and the CSV, never vanished and never
        // guessed into a person's PAN.
        val unattributed = if (scope != PanScope.Family) {
            null
        } else {
            val family = HoldingsProjector.project(
                data.events, asOf = effectiveDate,
                scope = PanScope.Family, context = context,
            )
            val ownGains = family.realizedGains.mapNotNull { gain ->
                val own = gain.consumptions.filter { it.personId == null }
                if (own.isEmpty()) return@mapNotNull null
                val unknownQty = own.filter { it.costBasis == null }
                    .fold(BigDecimal.ZERO) { acc, c -> acc + c.quantity }
                val costKnown = own.mapNotNull { it.costBasis }
                    .fold(BigDecimal.ZERO, BigDecimal::add)
                val proceeds = if (own.all { it.proceedsAllocated != null }) {
                    own.mapNotNull { it.proceedsAllocated }
                        .fold(BigDecimal.ZERO, BigDecimal::add)
                } else {
                    null
                }
                gain.copy(
                    quantity = own.fold(BigDecimal.ZERO) { acc, c -> acc + c.quantity },
                    proceeds = proceeds,
                    costBasisKnown = costKnown,
                    unknownCostQuantity = unknownQty,
                    gain = if (proceeds != null && unknownQty.signum() == 0) {
                        proceeds - costKnown
                    } else {
                        null
                    },
                    consumptions = own,
                )
            }
            val ownSpeculative = family.speculativeMatches
                .filter { it.personId == null }
            val ownEvents = family.appliedEvents
                .filter { context.effectivePersonId(it) == null }
            val hasFyActivity = ownGains.any {
                val date = it.businessDate
                date != null && date in fy
            } || ownSpeculative.any { it.tradeDate in fy } ||
                ownEvents.any { event ->
                    (event is Dividend || event is DividendReinvest ||
                        event is Interest) &&
                        event.meta.businessDate?.let { it in fy } == true
                }
            if (!hasFyActivity) {
                null
            } else {
                buildPersonTax(
                    personId = UNATTRIBUTED_PERSON_ID,
                    personName = "Unattributed — assign to a person",
                    maskedIdentifier = null,
                    realizedGains = ownGains,
                    speculativeAll = ownSpeculative,
                    appliedEvents = ownEvents,
                    harvestingProjection = null,
                    isUnattributed = true,
                )
            }
        }
        return TaxUiState(
            financialYear = fy,
            currentFinancialYear = currentFy,
            isFamilyScope = scope == PanScope.Family,
            people = perPerson,
            unattributed = unattributed,
            disclaimer = TaxDisclaimer.ESTIMATE_ONLY,
            rulesCheckedDate = TaxRulesCatalog.RULES_CHECKED_DATE,
        )
    }

    fun taxSummaryCsv(state: TaxUiState): String = buildString {
        appendLine("person,masked_identifier,financial_year,realised_gains,long_term_equity,short_term_equity,other_gains,speculative_net_gain,speculative_matches,dividends_and_interest,income_slab_taxable,income_exempt,income_conditional,estimated_special_rate_tax,exemption_112a_limit,exemption_112a_used,exemption_112a_headroom")
        (state.people + listOfNotNull(state.unattributed)).forEach { person ->
            appendLine(
                listOf(
                    csvCell(person.personName),
                    csvCell(person.maskedIdentifier ?: ""),
                    csvCell("FY ${state.financialYear.label}"),
                    person.realisedTotal.toPlainString(),
                    person.longTermEquity.toPlainString(),
                    person.shortTermEquity.toPlainString(),
                    person.otherGains.toPlainString(),
                    person.speculativeNetGain?.toPlainString() ?: "",
                    person.speculativeMatchCount.toString(),
                    person.dividendsAndInterest.toPlainString(),
                    person.slabTaxableTotal.toPlainString(),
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

    /**
     * Ledger export, scoped to [scope] like the web Holdings
     * export (`/api/export/ledger.csv?pan_id=…`): a person scope
     * exports only that PAN's events, never the whole family's.
     * Masked identifiers only; unknown stays blank.
     */
    fun ledgerCsv(
        data: PortfolioData,
        scope: PanScope = PanScope.Family,
    ): String = ledgerCsvExport(data, scope)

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
        HoldingsProjector.project(
            data.events, asOf = asOf, scope = scope,
            context = data.projectionContext(),
        ).closedPositions

    fun holdingDetail(
        data: PortfolioData,
        familySnapshot: PortfolioSnapshot,
        holdingId: String,
    ): HoldingDetailState? {
        val parts = holdingId.split("|")
        // Person scope means person detail: row, lots and events
        // all come from that person's projection, with no family
        // leak. The screen hands us the family snapshot, so a
        // person scope rebuilds its own snapshot here.
        val detailScope = _scope.value
        val context = data.projectionContext()
        val snapshot = if (detailScope is PanScope.PersonScope) {
            PortfolioSnapshotBuilder.build(data, asOf, detailScope)
        } else {
            familySnapshot
        }
        val projection = HoldingsProjector.project(
            data.events, asOf = asOf, scope = detailScope,
            context = context,
        )
        val openRow = snapshot.holdings.firstOrNull { candidate ->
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
        // The open row is merged per instrument across accounts
        // (accountRows are the per-folio parts); lots and events
        // must cover every account in the row, not only the first
        // folio drill-down happened to name. A closed row is one
        // account's position and stays that account only.
        val detailAccountIds = if (openRow != null) {
            snapshot.accountRows
                .filter { part ->
                    part.instrumentId == row.instrumentId &&
                        part.accountId in row.accountIds &&
                        (row.personId == null ||
                            part.personId == row.personId)
                }
                .map { it.accountId }
                .distinct()
                .ifEmpty { row.accountIds }
                .toSet()
        } else {
            setOf(row.accountId)
        }
        val lots = projection.holdings
            .filter {
                it.key.instrumentId == row.instrumentId &&
                    it.key.accountId in detailAccountIds
            }
            .flatMap { it.lots }
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val events = data.events
            .filter {
                it.meta.instrumentId == row.instrumentId &&
                    it.meta.accountId in detailAccountIds &&
                    it !is Reversal && it.id !in reversedIds &&
                    detailScope.includes(context.effectivePersonId(it))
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
                detailScope.includes(context.effectivePersonId(it)) &&
                (detailScope is PanScope.PersonScope || row.personId == null ||
                    context.effectivePersonId(it) == row.personId ||
                    context.effectivePersonId(it) == null)
        }
        val instrumentRows = snapshot.holdings.filter {
            it.instrumentId == row.instrumentId &&
                (detailScope is PanScope.PersonScope || row.personId == null ||
                    it.personId == row.personId)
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
        val context = data.projectionContext()
        val dated = data.events
            .filter { event ->
                event !is Reversal && event.id !in reversedIds &&
                    scope.includes(context.effectivePersonId(event)) &&
                    (instrumentId == null || event.meta.instrumentId == instrumentId) &&
                    (accountId == null || event.meta.accountId == accountId)
            }
            .mapNotNull { event ->
                val date = event.meta.businessDate ?: return@mapNotNull null
                val delta = when (event) {
                    is Buy -> event.resolvedTotalCost?.amount
                    // Lot cost joins invested, as in holdings totals.
                    is DividendReinvest -> event.resolvedTotalCost?.amount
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
            context = data.projectionContext(),
        )
        return if (series.count { it.knownValue != null } >= 2) series else emptyList()
    }

    // ----------------------------------------------------------- import

    private val statementParser = StatementParser(PdfBoxTextExtractor(application))
    private val casPasswordStore = CasPasswordStore(application)

    private val _importState = MutableStateFlow(ImportUiState())
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    /**
     * Reading/parsing/staging work for the current file, for
     * cooperative cancel. Commit work is never in here: once
     * Add starts its transaction, cancel is disabled.
     */
    private var importWorkJob: kotlinx.coroutines.Job? = null
    private var importCommitting = false

    /**
     * Cancel the file currently being read/parsed (progress
     * UI). Nothing was added; the next queued file starts.
     * Refused while committing.
     */
    fun cancelBusyImport() {
        if (!_importState.value.busy || importCommitting) return
        importWorkJob?.cancel()
        importWorkJob = null
        skipCurrentImport("Import cancelled. Nothing was added.")
    }

    /** Persisted import history (survives restart), newest first. */
    val importBatches: StateFlow<List<ImportBatch>> = importRepository.observeBatches()
        .catchStartupError(::reportStartupError)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Statement closing balances kept from committed imports
     * (oldest batch first), for Reconcile. Undoing a batch
     * removes its balances here; delete-all and backup
     * restore wipe them with the ledger they describe.
     */
    val statementSnapshots: StateFlow<List<StatementSnapshot>> =
        StatementSnapshotStore.observeCommitted(
            db = database,
            committedBatchIds = importBatches.map { batches ->
                batches
                    .filter { it.status == ImportBatchStatus.COMMITTED }
                    .associate { it.id to it.createdAt }
            },
        )
            .catchStartupError(::reportStartupError)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Cancelled legs remembered by committed folio-CAS batches:
     * preview suppresses re-imported copies of reversed rows
     * instead of resurrecting them.
     */
    private val cancelledLegMemory =
        importRepository.observeCancelledLegMemory()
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
        /** Format override chosen for this file. */
        var formatOverride: ImportFormatOverride =
            ImportFormatOverride.AUTO
        /** Expected file hash when reading a history file again. */
        var readAgainHash: String? = null
        var readAgainBatchId: UUID? = null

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
            formatOverride = ImportFormatOverride.AUTO
            readAgainHash = null
            readAgainBatchId = null
        }
    }

    private val pending = PendingImport()

    /**
     * Multi-file batch import queue (Chavanni InboxUploadTab queue,
     * adapted to one preview at a time): picked files are sorted by
     * filename and read one by one; each lands in the same review
     * flow as a single pick, and the next file starts when the
     * current one is added, skipped or fails. A failure never stops
     * the batch — its message stays on its queue row. Original
     * files are not kept after their turn.
     */
    private val _importQueue =
        MutableStateFlow<List<QueuedImport>>(emptyList())
    val importQueue: StateFlow<List<QueuedImport>> =
        _importQueue.asStateFlow()

    private var currentQueuedId: UUID? = null

    /** Notes from finished queue files, shown on the next preview. */
    private val queueNotes = mutableListOf<String>()

    private val _importFormatOverride =
        MutableStateFlow(ImportFormatOverride.AUTO)
    /** Override applied to files picked next; queued files keep theirs. */
    val importFormatOverride: StateFlow<ImportFormatOverride> =
        _importFormatOverride.asStateFlow()

    fun setImportFormatOverride(override: ImportFormatOverride) {
        _importFormatOverride.value = override
    }

    /** History batch the next pick is a read-again of, if any. */
    private var readAgainExpectation: Pair<UUID, String?>? = null

    /**
     * Arm read-again for a history batch: the next picked file is
     * checked against the batch's stored file hash, so picking a
     * different file is said out loud in the preview instead of
     * silently importing something else. The original file itself
     * is not kept on the phone (privacy), so the user re-picks it.
     */
    fun beginReadAgain(batch: ImportBatch) {
        readAgainExpectation = batch.id to batch.fileHash
    }

    fun cancelReadAgainExpectation() {
        readAgainExpectation = null
    }

    private fun updateQueued(
        id: UUID,
        status: QueuedImportStatus,
        message: String? = null,
    ) {
        _importQueue.update { queue ->
            queue.map { entry ->
                if (entry.id == id) {
                    entry.copy(
                        status = status,
                        message = message ?: entry.message,
                    )
                } else {
                    entry
                }
            }
        }
        // Terminal (done/failed/skipped): the file will not be
        // read again, so its persistable read grant goes back.
        // Every terminal path funnels through here.
        if (status in TERMINAL_QUEUE_STATUSES) {
            _importQueue.value.firstOrNull { it.id == id }?.let {
                releaseQueueGrants(listOf(it), _importQueue.value)
            }
        }
    }

    /**
     * Release the persistable read grants taken in
     * [importPickedFiles] for [released] entries. A URI another
     * still-active queue entry needs (same file picked twice)
     * keeps its grant, and a URI carrying a write grant (the
     * scheduled-backup folder) is never touched. Best-effort:
     * a grant that was never persistable releases as a no-op.
     */
    private fun releaseQueueGrants(
        released: Collection<QueuedImport>,
        remaining: List<QueuedImport>,
    ) {
        if (released.isEmpty()) return
        val stillNeeded = remaining
            .filter { it.status !in TERMINAL_QUEUE_STATUSES }
            .map { it.uri }
            .toSet()
        val resolver =
            getApplication<Application>().contentResolver
        released.map { it.uri }.distinct()
            .filterNot { it in stillNeeded }
            .forEach { uriString ->
                runCatching {
                    val uri = android.net.Uri.parse(uriString)
                    val hasWriteGrant = resolver
                        .persistedUriPermissions
                        .any { it.uri == uri && it.isWritePermission }
                    if (!hasWriteGrant) {
                        resolver.releasePersistableUriPermission(
                            uri,
                            android.content.Intent
                                .FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                }
            }
    }

    private fun markCurrentQueued(
        status: QueuedImportStatus,
        message: String? = null,
    ) {
        currentQueuedId?.let { updateQueued(it, status, message) }
    }

    /**
     * Terminal failure for the current file: record it on the queue
     * row, then start the next queued file. With no next file the
     * failure message is the import message, exactly as a single
     * pick behaved before the queue existed.
     */
    private fun failCurrentImport(message: String) {
        clearPendingImport()
        val failedName = _importQueue.value
            .firstOrNull { it.id == currentQueuedId }?.fileName
        markCurrentQueued(QueuedImportStatus.FAILED, message)
        currentQueuedId = null
        if (_importQueue.value.any {
                it.status == QueuedImportStatus.QUEUED
            }
        ) {
            queueNotes += listOfNotNull(
                failedName?.let { "$it could not be read." },
                message,
            ).joinToString(" ")
            startNextQueuedImport()
        } else {
            _importState.value = ImportUiState(message = message)
        }
    }

    /** Skip the current file and start the next queued one, if any. */
    private fun skipCurrentImport(message: String) {
        clearPendingImport()
        markCurrentQueued(QueuedImportStatus.SKIPPED, message)
        currentQueuedId = null
        if (_importQueue.value.any {
                it.status == QueuedImportStatus.QUEUED
            }
        ) {
            queueNotes += message
            startNextQueuedImport()
        } else {
            _importState.value = ImportUiState(message = message)
        }
    }

    /**
     * Start the next queued file when nothing is in flight. Called
     * after a commit/undo (user taps "Review next file"), after a
     * skip/failure (automatic), and when files are first queued.
     */
    fun advanceImportQueue() {
        if (currentQueuedId != null || _importState.value.busy) return
        if (_importState.value.phase == ImportPhase.PREVIEW) return
        startNextQueuedImport()
    }

    private fun startNextQueuedImport() {
        val next = _importQueue.value.firstOrNull {
            it.status == QueuedImportStatus.QUEUED
        } ?: return
        currentQueuedId = next.id
        updateQueued(next.id, QueuedImportStatus.READING)
        clearPendingImport()
        pending.formatOverride = next.formatOverride
        pending.readAgainBatchId = next.readAgainBatchId
        pending.readAgainHash = next.readAgainBatchId?.let { batchId ->
            importBatches.value.firstOrNull { it.id == batchId }?.fileHash
        }
        _importState.value = ImportUiState(
            busy = true,
            progressStage = "Reading your statement",
        )
        importWorkJob = viewModelScope.launch {
            try {
                val uri = android.net.Uri.parse(next.uri)
                val picked = withContext(Dispatchers.IO) {
                    readPickedFile(uri)
                }
                pending.file = picked
                if (next.fileName == null && picked.fileName != null) {
                    _importQueue.update { queue ->
                        queue.map { entry ->
                            if (entry.id == next.id) {
                                entry.copy(fileName = picked.fileName)
                            } else {
                                entry
                            }
                        }
                    }
                }
                tryParsePending(password = null, useSavedPassword = true)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: StatementImportException) {
                failCurrentImport(
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "That file could not be read (stage: read). " +
                        "Pick the original statement file and try again. " +
                        "Nothing was added.",
                )
            } catch (error: SecurityException) {
                failCurrentImport(
                    "Homefolio no longer has permission to " +
                        "read that file (stage: read). Pick the " +
                        "statement file again and try again. " +
                        "Nothing was added.",
                )
            } catch (error: Exception) {
                failCurrentImport(
                    "That file could not be read (stage: read). " +
                        "Pick the original statement file and try again. " +
                        "Nothing was added.",
                )
            }
        }
    }

    /**
     * Cancel one file by id, whatever its state: a queued file is
     * removed, the reading file is cancelled cooperatively, a
     * waiting file (password/review/mapping) is skipped. Other
     * files' work is untouched; nothing was added for this file.
     */
    fun cancelQueuedImport(id: UUID) {
        val entry = _importQueue.value.firstOrNull { it.id == id }
            ?: return
        when (entry.status) {
            QueuedImportStatus.QUEUED -> removeQueuedImport(id)
            QueuedImportStatus.READING -> {
                if (id == currentQueuedId) cancelBusyImport()
            }
            QueuedImportStatus.WAITING -> {
                if (id == currentQueuedId) {
                    _passwordPrompt.value = null
                    _sheetChoicePrompt.value = null
                    _columnMappingPrompt.value = null
                    skipCurrentImport(
                        "Skipped. Nothing was added from that file.",
                    )
                }
            }
            QueuedImportStatus.DONE,
            QueuedImportStatus.FAILED,
            QueuedImportStatus.SKIPPED -> Unit
        }
    }

    /** Cancel every waiting/queued file; current review stays. */
    fun cancelAllQueuedImports() {
        clearQueuedImports()
    }

    /** Remove one waiting file from the queue (never the current). */
    fun removeQueuedImport(id: UUID) {
        val queue = _importQueue.value
        val remaining = queue.filterNot {
            it.id == id &&
                it.status == QueuedImportStatus.QUEUED
        }
        _importQueue.value = remaining
        releaseQueueGrants(queue - remaining.toSet(), remaining)
    }

    /** Clear every waiting file; the current file is untouched. */
    fun clearQueuedImports() {
        val queue = _importQueue.value
        val remaining = queue.filterNot {
            it.status == QueuedImportStatus.QUEUED
        }
        _importQueue.value = remaining
        releaseQueueGrants(queue - remaining.toSet(), remaining)
    }

    /** Clear finished queue rows once the batch is done. */
    fun clearFinishedQueue() {
        val queue = _importQueue.value
        val remaining = queue.filter {
            it.status == QueuedImportStatus.QUEUED ||
                it.status == QueuedImportStatus.READING ||
                it.status == QueuedImportStatus.WAITING
        }
        _importQueue.value = remaining
        // Grants already went back at the terminal transition;
        // releasing again is a harmless no-op safety net.
        releaseQueueGrants(queue - remaining.toSet(), remaining)
    }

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
     * Import picked statement files: queue them sorted by filename
     * and read them one by one (see [_importQueue]). Each file is
     * read via ContentResolver, format-detected by content (or the
     * chosen override), parsed on IO, classified against the live
     * ledger, and lands in PREVIEW for review before anything is
     * added. Encrypted PDFs try the remembered password first,
     * then prompt. Any failure writes nothing, is recorded on the
     * file's queue row, and does not stop the rest of the batch.
     */
    fun importPickedFiles(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) {
            cancelReadAgainExpectation()
            return
        }
        val override = _importFormatOverride.value
        val readAgain = readAgainExpectation
        readAgainExpectation = null
        // Keep read permission while files wait their turn; the
        // picker grant alone can expire before a later file starts.
        val resolver = getApplication<Application>().contentResolver
        uris.forEach { uri ->
            runCatching {
                resolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        viewModelScope.launch {
            // Onboarding preparation (sample clear) must land
            // before classification/commit see the ledger.
            firstRunImportPrep?.join()
            val entries = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    var name: String? = null
                    var size: Long? = null
                    runCatching {
                        resolver.query(
                            uri,
                            arrayOf(
                                android.provider.OpenableColumns
                                    .DISPLAY_NAME,
                                android.provider.OpenableColumns.SIZE,
                            ),
                            null, null, null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(
                                    android.provider.OpenableColumns
                                        .DISPLAY_NAME,
                                )
                                if (nameIdx >= 0) {
                                    name = runCatching {
                                        cursor.getString(nameIdx)
                                    }.getOrNull()
                                }
                                val sizeIdx = cursor.getColumnIndex(
                                    android.provider.OpenableColumns.SIZE,
                                )
                                if (sizeIdx >= 0 &&
                                    !cursor.isNull(sizeIdx)
                                ) {
                                    size = runCatching {
                                        cursor.getLong(sizeIdx)
                                    }.getOrNull()
                                }
                            }
                        }
                    }
                    QueuedImport(
                        id = UUID.randomUUID(),
                        uri = uri.toString(),
                        fileName = name,
                        sizeBytes = size,
                        formatOverride = override,
                    )
                }.sortedWith(
                    compareBy<QueuedImport> {
                        it.fileName?.lowercase() ?: "\uFFFF"
                    }.thenBy { it.uri },
                )
            }
            val withReadAgain = if (readAgain == null) {
                entries
            } else {
                entries.mapIndexed { index, entry ->
                    if (index == 0) {
                        entry.copy(readAgainBatchId = readAgain.first)
                    } else {
                        entry
                    }
                }
            }
            _importQueue.update { it + withReadAgain }
            advanceImportQueue()
        }
    }

    /** Single-file pick (first-run and older call sites). */
    fun importPickedFile(uri: android.net.Uri) {
        importPickedFiles(listOf(uri))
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
        _importState.update {
            it.copy(busy = true, progressStage = "Opening your statement")
        }
        importWorkJob = viewModelScope.launch {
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
        // "Skip this file" exit (§6.3): this file is skipped,
        // other queued files continue, nothing was changed.
        _passwordPrompt.value = null
        skipCurrentImport(
            "Skipped. Nothing was added from that file.",
        )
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
        _importState.update {
            it.copy(
                busy = true, message = null,
                progressStage = "Reading your statement",
            )
        }
        importWorkJob = viewModelScope.launch {
            pending.file = picked
            val done = tryParsePending(password = null, useSavedPassword = true)
            if (done) _sheetChoicePrompt.value = null
        }
    }

    fun cancelSheetChoice() {
        skipCurrentImport(
            "Import cancelled. Nothing was added.",
        )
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
        _importState.update {
            it.copy(busy = true, progressStage = "Checking your statement")
        }
        importWorkJob = viewModelScope.launch {
            try {
                val analysis = withContext(Dispatchers.Default) {
                    ColumnMapper.analyze(data, mapping)
                }
                if (analysis.errors.isNotEmpty()) {
                    _importState.update { it.copy(busy = false, progressStage = null) }
                    _columnMappingPrompt.value = prompt.copy(
                        busy = false,
                        questions = analysis.questions,
                        error = analysis.errors.joinToString(" "),
                    )
                    return@launch
                }
                val answerable = analysis.questions.blockingAnswerable()
                if (answerable.isNotEmpty()) {
                    _importState.update { it.copy(busy = false, progressStage = null) }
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
                    _importState.update { it.copy(busy = false, progressStage = null) }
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
                val parsed = withContext(Dispatchers.Default) {
                    ColumnMapper.parse(data, mapping)
                }
                if (parsed.transactions.isEmpty() && parsed.holdings.isEmpty()) {
                    _importState.update { it.copy(busy = false, progressStage = null) }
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
                val fileHash = withContext(Dispatchers.Default) {
                    StatementFormatDetector.sha256Hex(picked.bytes)
                }
                val alreadyImported = importBatches.value.any {
                    it.fileHash == fileHash &&
                        it.parserVersion == INGEST_PARSER_VERSION &&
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
                _importState.update {
                    it.copy(busy = false, progressStage = null)
                }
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
        _importState.update { it.copy(busy = false, progressStage = null) }
        if (pending.editingFromPreview) {
            // Editing the staged preview: cancelling returns to
            // the preview untouched, it does not discard it.
            pending.editingFromPreview = false
            _columnMappingPrompt.value = null
            return
        }
        skipCurrentImport(
            "Import cancelled. Nothing was added.",
        )
    }

    /**
     * Manual-entry escape from the mapper/sheet dialogs: abandon
     * the file import (nothing saved, nothing added) so the user
     * can add the holding by hand instead.
     */
    fun abandonImportForManualEntry() {
        // Queued files behind this one stay queued; the Inbox
        // queue card can resume them ("Review next file").
        markCurrentQueued(
            QueuedImportStatus.SKIPPED,
            "Skipped for manual entry. Nothing was added.",
        )
        currentQueuedId = null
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
        // Analyze over a large table is CPU work: off Main,
        // with Add disabled (busy) until the mapper opens.
        _importState.update {
            it.copy(busy = true, progressStage = "Checking your statement")
        }
        importWorkJob = viewModelScope.launch {
            val analysis = withContext(Dispatchers.Default) {
                ColumnMapper.analyze(data, mapping)
            }
            pending.editingFromPreview = true
            _importState.update {
                it.copy(busy = false, progressStage = null)
            }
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
                    val savedParsed = withContext(Dispatchers.Default) {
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
        val analysis = withContext(Dispatchers.Default) {
            ColumnMapper.analyze(data, base)
        }
        _importState.update { it.copy(busy = false, progressStage = null) }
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
        markCurrentQueued(QueuedImportStatus.WAITING)
        return true
    }

    private suspend fun stageParsedPreview(
        result: ParseResult,
        picked: PendingStatementFile,
        fileHash: String,
        alreadyImported: Boolean,
    ): Boolean {
        _importState.update {
            it.copy(
                busy = true,
                progressStage = "Checking against your ledger",
            )
        }
        val current = awaitCurrent()
        val readAgainHash = pending.readAgainHash
        val readAgainBatchId = pending.readAgainBatchId
        val committedKeys = importBatches.value
            .filter {
                it.status == ImportBatchStatus.COMMITTED &&
                    it.fileHash != null && it.parserVersion != null
            }
            .map { FileImportKey(it.fileHash!!, it.parserVersion!!) }
            .toSet()
        val cancelledMemory = cancelledLegMemory.value
        // Classification (buildPreview), identity resolution and
        // needs-review mapping over a large statement are CPU
        // work: Default, never Main. This ran on Main and froze
        // the UI after the picker (ANR "kill app or wait").
        val staged = withContext(Dispatchers.Default) {
            val existing = existingTransactions(current)
            val preview = buildPreview(
                result = result,
                fileName = picked.fileName,
                existing = existing,
                fileHash = fileHash,
                committedFileKeys = committedKeys,
                cancelledMemory = cancelledMemory,
            )
            val resolver = StatementIdentityResolver(current, preview.source)
            preview.transactions.forEach { resolver.resolve(it.transaction) }
            preview.holdings.forEach { resolver.resolve(it) }
            val reviewRows = needsReviewRows(preview, resolver)
            val existingById = existing.associateBy { it.id }
            Triple(preview, resolver, reviewRows) to existingById
        }
        // Cooperative cancel: a cancelled read must not publish
        // a preview over the skip/next-file state.
        currentCoroutineContext().ensureActive()
        val (preview, resolver, reviewRows) = staged.first
        val existingById = staged.second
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
        val stagedState = ImportUiState(
            preview = preview,
            phase = ImportPhase.PREVIEW,
            resolver = resolver,
            fileHash = fileHash,
            needsReview = reviewRows,
            reviewEdits = defaultReviewEdits(reviewRows),
            conflictExisting = preview.transactions.mapNotNull { row ->
                val conflict = row.classification
                    as? Classification.Conflict ?: return@mapNotNull null
                existingById[conflict.existingId]
                    ?.let { row.index to it }
            }.toMap(),
            message = listOfNotNull(
                // Earlier queue files that failed/were skipped are
                // said here, not buried on the Inbox queue card.
                queueNotes.joinToString(" ").ifEmpty { null },
                when {
                    readAgainBatchId != null && readAgainHash == null ->
                        "Reading this file again: the earlier import " +
                            "has no stored file fingerprint, so this " +
                            "cannot be checked against it. Rows " +
                            "already in your ledger are marked " +
                            "Duplicate."
                    readAgainBatchId != null &&
                        readAgainHash != fileHash ->
                        "This is not the same file as the history " +
                            "entry you chose to read again (the " +
                            "file fingerprint differs). Review it " +
                            "as a new statement, or cancel and pick " +
                            "the original file."
                    readAgainBatchId != null ->
                        "This is the same file as that history " +
                            "entry. Rows already in your ledger " +
                            "are marked Duplicate, and committing " +
                            "it again adds nothing new."
                    preview.alreadyImported || alreadyImported ->
                        "You have imported this exact file before. " +
                            "Rows already in your ledger are marked " +
                            "Duplicate, and committing it again " +
                            "adds nothing."
                    else -> null
                },
            ).joinToString(" ").ifEmpty { null },
            usedSavedMappingSignature = pending.usedSavedSignature,
            pendingMappingRemember = pending.pendingSave != null,
            canEditMapping = pending.previewMapping != null &&
                pending.mappingData != null && pending.file != null,
        )
        // Warm the row-plan cache on Default BEFORE publishing:
        // its lazy first read otherwise runs planImportRows over
        // the whole preview in composition on Main (the
        // close-app/ANR class).
        withContext(Dispatchers.Default) {
            stagedState.commitCount
            stagedState.blockers
            stagedState.blockingReviewCount
        }
        currentCoroutineContext().ensureActive()
        _importState.value = stagedState
        queueNotes.clear()
        markCurrentQueued(QueuedImportStatus.WAITING)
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
        val override = pending.formatOverride
        val fileHash = withContext(Dispatchers.Default) {
            StatementFormatDetector.sha256Hex(picked.bytes)
        }
        val alreadyImported = importBatches.value.any {
            it.fileHash == fileHash &&
                it.parserVersion == INGEST_PARSER_VERSION &&
                it.status == ImportBatchStatus.COMMITTED
        }
        // Match-columns override: skip broker detection entirely and
        // go straight to saved mapping / column mapper.
        if (override == ImportFormatOverride.MATCH_COLUMNS) {
            if (tryAutoMapOrPrompt(picked, fileHash, alreadyImported)) {
                return true
            }
            failCurrentImport(
                "Columns could not be matched in that file: it is " +
                    "not a readable CSV or Excel statement. Pick a " +
                    "CSV/XLSX export, or choose Auto-detect and try " +
                    "again. Nothing was added.",
            )
            return true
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
        _importState.update {
            it.copy(busy = true, progressStage = "Reading your statement")
        }
        try {
            val result = withContext(Dispatchers.IO) {
                parseWithOverride(
                    picked = picked,
                    override = override,
                    password = password,
                    useSavedPassword = useSavedPassword,
                    onSavedPasswordTried = { savedPasswordTried = true },
                )
            }
            if (result.transactions.isEmpty() && result.holdings.isEmpty()) {
                // Before giving up on an unrecognised CSV/XLSX, check saved
                // column mappings or offer the interactive Column Mapper UI.
                // An explicit override is never second-guessed by the
                // mapper: the chosen parser read no rows, and that
                // is the answer to report.
                if (override == ImportFormatOverride.AUTO &&
                    result.source == SourceKind.UNKNOWN &&
                    tryAutoMapOrPrompt(picked, fileHash, alreadyImported)
                ) {
                    return true
                }
                failCurrentImport(
                    result.warnings.firstOrNull()
                        ?: "No transactions or holdings were recognised " +
                        "in that file. Check it is a detailed CAS or " +
                        "broker statement export.",
                )
                return true
            }
            return stageParsedPreview(result, picked, fileHash, alreadyImported)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: SheetChoiceRequiredException) {
            _importState.update { it.copy(busy = false, progressStage = null) }
            _passwordPrompt.value = null
            _columnMappingPrompt.value = null
            _sheetChoicePrompt.value = SheetChoicePromptState(
                fileName = sanitizeFileName(picked.fileName) ?: "Statement workbook",
                sheets = error.sheets,
                message = error.message ?: "Choose which sheet to read from this workbook.",
            )
            markCurrentQueued(QueuedImportStatus.WAITING)
            return false
        } catch (error: WrongPdfPasswordException) {
            _importState.update { it.copy(busy = false, progressStage = null) }
            _sheetChoicePrompt.value = null
            _columnMappingPrompt.value = null
            _passwordPrompt.value = PasswordPromptState(
                fileName = sanitizeFileName(picked.fileName) ?: "Statement PDF",
                error = if (password != null || savedPasswordTried) {
                    // §8.1 short form, inline in the password sheet.
                    "Check the password and try again. Nothing " +
                        "on this phone was changed. $CAS_PASSWORD_HINT"
                } else {
                    null
                },
                busy = false,
            )
            markCurrentQueued(QueuedImportStatus.WAITING)
            return false
        } catch (error: StatementImportException) {
            // The parser already wrote a staged, actionable message
            // (empty file, web page saved instead of attachment,
            // password-protected ZIP, unreadable spreadsheet...).
            // Surface it verbatim; a generic line would throw away
            // the one clue the user can act on.
            failCurrentImport(
                error.message?.takeIf { it.isNotBlank() }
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
            failCurrentImport(
                error.message?.takeIf { it.isNotBlank() }
                    ?: "That PDF could not be read (stage: extract). " +
                    "Download the original statement attachment " +
                    "and pick that file. Nothing was added.",
            )
            return true
        } catch (error: Exception) {
            failCurrentImport(
                "That statement could not be read " +
                    "(stage: parse). Check it is a supported CAMS, " +
                    "KFintech, MFCentral, NSDL, CDSL or broker " +
                    "statement, then try again. Nothing was added.",
            )
            return true
        } catch (error: LinkageError) {
            // A parser class failing to initialize (v0.4.8: ICU
            // rejected a Java-only regex flag in a static
            // initializer) is an Error, not an Exception — it must
            // surface as a staged import failure, never crash the
            // app, including from the onboarding import entry.
            failCurrentImport(
                "That statement could not be read " +
                    "(stage: parse). Check it is a supported CAMS, " +
                    "KFintech, MFCentral, NSDL, CDSL or broker " +
                    "statement, then try again. Nothing was added.",
            )
            return true
        }
    }

    /**
     * Parse honouring the format override. Tabular overrides force
     * the chosen core parser; CAS/JSON overrides refuse a file of
     * the wrong container kind instead of letting content detection
     * quietly read it as something else. Runs on IO.
     */
    private fun parseWithOverride(
        picked: PendingStatementFile,
        override: ImportFormatOverride,
        password: CharArray?,
        useSavedPassword: Boolean,
        onSavedPasswordTried: () -> Unit,
    ): ParseResult {
        val detected = StatementFormatDetector.detect(
            picked.bytes, picked.fileName, picked.mimeType,
        )
        fun wrongKind(expected: String): Nothing =
            throw StatementImportException(
                ImportStage.ROUTE,
                "You chose \"${override.label}\" but that file is " +
                    "not $expected. Choose Auto-detect, or pick the " +
                    "matching statement file. Nothing was added.",
            )
        val forced = override.tabularParser
        if (forced != null) {
            return try {
                when (detected) {
                    StatementFormat.XLSX -> XlsxImport.parse(
                        picked.bytes,
                        forced = forced,
                        selectedSheet = pending.selectedSheet,
                        fileName = picked.fileName,
                    )
                    StatementFormat.CSV -> TabularParsers.parseCsv(
                        picked.bytes,
                        forced = forced,
                        fileName = picked.fileName,
                    )
                    else -> wrongKind("a CSV or Excel export")
                }
            } catch (error: SheetChoiceRequiredException) {
                throw error
            } catch (error: StatementImportException) {
                throw error
            } catch (error: Exception) {
                throw StatementImportException(
                    ImportStage.PARSE,
                    "That file could not be read as " +
                        "${override.label} (stage: parse). " +
                        (error.message?.let {
                            com.homefolio.ingest.maskPansInText(it)
                                .take(200) + " "
                        } ?: "") +
                        "Check the export, or choose Auto-detect. " +
                        "Nothing was added.",
                    error,
                )
            }
        }
        return when (override) {
            ImportFormatOverride.CHAVANNI_CSV -> {
                if (detected != StatementFormat.CSV &&
                    detected != StatementFormat.XLSX
                ) {
                    wrongKind("a CSV or Excel file")
                }
                val extracted = statementParser.extractTabularForMapping(
                    picked.bytes, picked.fileName, picked.mimeType,
                    pending.selectedSheet,
                ) ?: throw StatementImportException(
                    ImportStage.PARSE,
                    "That file could not be read as a Chavanni CSV " +
                        "template (stage: parse): no heading row " +
                        "was found. Download the template from " +
                        "Inbox and fill that in. Nothing was added.",
                )
                try {
                    ChavanniCsvParser.parse(extracted.first)
                } catch (error: Exception) {
                    throw StatementImportException(
                        ImportStage.PARSE,
                        "That file could not be read as a Chavanni " +
                            "CSV template (stage: parse). " +
                            (error.message?.let {
                                com.homefolio.ingest
                                    .maskPansInText(it).take(200) + " "
                            } ?: "") +
                            "Nothing was added.",
                        error,
                    )
                }
            }
            ImportFormatOverride.CAS_PDF -> {
                if (detected != StatementFormat.PDF &&
                    detected != StatementFormat.ZIP
                ) {
                    wrongKind("a CAS PDF")
                }
                val result = statementParser.parseWithSavedPasswords(
                    picked.bytes, picked.fileName, picked.mimeType,
                    password,
                    selectedSheet = pending.selectedSheet,
                ) {
                    if (!useSavedPassword) {
                        emptyList()
                    } else {
                        val saved = casPasswordStore.load()
                        if (saved != null) onSavedPasswordTried()
                        listOfNotNull(saved)
                    }
                }
                val casSources = setOf(
                    SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
                    SourceKind.MFCENTRAL_CAS, SourceKind.NSDL_CAS,
                    SourceKind.CDSL_CAS,
                )
                if (result.source !in casSources &&
                    (result.transactions.isNotEmpty() ||
                        result.holdings.isNotEmpty())
                ) {
                    throw StatementImportException(
                        ImportStage.ROUTE,
                        "You chose \"CAS PDF\" but that PDF read as " +
                            "a different statement, not a CAMS, " +
                            "KFintech, MFCentral, NSDL or CDSL CAS. " +
                            "Choose Auto-detect to import it as " +
                            "read. Nothing was added.",
                    )
                }
                result
            }
            ImportFormatOverride.STATEMENT_JSON -> {
                if (detected == StatementFormat.PDF ||
                    detected == StatementFormat.ZIP ||
                    detected == StatementFormat.XLSX
                ) {
                    wrongKind("a statement-v1 JSON file")
                }
                // Synthetic name/mime force the JSON route for a
                // misnamed file; content sniffing already ran above.
                statementParser.parse(
                    picked.bytes, "statement.json",
                    "application/json", password,
                    selectedSheet = pending.selectedSheet,
                )
            }
            else -> statementParser.parseWithSavedPasswords(
                picked.bytes, picked.fileName, picked.mimeType,
                password,
                selectedSheet = pending.selectedSheet,
            ) {
                if (!useSavedPassword) {
                    emptyList()
                } else {
                    val saved = casPasswordStore.load()
                    if (saved != null) onSavedPasswordTried()
                    listOfNotNull(saved)
                }
            }
        }
    }

    /** Per-row conflict decision: keep existing / keep both / replace. */
    fun setConflictChoice(index: Int, choice: RowConflictChoice) {
        _importState.update { state ->
            // Only a real conflict row in this preview may carry
            // a choice; a stale answer becomes a commit blocker
            // ("names row X, which is not a conflict") with no
            // user-fixable exit in review.
            val row = state.preview?.transactions
                ?.firstOrNull { it.index == index }
            if (state.phase != ImportPhase.PREVIEW || state.busy ||
                row?.classification !is Classification.Conflict
            ) {
                state
            } else {
                state.copy(
                    conflictChoices = state.conflictChoices + (index to choice),
                )
            }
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
        _importState.update { state ->
            val row = state.needsReview.firstOrNull { it.index == index }
                ?: return@update state
            // Unfixable rows stay excluded whatever the toggle
            // says: including one can never add it and must
            // never block Add.
            val effective = if (row.fixableByEdit) {
                edit
            } else {
                edit.copy(included = false)
            }
            state.copy(reviewEdits = state.reviewEdits + (index to effective))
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
        // Included needs-review rows that still cannot be added
        // block commit at the state layer too, not only via the
        // disabled Add button: committing past them would silently
        // drop rows the user kept included.
        if (state.blockingReviewCount > 0) {
            _importState.update {
                it.copy(
                    message = "Fix or exclude " +
                        "${state.blockingReviewCount} needs-review " +
                        (if (state.blockingReviewCount == 1) {
                            "row"
                        } else {
                            "rows"
                        }) +
                        " above before adding. Nothing was added.",
                )
            }
            return
        }
        _importState.update {
            it.copy(
                busy = true, message = null,
                progressStage = "Adding rows to your ledger",
            )
        }
        importCommitting = true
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
                // Unfixable needs-review rows are skipped, never
                // blocking and never silently included (the
                // repository refuses an included row that still
                // needs review, which read as "Add doesn't work").
                val unfixableIndexes = state.needsReview
                    .filter { !it.fixableByEdit }
                    .map { it.index }.toSet()
                val effectiveReviewEdits = state.reviewEdits.mapValues {
                    (index, edit) ->
                    if (index in unfixableIndexes) {
                        edit.copy(included = false)
                    } else {
                        edit
                    }
                }
                val effectiveExcluded =
                    state.excludedIndexes + unfixableIndexes
                // Plan over the whole preview + ledger ids: CPU,
                // off Main (repository commit does the same).
                val plan = withContext(Dispatchers.Default) {
                    val reversedIds = current.events
                        .filterIsInstance<Reversal>()
                        .map { it.reversesEventId }.toSet()
                    val currentExistingIds = current.events
                        .filter { it !is Reversal && it.id !in reversedIds }
                        .map { it.id }.toSet()
                    planImportRows(
                        preview, state.conflictChoices,
                        excludedIndexes = effectiveExcluded,
                        currentExistingIds = currentExistingIds,
                        settledRemainderIndexes =
                            state.settledRemainderIndexes,
                    )
                }
                if (plan.blockers.isNotEmpty()) {
                    _importState.update {
                        it.copy(
                            busy = false,
                            progressStage = null,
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
                        reviewEdits = effectiveReviewEdits,
                        excludedIndexes = effectiveExcluded,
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
                val encodedToSave = if (result.alreadyImported) {
                    null
                } else {
                    pendingSave?.encodedToPersistOnCommit(true)
                }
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
                markCurrentQueued(
                    QueuedImportStatus.DONE,
                    if (result.alreadyImported) {
                        "Already imported; nothing added again."
                    } else {
                        "${result.inserted} rows added."
                    },
                )
                currentQueuedId = null
                val consentGranted =
                    privacy.value.feedConsent.state == ConsentState.GRANTED
                _importState.value = state.copy(
                    phase = ImportPhase.COMMITTED,
                    priceRefreshConsentNeeded = !consentGranted &&
                        !result.alreadyImported,
                    batch = result.batch,
                    commitResult = result,
                    busy = false,
                    progressStage = null,
                    // Show every skip reason, not just the first:
                    // needs-review rows must not hide conflicts (or
                    // the reverse), or the committed counts cannot
                    // be checked against the approved preview.
                    message = listOfNotNull(
                        if (result.alreadyImported) {
                            "This exact file was already imported; " +
                                "nothing was added again."
                        } else {
                            null
                        },
                        mappingSaveNote,
                        // Unfixable rows start excluded, so the
                        // repository counts them as excluded, not
                        // needs-review skipped; say them here or
                        // they would vanish from the accounting.
                        state.unfixableReviewCount
                            .takeIf { it > 0 && !result.alreadyImported }
                            ?.let {
                                "$it " + if (it == 1) {
                                    "row could not be added from this " +
                                        "statement and was skipped; " +
                                        "add it manually if it belongs " +
                                        "in your ledger."
                                } else {
                                    "rows could not be added from this " +
                                        "statement and were skipped; " +
                                        "add them manually if they " +
                                        "belong in your ledger."
                                }
                            },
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
                        // No consent: say so in the committed state
                        // instead of leaving holdings silently
                        // unpriced; the flag lets the UI offer Allow.
                        if (!consentGranted && !result.alreadyImported) {
                            "Prices were not fetched: allow price feeds " +
                                "in Privacy centre to price these holdings."
                        } else {
                            null
                        },
                    ).joinToString(" ").ifEmpty { null },
                )
                // Post-import refresh (Chavanni immediate.py): consent
                // granted -> fetch now; otherwise prompt above stands.
                if (consentGranted && !result.alreadyImported) {
                    refreshPrices(importTriggered = true)
                }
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
                        progressStage = null,
                        message = "Those transactions could not be added " +
                            "(stage: commit: $cause). Nothing was changed.",
                    )
                }
            } finally {
                importCommitting = false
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
                refreshPricesAfterLedgerChange()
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
        releaseQueueGrants(_importQueue.value, emptyList())
        _importQueue.value = emptyList()
        currentQueuedId = null
        queueNotes.clear()
        readAgainExpectation = null
        _importState.value = ImportUiState()
    }

    /**
     * Discard the preview: a stashed mapping is dropped unsaved.
     * In a batch this skips to the next queued file.
     */
    fun cancelImport() {
        skipCurrentImport(
            "Import cancelled. Nothing was added.",
        )
    }

    companion object {
        const val FAMILY_SCOPE_ID: String = "family"
        private const val GRANT_OR_APP_OPEN_DEDUP_KEY = "grant-or-app-open"
        private const val MAX_STATEMENT_BYTES = 64 * 1024 * 1024
        private val TERMINAL_QUEUE_STATUSES = setOf(
            QueuedImportStatus.DONE,
            QueuedImportStatus.FAILED,
            QueuedImportStatus.SKIPPED,
        )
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


/** One bonus-stripping evaluation shown on the Tax realised tab. */
data class BonusStrippingNote(
    val lotId: String,
    val instrumentName: String,
    val saleDate: LocalDate,
    /** Bonus record date used (the Bonus event date; ex-date fallback). */
    val recordDate: LocalDate,
    /** Loss ignored under s.94(8); zero when unknown, never a guess. */
    val ignoredLoss: BigDecimal,
    val bonusCostAdded: BigDecimal,
    /** True when the rule may apply but a figure is unknown. */
    val bonusCostUnknown: Boolean,
    val warnings: List<String> = emptyList(),
)

/**
 * Alert-rule settings from the Inbox rules panel. Per-rule severity
 * is applied over the engine result (the engine config carries one
 * severity); enabled/thresholds go into [Alerts.Config] directly.
 */
data class AlertRuleSettings(
    val enabled: Set<Alerts.RuleId> = Alerts.RuleId.entries.toSet(),
    val severityByRule: Map<Alerts.RuleId, Alerts.Severity> =
        Alerts.RuleId.entries.associateWith { Alerts.Severity.WARNING },
    val headroomMinInr: BigDecimal = BigDecimal(50_000),
    /** MM-DD; null start = year-round. */
    val headroomWindowStartMmDd: String? = "03-01",
    val headroomWindowEndMmDd: String? = "03-31",
    /** Null = per-source default limit. */
    val statementMaxAgeDays: Int? = null,
    /** Null = per-feed default limit. */
    val priceMaxAgeDays: Int? = null,
    val concentrationPerPerson: Boolean = false,
) {
    fun toConfig(concentrationLimitPct: Int): Alerts.Config =
        Alerts.Config(
            enabled = enabled,
            concentrationMaxPct = BigDecimal(concentrationLimitPct),
            concentrationPerPerson = concentrationPerPerson,
            statementMaxAgeDays = statementMaxAgeDays,
            priceMaxAgeDays = priceMaxAgeDays,
            headroomMinInr = headroomMinInr,
            headroomWindowStartMmDd = headroomWindowStartMmDd,
            headroomWindowEndMmDd = headroomWindowEndMmDd,
        )

    fun encode(): String = listOf(
        "v1",
        "enabled=" + enabled.joinToString(",") { it.name },
        "sev=" + severityByRule.entries.joinToString(",") {
            "${it.key.name}:${it.value.name}"
        },
        "headroom=" + headroomMinInr.stripTrailingZeros().toPlainString(),
        "winStart=" + (headroomWindowStartMmDd ?: ""),
        "winEnd=" + (headroomWindowEndMmDd ?: ""),
        "stmtDays=" + (statementMaxAgeDays?.toString() ?: ""),
        "priceDays=" + (priceMaxAgeDays?.toString() ?: ""),
        "perPerson=" + if (concentrationPerPerson) "1" else "0",
    ).joinToString("|")

    companion object {
        /** Tolerant decode: unknown/garbled fields keep defaults. */
        fun decode(encoded: String): AlertRuleSettings {
            if (encoded.isBlank()) return AlertRuleSettings()
            val fields = encoded.split('|').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else {
                    part.substring(0, idx) to part.substring(idx + 1)
                }
            }.toMap()
            val defaults = AlertRuleSettings()
            val enabled = fields["enabled"]?.let { raw ->
                if (raw.isEmpty()) {
                    emptySet()
                } else {
                    raw.split(',').mapNotNull { name ->
                        Alerts.RuleId.entries
                            .firstOrNull { it.name == name }
                    }.toSet()
                }
            } ?: defaults.enabled
            val severity = defaults.severityByRule.toMutableMap()
            fields["sev"]?.split(',')?.forEach { entry ->
                val parts = entry.split(':')
                if (parts.size == 2) {
                    val rule = Alerts.RuleId.entries
                        .firstOrNull { it.name == parts[0] }
                    val sev = Alerts.Severity.entries
                        .firstOrNull { it.name == parts[1] }
                    if (rule != null && sev != null) severity[rule] = sev
                }
            }
            fun mmDd(key: String, fallback: String?): String? =
                when (val raw = fields[key]) {
                    null -> fallback
                    "" -> null
                    else -> raw.takeIf {
                        Regex("""^\d{2}-\d{2}$""").matches(it)
                    } ?: fallback
                }
            return AlertRuleSettings(
                enabled = enabled,
                severityByRule = severity,
                headroomMinInr = fields["headroom"]
                    ?.toBigDecimalOrNull() ?: defaults.headroomMinInr,
                headroomWindowStartMmDd = mmDd(
                    "winStart", defaults.headroomWindowStartMmDd,
                ),
                headroomWindowEndMmDd = mmDd(
                    "winEnd", defaults.headroomWindowEndMmDd,
                ),
                statementMaxAgeDays = fields["stmtDays"]?.toIntOrNull(),
                priceMaxAgeDays = fields["priceDays"]?.toIntOrNull(),
                concentrationPerPerson = fields["perPerson"] == "1",
            )
        }
    }
}

/**
 * Format override for the next picked file(s): force a specific
 * parser instead of auto-detecting. Tabular overrides call the
 * core parser directly with `forced =`, so a misdetected broker
 * file is read by the chosen broker's rules or refused by them —
 * never silently read by another broker's.
 */
enum class ImportFormatOverride(val label: String, val hint: String) {
    AUTO("Auto-detect", "Work out the format from the file itself."),
    CAS_PDF(
        "CAS PDF",
        "CAMS, KFintech, MFCentral, NSDL or CDSL consolidated statement.",
    ),
    ZERODHA("Zerodha tradebook", "Console tradebook CSV or XLSX."),
    GROWW("Groww", "Groww order-history / statement export."),
    KUVERA("Kuvera", "Kuvera transactions export."),
    UPSTOX("Upstox tradebook", "Upstox tradebook export."),
    KOTAK_NEO("Kotak Neo", "Kotak Neo trade report."),
    DEPOSITORY_TABULAR(
        "CDSL Easi / depository file",
        "CDSL Easi transaction file or transaction-cum-holding CSV.",
    ),
    GENERIC_CSV(
        "Generic broker CSV/XLSX",
        "Read with the generic column aliases, no broker rules.",
    ),
    CHAVANNI_CSV(
        "Chavanni CSV template",
        "The downloadable template format (account, pan, kind, …).",
    ),
    STATEMENT_JSON(
        "Statement-v1 JSON",
        "A statement-v1 JSON file, even if misnamed.",
    ),
    MATCH_COLUMNS(
        "Match columns myself",
        "Skip broker detection; you say what each column means.",
    ),
    ;

    /** Core tabular parser this override forces, when it has one. */
    val tabularParser: TabularParser?
        get() = when (this) {
            ZERODHA -> ZerodhaTradebookParser
            GROWW -> GrowwParser
            KUVERA -> KuveraParser
            UPSTOX -> UpstoxParser
            KOTAK_NEO -> KotakNeoParser
            DEPOSITORY_TABULAR -> DepositoryTabularParser
            GENERIC_CSV -> GenericCsvParser
            else -> null
        }
}

enum class QueuedImportStatus {
    QUEUED, READING, WAITING, DONE, FAILED, SKIPPED,
}

/** One file in the multi-file batch import queue. */
data class QueuedImport(
    val id: UUID,
    val uri: String,
    val fileName: String?,
    val sizeBytes: Long?,
    val formatOverride: ImportFormatOverride,
    val status: QueuedImportStatus = QueuedImportStatus.QUEUED,
    /** Outcome line for done/failed/skipped files. */
    val message: String? = null,
    /** History batch this file is being read again for, if any. */
    val readAgainBatchId: UUID? = null,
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
    /**
     * Net same-day speculative gain for the FY (negative = loss).
     * Null when a match amount is unknown; zero with
     * [speculativeMatchCount] 0 means no same-day trades.
     */
    val speculativeNetGain: BigDecimal? = BigDecimal.ZERO,
    val speculativeMatchCount: Int = 0,
    val incomeSummary: IncomeSummary = IncomeSummariser.summarise(emptyList(), estimate.financialYear),
    /** Bonus-stripping (s.94(8)) evaluations for this FY's sales. */
    val bonusStrippingNotes: List<BonusStrippingNote> = emptyList(),
    /** Stripped loss added to the cost of bonus lots still open. */
    val bonusCostAddedToOpenLots: BigDecimal = BigDecimal.ZERO,
    val excludedCount: Int,
    val worksheetCsv: String,
    /** True for the family-unattributed bucket, not a real PAN. */
    val isUnattributed: Boolean = false,
) {
    /**
     * Slab-taxable total including speculative profit (Chavanni
     * gains.py: a positive speculative net is slab income; a
     * speculation loss carries forward and never offsets other
     * income). Unknown speculative net (null) contributes
     * nothing here and stays visible via [speculativeNetGain].
     */
    val slabTaxableTotal: BigDecimal
        get() = incomeSummary.slabTaxableTotal +
            (speculativeNetGain?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO)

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
    /**
     * Gains/income with no account owner and no attributed
     * person (family scope only). Counted in every family
     * total below so they never vanish; not a PAN, so it
     * carries no 112A headroom.
     */
    val unattributed: PersonTaxState? = null,
) {
    private val allPeople: List<PersonTaxState>
        get() = people + listOfNotNull(unattributed)

    val realisedTotal: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, person -> acc + person.realisedTotal }
    val longTermEquity: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, person -> acc + person.longTermEquity }
    val shortTermEquity: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, person -> acc + person.shortTermEquity }
    val otherGains: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, person -> acc + person.otherGains }
    val dividendsAndInterest: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, person -> acc + person.dividendsAndInterest }
    /** Null when any person's speculative result is unknown. */
    val speculativeNetGain: BigDecimal?
        get() = if (allPeople.any { it.speculativeNetGain == null }) {
            null
        } else {
            allPeople.fold(BigDecimal.ZERO) { acc, p ->
                acc + (p.speculativeNetGain ?: BigDecimal.ZERO)
            }
        }
    val speculativeMatchCount: Int
        get() = allPeople.sumOf { it.speculativeMatchCount }
    val slabTaxableIncome: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, p -> acc + p.slabTaxableTotal }
    val exemptIncome: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, p -> acc + p.incomeSummary.exemptTotal }
    val conditionalIncome: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, p -> acc + p.incomeSummary.conditionalTotal }
    val estimatedKnownTax: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, p -> acc + p.estimate.knownTax }
    val carryForwardShortTermLoss: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, p -> acc + p.estimate.carryForwardShortTermLoss }
    val carryForwardLongTermLoss: BigDecimal
        get() = allPeople.fold(BigDecimal.ZERO) { acc, p -> acc + p.estimate.carryForwardLongTermLoss }
    /** Null when any person's speculative result was not computed. */
    val carryForwardSpeculativeLoss: BigDecimal?
        get() = if (allPeople.any {
                it.estimate.carryForwardSpeculativeLoss == null
            }
        ) {
            null
        } else {
            allPeople.fold(BigDecimal.ZERO) { acc, p ->
                acc + (p.estimate.carryForwardSpeculativeLoss
                    ?: BigDecimal.ZERO)
            }
        }
    val carryForwardUnknown: Boolean
        get() = allPeople.any { it.estimate.carryForwardUnknown }
    val unknownGainCount: Int get() = allPeople.sumOf { it.unknownGainCount }
    /** Equity dividends summed over people, by Schedule OS period. */
    val dividendPeriodTotals: List<Pair<String, BigDecimal>>
        get() = allPeople.firstOrNull()?.incomeSummary?.dividendPeriods
            ?.mapIndexed { index, period ->
                period.label to allPeople.fold(BigDecimal.ZERO) { acc, p ->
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
    /** User-visible stage while [busy]: Reading/Checking/Adding. */
    val progressStage: String? = null,
    val message: String? = null,
    /**
     * Committed while price feeds are not allowed: prices were not
     * fetched and the committed screen should offer the consent
     * prompt instead of leaving holdings silently unpriced.
     */
    val priceRefreshConsentNeeded: Boolean = false,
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

    // Cached per state instance: blockers/commitCount/
    // blockingReviewCount/supersededCount are read several
    // times per recomposition, and each used to recompute
    // planImportRows over the whole preview on Main.
    private val cachedRowPlan by lazy {
        preview?.let {
            planImportRows(
                it, conflictChoices,
                excludedIndexes = excludedIndexes,
                settledRemainderIndexes = settledRemainderIndexes,
            )
        }
    }

    private fun rowPlan() = cachedRowPlan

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
     * Included fixable needs-review rows whose edit is still
     * invalid. Commit stays blocked until each is fixed or
     * excluded, so a row the user kept is never silently
     * dropped. Unfixable rows never block: they start excluded
     * (defaultReviewEdits) and are counted as skipped in the
     * committed message.
     */
    val blockingReviewCount: Int
        get() {
            val plan = rowPlan() ?: return 0
            return needsReview.count { row ->
                if (!row.fixableByEdit) return@count false
                if (row.index !in plan.insertIndexes) return@count false
                val edit = reviewEdits[row.index]
                    ?: NeedsReviewEdit.from(row.transaction)
                edit.included &&
                    !validateNeedsReviewEdit(row.transaction, edit).isValid
            }
        }

    /** Needs-review rows editing cannot fix; skipped on Add. */
    val unfixableReviewCount: Int
        get() = needsReview.count { !it.fixableByEdit }

    /** Rows that will be appended on commit, given current decisions. */
    val commitCount: Int
        get() {
            val current = preview ?: return 0
            // Already-imported file: commit inserts nothing, so
            // Add must read 0 (and stay disabled) even when the
            // statement carries holdings that would otherwise
            // count as opening lots below.
            if (current.alreadyImported) return 0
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

/**
 * Ledger export for [scope]. Masked identifiers only; unknown
 * stays blank. Reversals are judged against the whole ledger
 * (a reversal filed under another account still reverses), then
 * only the scope's own events are written.
 */
internal fun ledgerCsvExport(
    data: PortfolioData,
    scope: PanScope = PanScope.Family,
): String = buildString {
    appendLine("date,person,account_masked,instrument,type,quantity,amount_inr,source")
    val reversedIds = data.events.filterIsInstance<Reversal>()
        .map { it.reversesEventId }.toSet()
    ScopeSelection.scopedEvents(data, scope)
        .filter { it !is Reversal && it.id !in reversedIds }
        .sortedWith(compareBy({ it.meta.businessDate }, { it.meta.recordedAt }))
        .forEach { event ->
            val account = data.accountsById[event.meta.accountId]
            // Same attribution as every total: account owner
            // first, else the event's person
            // (ProjectionContext.effectivePersonId). The
            // reverse filed rows under a person the totals
            // never credited.
            val personId = account?.personId ?: event.meta.personId
            val person = personId?.let {
                data.peopleById[it]?.displayName
            } ?: ""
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
                is DividendReinvest -> Triple(
                    "Dividend reinvested",
                    event.quantity.toPlainString(),
                    event.dividendAmount?.amount?.toPlainString() ?: "",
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
                    CsvSafety.escapeCell(person),
                    CsvSafety.escapeCell(account?.identifierMasked ?: ""),
                    CsvSafety.escapeCell(instrument?.name ?: ""),
                    CsvSafety.escapeCell(type),
                    quantity,
                    amount,
                    event.meta.source.name,
                ).joinToString(","),
            )
        }
}


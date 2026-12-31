package com.homefolio.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.homefolio.app.feature.backup.BackupRestoreHost
import com.homefolio.app.feature.datahealth.DataHealthScreen
import com.homefolio.app.feature.detail.HoldingDetailScreen
import com.homefolio.app.feature.firstrun.FirstRunScreen
import com.homefolio.app.feature.settings.ChavanniCopyOnboardingDoor
import com.homefolio.app.feature.holdings.HoldingsScreen
import com.homefolio.app.feature.inbox.InboxScreen
import com.homefolio.app.feature.inbox.ShareImportIntent
import com.homefolio.app.feature.inbox.StatementImportHost
import com.homefolio.app.feature.importreview.ImportReviewScreen
import com.homefolio.app.feature.privacy.PrivacyScreen
import com.homefolio.app.feature.settings.LicencesScreen
import com.homefolio.app.feature.settings.SettingsScreen
import com.homefolio.app.feature.summary.SummaryScreen
import com.homefolio.app.feature.lookthrough.LookThroughScreen
import com.homefolio.app.feature.reconcile.ReconcileScreen
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.shell.AppShell
import com.homefolio.app.ui.shell.Destination
import com.homefolio.app.ui.shell.PaletteHolding
import com.homefolio.app.ui.shell.ScopeFund
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.theme.PassbookTheme
import com.homefolio.app.ui.theme.ThemeLook
import com.homefolio.app.ui.theme.ThemeMode
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import com.homefolio.app.feature.tax.TaxScreen
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.security.LockScreen
import com.homefolio.app.security.authenticate
import android.view.WindowManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.Instant

// Passbook tokens live in ui/theme/PassbookTokens.kt; these legacy
// names are live getters onto the current palette for the shell's
// startup/lock screens. Never capture them in a top-level val.
private val InkNavy: Color get() = HfColors.Background
private val RaisedNavy: Color get() = HfColors.Raised
private val Champagne: Color get() = HfColors.Champagne
private val Ivory: Color get() = HfColors.Ivory
private val MutedSlate: Color get() = HfColors.MutedSlate
private val HairlineColor: Color get() = HfColors.Hairline
private val MutedRose: Color get() = HfColors.LossRose

class MainActivity : FragmentActivity() {

    /**
     * Statement files shared into Homefolio (mail/files share
     * sheet), held until the app is unlocked and onboarding is
     * known, then queued exactly like a picker pick. Cleared on
     * consumption so rotation never re-queues them; a fresh share
     * while running arrives via [onNewIntent] (singleTop).
     */
    private var sharedImportUris by mutableStateOf<List<Uri>>(emptyList())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val uris = extractSharedImportUris(intent)
        if (uris.isNotEmpty()) sharedImportUris = uris
    }

    @Suppress("DEPRECATION")
    private fun extractSharedImportUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val single: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        val multiple: List<Uri> = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayListExtra(
                Intent.EXTRA_STREAM, Uri::class.java,
            ).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                .orEmpty()
        }
        return ShareImportIntent.uriStrings(
            action = intent.action,
            singleStream = single?.toString(),
            multipleStreams = multiple.map { it.toString() },
        ).map { Uri.parse(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only a fresh launch consumes the share intent; a
        // recreation (rotation/process death) must not re-queue
        // files the user already reviewed or cancelled.
        if (savedInstanceState == null) {
            sharedImportUris = extractSharedImportUris(intent)
        }
        // Passbook mode persists per device (map §2.1); applied
        // before first paint so there is no light/dark flash.
        val themePrefs = getSharedPreferences("homefolio_theme", MODE_PRIVATE)
        val initialMode = runCatching {
            ThemeMode.valueOf(
                themePrefs.getString("mode", ThemeMode.System.name)
                    ?: ThemeMode.System.name,
            )
        }.getOrDefault(ThemeMode.System)
        // Appearance is System / Light / Dark only (SPEC-FIXES
        // §13.2): a persisted Graphite / High-contrast look maps
        // to Ink & Marigold (Passbook) and no UI surface offers
        // the look picker again. Code paths stay harmless.
        val initialLook = ThemeLook.Passbook
        val systemDark = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        fun applySystemBars(mode: ThemeMode, look: ThemeLook) {
            val dark = when (mode) {
                ThemeMode.System -> systemDark
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            HfColors.applyPalette(look.palette(dark))
            val style = if (dark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                )
            }
            enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        }
        applySystemBars(initialMode, initialLook)
        // Read previous launch's checkpoint BEFORE overwriting it: if the
        // last launch died (even natively) before the first screen, show
        // exactly where it stopped and wait for Continue.
        val previousCheckpoint = StartupCheckpoint.readPrevious(this)
        val previousCrash = runCatching { CrashLog.readAndClear(this) }.getOrNull()
        StartupCheckpoint.write(this, "activity_oncreate")
        // Gate on a previous crash report too: a crash after the first
        // screen still leaves a report, and creating the ViewModel
        // before it is dismissed would re-crash before it is ever seen.
        val stoppedEarly = previousCrash != null ||
            (previousCheckpoint != null &&
                previousCheckpoint != StartupCheckpoint.FIRST_SCREEN)
        setContent {
            var themeMode by remember { mutableStateOf(initialMode) }
            // Look lives here, not in AppShell, so routes outside
            // the shell (Detail, ImportReview, lock, startup)
            // keep the chosen look instead of reverting to
            // Passbook.
            var themeLook by remember { mutableStateOf(initialLook) }
            val onThemeMode: (ThemeMode) -> Unit = { mode ->
                themeMode = mode
                themePrefs.edit().putString("mode", mode.name).apply()
                applySystemBars(mode, themeLook)
            }
            val onThemeLook: (ThemeLook) -> Unit = {
                // Mapped: appearance is System/Light/Dark only.
                themeLook = ThemeLook.Passbook
                applySystemBars(themeMode, ThemeLook.Passbook)
            }
            var gateDismissed by remember { mutableStateOf(!stoppedEarly) }
            var state by remember { mutableStateOf<HomefolioStateHolder?>(null) }
            var startupError by remember { mutableStateOf<Throwable?>(null) }
            var retryKey by remember { mutableStateOf(0) }
            val liveCheckpoint by StartupCheckpoint.current.collectAsState()
            LaunchedEffect(gateDismissed, retryKey) {
                if (!gateDismissed || state != null || startupError != null) {
                    return@LaunchedEffect
                }
                androidx.compose.runtime.withFrameNanos { }
                StartupCheckpoint.write(this@MainActivity, "loading_shown")
                // All DB/Keystore/native init on IO, catching Throwable
                // (UnsatisfiedLinkError etc. are Errors, not Exceptions).
                val result = kotlinx.coroutines.withContext(
                    kotlinx.coroutines.Dispatchers.IO,
                ) {
                    try {
                        val holder = ViewModelProvider(this@MainActivity)[
                            HomefolioStateHolder::class.java]
                        StartupCheckpoint.write(this@MainActivity, "collectors_started")
                        Result.success(holder)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        Result.failure(t)
                    }
                }
                result.onSuccess { state = it }.onFailure { error ->
                    CrashLog.record(this@MainActivity, error)
                    startupError = error
                }
            }
            val error = startupError
            val readyState = state
            when {
                !gateDismissed -> PassbookTheme(mode = themeMode, look = themeLook) {
                    LastLaunchStoppedScreen(
                        checkpoint = previousCheckpoint ?: "unknown",
                        crashReport = previousCrash,
                    ) { gateDismissed = true }
                }
                error != null -> PassbookTheme(mode = themeMode, look = themeLook) {
                    StartupErrorScreen(error, liveCheckpoint, onRetry = { startupError = null; retryKey++ })
                }
                readyState != null -> HomefolioApp(
                    readyState, themeMode, onThemeMode, themeLook, onThemeLook,
                    sharedImportUris = sharedImportUris,
                    onSharedImportConsumed = { sharedImportUris = emptyList() },
                )
                else -> PassbookTheme(mode = themeMode, look = themeLook) {
                    LoadingScreen()
                }
            }
        }
    }
}

private sealed interface Route {
    data object FirstRun : Route
    data class Main(val destination: Destination) : Route
    data class Detail(val holdingId: String) : Route
    data object ImportReview : Route
    data object Privacy : Route
    data object Licences : Route
    data class Guide(val anchor: String? = null) : Route
}

/** Route survives rotation/process death as a plain string. */
private val RouteSaver =
    androidx.compose.runtime.saveable.Saver<Route, String>(
        save = { route ->
            when (route) {
                Route.FirstRun -> "firstrun"
                is Route.Main -> "main:${route.destination.name}"
                is Route.Detail -> "detail:${route.holdingId}"
                Route.ImportReview -> "import-review"
                Route.Privacy -> "privacy"
                Route.Licences -> "licences"
                is Route.Guide -> "guide" + (route.anchor?.let { ":$it" } ?: "")
            }
        },
        restore = { saved ->
            when {
                saved.startsWith("main:") -> Route.Main(
                    Destination.entries.firstOrNull {
                        it.name == saved.removePrefix("main:")
                    } ?: Destination.Summary,
                )
                saved.startsWith("detail:") ->
                    Route.Detail(saved.removePrefix("detail:"))
                saved == "import-review" -> Route.ImportReview
                saved == "privacy" -> Route.Privacy
                saved == "licences" -> Route.Licences
                saved == "guide" -> Route.Guide()
                saved.startsWith("guide:") -> Route.Guide(saved.removePrefix("guide:"))
                else -> Route.FirstRun
            }
        },
    )

@Composable
fun HomefolioApp(
    state: HomefolioStateHolder,
    themeMode: ThemeMode = ThemeMode.System,
    onThemeMode: (ThemeMode) -> Unit = {},
    themeLook: ThemeLook = ThemeLook.Passbook,
    onThemeLook: (ThemeLook) -> Unit = {},
    sharedImportUris: List<Uri> = emptyList(),
    onSharedImportConsumed: () -> Unit = {},
) {
    val appContext = LocalContext.current
    // Async startup failures (Room/SQLCipher/DataStore collectors)
    // land here; show the error screen instead of crashing or
    // presenting empty/default data as if it were real.
    val asyncStartupError by state.startupError.collectAsState()
    val liveCheckpoint by StartupCheckpoint.current.collectAsState()
    if (asyncStartupError != null) {
        PassbookTheme(mode = themeMode, look = themeLook) {
            StartupErrorScreen(asyncStartupError!!, liveCheckpoint)
        }
        return
    }
    LaunchedEffect(Unit) {
        StartupCheckpoint.write(appContext, StartupCheckpoint.FIRST_SCREEN)
    }
    PassbookTheme(mode = themeMode, look = themeLook) {
        var route by rememberSaveable(stateSaver = RouteSaver) {
            mutableStateOf<Route>(Route.FirstRun)
        }
        var routed by rememberSaveable { mutableStateOf(false) }
        // Bucket lives here, not per-ShellRoute call site, so it
        // survives destination/route switches and process death.
        var bucketOrdinal by rememberSaveable {
            mutableStateOf(AssetBucket.All.ordinal)
        }
        val bucket = AssetBucket.entries.getOrElse(bucketOrdinal) {
            AssetBucket.All
        }
        val onBucket: (AssetBucket) -> Unit = { bucketOrdinal = it.ordinal }
        // Origin tab for pushed screens (Quality, Look-through,
        // Reconcile, Settings, Privacy): back returns there and
        // that tab stays selected (SPEC-FIXES §1).
        var originTabName by rememberSaveable {
            mutableStateOf(Destination.Summary.name)
        }
        val originTab = Destination.entries
            .firstOrNull { it.name == originTabName }
            ?.takeIf { it in Destination.tabs } ?: Destination.Summary
        // Fund scope lives with bucket/person in the shell scope
        // sheet now, not inside Holdings (§2: one pill, one sheet).
        var selectedFundIdText by rememberSaveable { mutableStateOf("") }
        // Centre Add requests: import picker in Inbox, manual form
        // in Holdings, launched by counter so repeat taps re-fire.
        var importRequest by rememberSaveable { mutableStateOf(0) }
        var manualRequest by rememberSaveable { mutableStateOf(0) }
        // Tab taps move the origin; pushed destinations keep it.
        val go: (Destination) -> Unit = { dest ->
            if (dest in Destination.tabs) originTabName = dest.name
            route = Route.Main(dest)
        }
        val onboarded by state.onboarded.collectAsState()
        // Restart restores: onboarded users go straight to Summary;
        // delete-all clears onboarding and returns to first-run.
        LaunchedEffect(onboarded) {
            when (onboarded) {
                true -> if (!routed) {
                    route = Route.Main(Destination.Summary)
                    routed = true
                }
                false -> {
                    route = Route.FirstRun
                    routed = false
                }
                null -> Unit
            }
        }
        // System Back navigates up the in-app hierarchy instead of
        // closing the app from Detail, Tax, Privacy, Settings, etc.
        val backTarget: Route? = when (val current = route) {
            is Route.Detail -> Route.Main(Destination.Holdings)
            // Cancelling an onboarding import returns to the
            // first-run doors, not an Inbox the user never
            // onboarded into.
            Route.ImportReview -> if (onboarded == true) {
                Route.Main(Destination.Inbox)
            } else {
                Route.FirstRun
            }
            Route.Licences -> Route.Main(Destination.Settings)
            Route.Privacy, is Route.Guide -> Route.Main(originTab)
            is Route.Main -> when {
                current.destination in Destination.pushed ->
                    Route.Main(originTab)
                current.destination != Destination.Summary ->
                    Route.Main(Destination.Summary)
                else -> null
            }
            Route.FirstRun -> null
        }
        BackHandler(enabled = backTarget != null) {
            backTarget?.let { route = it }
        }
        // ---- App lock + FLAG_SECURE ---------------------------------
        val privacy by state.privacy.collectAsState()
        val policy = privacy.appLockPolicy
        val activity = LocalContext.current as? FragmentActivity
        var locked by remember { mutableStateOf<Boolean?>(null) }
        var backgroundedAt by remember { mutableStateOf<Instant?>(null) }
        var lockError by remember { mutableStateOf<String?>(null) }
        var lockUnavailable by remember { mutableStateOf<String?>(null) }
        var authenticating by remember { mutableStateOf(false) }
        // Cold start: lock only for onboarded users with the policy
        // enabled — a fresh install goes straight to first-run, never
        // a biometric prompt. Until prefs/policy load, locked stays
        // null and the lock screen shows, so content never flashes.
        LaunchedEffect(privacy.loaded, policy.isEnabled, onboarded) {
            val decision = com.homefolio.app.security.initialLockState(
                onboarded = onboarded,
                privacyLoaded = privacy.loaded,
                policyEnabled = policy.isEnabled,
            ) ?: return@LaunchedEffect
            if (locked == null || !decision) locked = decision
        }
        val lifecycleOwner = LocalLifecycleOwner.current
        // Keyed ONLY on the lifecycle owner: re-registering the
        // observer on every policy change replays ON_START immediately
        // (lifecycle already STARTED) with backgroundedAt == null,
        // which shouldLock reads as cold start — changing the timeout
        // or hide-in-recents in Privacy centre relocked the app under
        // the user. Latest policy/onboarded are read via
        // rememberUpdatedState, and ON_START only locks after a real
        // ON_STOP (cold start is initialLockState's job).
        val currentPolicy by androidx.compose.runtime.rememberUpdatedState(policy)
        val currentOnboarded by
            androidx.compose.runtime.rememberUpdatedState(onboarded)
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> backgroundedAt = Instant.now()
                    Lifecycle.Event.ON_START -> {
                        val stoppedAt = backgroundedAt
                        if (currentOnboarded == true && stoppedAt != null &&
                            currentPolicy.shouldLock(stoppedAt, Instant.now())
                        ) {
                            locked = true
                        }
                        backgroundedAt = null
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        // FLAG_SECURE: hide in recents / block screenshots per policy.
        LaunchedEffect(policy.hideInRecents, activity) {
            val window = activity?.window ?: return@LaunchedEffect
            if (policy.hideInRecents) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        fun tryUnlock() {
            // Never prompt before onboarding is known/complete.
            if (onboarded != true) return
            val act = activity ?: return
            authenticating = true
            authenticate(
                activity = act,
                method = policy.method,
                onSuccess = { authenticating = false; locked = false; lockError = null },
                onError = { authenticating = false; lockError = it },
                onUnavailable = { message ->
                    authenticating = false
                    // No credential enrolled: stay locked with recovery
                    // copy (set a device PIN, then Unlock) instead of
                    // failing open.
                    lockError = message
                },
            )
        }
        LaunchedEffect(locked) {
            if (locked == true) tryUnlock()
        }
        // Shared statement(s): queue them like a picker pick once
        // onboarding is known and the app is unlocked (never
        // import behind the lock screen). Inbox hosts the
        // password/sheet/mapper prompts and routes the preview
        // to Import review; a fresh install starts import first
        // so onboarding completes on commit, as with the picker.
        LaunchedEffect(sharedImportUris, onboarded, locked) {
            if (sharedImportUris.isEmpty() || onboarded == null ||
                locked != false
            ) {
                return@LaunchedEffect
            }
            if (onboarded == false) state.startImport()
            route = Route.Main(Destination.Inbox)
            routed = true
            state.importPickedFiles(sharedImportUris)
            onSharedImportConsumed()
        }

        Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
            if (locked == null) {
                RouteInsets { LedgerLoadingState("Opening your ledger") }
                return@Surface
            }
            if (locked == true) {
                RouteInsets {
                    LockScreen(
                        errorMessage = lockError,
                        authenticating = authenticating,
                        onUnlockClick = { tryUnlock() },
                    )
                }
                return@Surface
            }
            lockUnavailable?.let { message ->
                HfDialog(
                    onDismissRequest = { lockUnavailable = null },
                    title = "App lock unavailable",
                    confirmText = "Close",
                    onConfirm = { lockUnavailable = null },
                    dismissText = null,
                ) {
                    Text(
                        text = message,
                        style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                    )
                }
            }
            when (val r = route) {
                Route.FirstRun -> RouteInsets {
                    BackupRestoreHost(
                        state = state,
                        onRestored = {
                            route = Route.Main(Destination.Summary)
                            routed = true
                        },
                    ) { launchRestore, restoreStatus, _ ->
                        StatementImportHost(
                            state = state,
                            onReviewReady = { route = Route.ImportReview },
                            onManualEntry = {
                                state.startManually()
                                route = Route.Main(Destination.Holdings)
                                routed = true
                            },
                        ) { launchPicker ->
                            val importState by state.importState
                                .collectAsState()
                            FirstRunScreen(
                                importBusy = importState.busy,
                                importProgressStage =
                                    importState.progressStage,
                                importStatus = if (
                                    importState.phase ==
                                    com.homefolio.app.ui.state
                                        .ImportPhase.IDLE
                                ) {
                                    importState.message
                                } else {
                                    null
                                },
                                onCancelImport = {
                                    state.cancelBusyImport()
                                },
                                onExploreSample = {
                                    state.exploreSampleData()
                                    route = Route.Main(Destination.Summary)
                                    routed = true
                                },
                                onImportStatement = {
                                    // Claim routing before the picker
                                    // opens: the onboarded effect must
                                    // never yank this route to Summary
                                    // mid-pick, uncomposing the picker
                                    // host and losing the picked file.
                                    routed = true
                                    state.startImport()
                                    launchPicker()
                                },
                                onStartManually = {
                                    state.startManually()
                                    route = Route.Main(Destination.Summary)
                                    routed = true
                                },
                                chavanniDoor = {
                                    ChavanniCopyOnboardingDoor(
                                        importer = remember {
                                            state.chavanniCopyImporter()
                                        },
                                        onCopied = {
                                            state.markCopiedFromChavanni()
                                            route = Route.Main(
                                                Destination.Summary,
                                            )
                                            routed = true
                                        },
                                    )
                                },
                                onRestoreBackup = launchRestore,
                                onGuide = { route = Route.Guide() },
                                restoreStatus = restoreStatus,
                            )
                        }
                    }
                }
                is Route.Detail -> ShellRoute(
                    state = state,
                    destination = Destination.Holdings,
                    selectedTab = Destination.Holdings,
                    showTopBar = false,
                    themeMode = themeMode,
                    onThemeMode = onThemeMode,
                    themeLook = themeLook,
                    onThemeLook = onThemeLook,
                    onDestination = go,
                    onFirstRunOptions = { route = Route.FirstRun },
                    bucket = bucket,
                    onBucket = onBucket,
                    fundIdText = selectedFundIdText,
                    onFundIdText = { selectedFundIdText = it },
                    onGuide = { route = Route.Guide() },
                    onPrivacy = { route = Route.Privacy },
                    onBackup = { go(Destination.Settings) },
                    onAddImport = { go(Destination.Inbox); importRequest++ },
                    onAddManual = { go(Destination.Holdings); manualRequest++ },
                    onAddFooter = { go(Destination.Inbox) },
                ) { _, _ ->
                    HoldingDetailScreen(
                        state = state,
                        holdingId = r.holdingId,
                        onBack = { go(Destination.Holdings) },
                    )
                }
                Route.ImportReview -> RouteInsets {
                    ImportReviewScreen(
                        state = state,
                        onAddMoreFiles = {
                            // Queues behind this review (§6.2):
                            // picking more files never restarts it.
                            go(Destination.Inbox)
                            importRequest++
                        },
                        onBack = {
                            route = if (onboarded == true) {
                                Route.Main(Destination.Inbox)
                            } else {
                                Route.FirstRun
                            }
                        },
                    )
                }
                Route.Privacy -> ShellRoute(
                    state = state,
                    destination = Destination.Settings,
                    selectedTab = originTab,
                    topBarTitle = "Privacy & feeds",
                    onBack = { go(originTab) },
                    themeMode = themeMode,
                    onThemeMode = onThemeMode,
                    themeLook = themeLook,
                    onThemeLook = onThemeLook,
                    onDestination = go,
                    onFirstRunOptions = { route = Route.FirstRun },
                    bucket = bucket,
                    onBucket = onBucket,
                    fundIdText = selectedFundIdText,
                    onFundIdText = { selectedFundIdText = it },
                    onGuide = { route = Route.Guide() },
                    onPrivacy = { route = Route.Privacy },
                    onBackup = { go(Destination.Settings) },
                    onAddImport = { go(Destination.Inbox); importRequest++ },
                    onAddManual = { go(Destination.Holdings); manualRequest++ },
                    onAddFooter = { go(Destination.Inbox) },
                ) { _, _ ->
                    PrivacyScreen(state)
                }
                Route.Licences -> ShellRoute(
                    state = state,
                    destination = Destination.Settings,
                    selectedTab = originTab,
                    topBarTitle = "Licences",
                    onBack = { go(Destination.Settings) },
                    themeMode = themeMode,
                    onThemeMode = onThemeMode,
                    themeLook = themeLook,
                    onThemeLook = onThemeLook,
                    onDestination = go,
                    onFirstRunOptions = { route = Route.FirstRun },
                    bucket = bucket,
                    onBucket = onBucket,
                    fundIdText = selectedFundIdText,
                    onFundIdText = { selectedFundIdText = it },
                    onGuide = { route = Route.Guide() },
                    onPrivacy = { route = Route.Privacy },
                    onBackup = { go(Destination.Settings) },
                    onAddImport = { go(Destination.Inbox); importRequest++ },
                    onAddManual = { go(Destination.Holdings); manualRequest++ },
                    onAddFooter = { go(Destination.Inbox) },
                ) { _, _ ->
                    LicencesScreen(
                        onBack = { go(Destination.Settings) },
                    )
                }
                is Route.Guide -> RouteInsets {
                    GuideScreen(
                        anchor = r.anchor,
                        themeMode = themeMode,
                        onBack = { go(originTab) },
                    )
                }
                is Route.Main -> ShellRoute(
                    state = state,
                    destination = r.destination,
                    selectedTab = if (r.destination in Destination.tabs) {
                        r.destination
                    } else {
                        originTab
                    },
                    onBack = if (r.destination in Destination.pushed) {
                        { go(originTab) }
                    } else {
                        null
                    },
                    themeMode = themeMode,
                    onThemeMode = onThemeMode,
                    themeLook = themeLook,
                    onThemeLook = onThemeLook,
                    onDestination = go,
                    onFirstRunOptions = { route = Route.FirstRun },
                    bucket = bucket,
                    onBucket = onBucket,
                    onHoldingClick = { route = Route.Detail(it) },
                    fundIdText = selectedFundIdText,
                    onFundIdText = { selectedFundIdText = it },
                    onGuide = { route = Route.Guide() },
                    onPrivacy = { route = Route.Privacy },
                    onBackup = { go(Destination.Settings) },
                    onAddImport = { go(Destination.Inbox); importRequest++ },
                    onAddManual = { go(Destination.Holdings); manualRequest++ },
                    onAddFooter = { go(Destination.Inbox) },
                ) { bucket, onBucket ->
                    when (r.destination) {
                        Destination.Summary -> SummaryScreen(
                            state = state,
                            bucket = bucket,
                            onReviewIncomplete = { go(Destination.Holdings) },
                            onOpenDataHealth = { go(Destination.Quality) },
                            onHoldingClick = { route = Route.Detail(it) },
                            onOpenHoldings = { go(Destination.Holdings) },
                            onOpenTax = { go(Destination.Tax) },
                            onOpenLookThrough = {
                                go(Destination.LookThrough)
                            },
                            onOpenInbox = { go(Destination.Inbox) },
                            onBucketChange = onBucket,
                            onGuide = { anchor ->
                                route = Route.Guide(anchor)
                            },
                            onRestoreBackup = { go(Destination.Settings) },
                        )
                        Destination.Holdings -> HoldingsScreen(
                            state = state,
                            bucket = bucket,
                            onBucket = onBucket,
                            onHoldingClick = { route = Route.Detail(it) },
                            selectedFundIdText = selectedFundIdText,
                            onFundIdText = { selectedFundIdText = it },
                            manualRequest = manualRequest,
                            onOpenLookThrough = {
                                go(Destination.LookThrough)
                            },
                        )
                        Destination.Quality -> DataHealthScreen(
                            state = state,
                            bucket = bucket,
                            onBack = { go(originTab) },
                            onHoldingClick = { route = Route.Detail(it) },
                            onOpenSettings = { go(Destination.Settings) },
                            onOpenHoldings = { go(Destination.Holdings) },
                            onOpenBackupSettings = {
                                go(Destination.Settings)
                            },
                            onImportStatements = { go(Destination.Inbox) },
                        )
                        Destination.LookThrough -> LookThroughScreen(
                            state = state,
                            bucket = bucket,
                            onBack = { go(originTab) },
                            onHoldingClick = { route = Route.Detail(it) },
                            onImportStatements = { go(Destination.Inbox) },
                        )
                        Destination.Inbox -> InboxScreen(
                            state = state,
                            onReviewReady = { route = Route.ImportReview },
                            onManualEntry = { go(Destination.Holdings) },
                            importRequest = importRequest,
                        )
                        Destination.Reconcile -> ReconcileScreen(
                            state = state,
                            bucket = bucket,
                            onBack = { go(originTab) },
                            onHoldingClick = { route = Route.Detail(it) },
                            onImportStatements = { go(Destination.Inbox) },
                        )
                        Destination.Tax -> TaxScreen(state, bucket = bucket, onBucket = onBucket)
                        Destination.Settings -> SettingsScreen(
                            state = state,
                            themeMode = themeMode,
                            onThemeMode = onThemeMode,
                            onBack = { go(originTab) },
                            onOpenPrivacy = { route = Route.Privacy },
                            onOpenLicences = { route = Route.Licences },
                            onOpenGuide = {
                                route = Route.Guide("copy-from-chavanni")
                            },
                            onOpenQuality = { go(Destination.Quality) },
                            onOpenLookThrough = {
                                go(Destination.LookThrough)
                            },
                            onOpenReconcile = { go(Destination.Reconcile) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Window insets for routes without the tab bar (FirstRun, Detail,
 * ImportReview, Lock, startup): status bar above, gesture/navigation
 * bar below, applied exactly once here in the shell. Screens inside
 * must not add their own statusBarsPadding/navigationBarsPadding.
 * Shell routes get the same guarantee from ShellRoute instead —
 * status inset on its content box, navigation inset on the tab bar —
 * so no route is inset twice and none is missed.
 */
@Composable
private fun RouteInsets(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = HfShape.ContentMaxWidth).fillMaxWidth()) { content() }
    }
}

/**
 * Shell-wrapped destination: AppShell chrome (top bar, rail/bottom
 * nav, sample strip) + status inset once + centred content column.
 * Summary widens for the margin-notes rail; other screens keep the
 * 640dp reading column until their own parts widen them. Bucket is
 * shell state, restored across process death; PAN scope is the
 * holder's persisted scope. Changing scope/bucket closes any open
 * holding panel by construction (detail is a separate route).
 */
@Composable
private fun ShellRoute(
    state: HomefolioStateHolder,
    destination: Destination,
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    themeLook: ThemeLook,
    onThemeLook: (ThemeLook) -> Unit,
    onDestination: (Destination) -> Unit,
    onFirstRunOptions: () -> Unit,
    bucket: AssetBucket,
    onBucket: (AssetBucket) -> Unit,
    onHoldingClick: (String) -> Unit = {},
    selectedTab: Destination = destination,
    onBack: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    topBarTitle: String? = null,
    fundIdText: String = "",
    onFundIdText: (String) -> Unit = {},
    onGuide: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onBackup: () -> Unit = {},
    onAddImport: () -> Unit = {},
    onAddManual: () -> Unit = {},
    onAddFooter: () -> Unit = {},
    content: @Composable (AssetBucket, (AssetBucket) -> Unit) -> Unit,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val familySnapshot by state.familySnapshot.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val refresh by state.priceRefresh.collectAsState()
    val importState by state.importState.collectAsState()
    val financialYear by state.financialYear.collectAsState()
    // Scope-sheet captions: family and per-person net worth from the
    // unscoped snapshot, masked with the amounts.
    val scopeOptions = state.scopeOptions(data).map { option ->
        val caption = if (option.id == "family") {
            familySnapshot.netWorth.moneyText(hidden = amountsHidden)
        } else {
            familySnapshot.people
                .firstOrNull { it.personId.toString() == option.id }
                ?.netWorth?.moneyText(hidden = amountsHidden)
        }
        option.copy(caption = caption)
    }
    // Fund group follows the current person scope; a fund the scope
    // no longer holds resolves to All funds in Holdings and here.
    val fundOptions = snapshot.holdings
        .filter {
            it.assetClass == com.homefolio.model.AssetClass.MUTUAL_FUND
        }
        .distinctBy { it.instrumentId }
        .map { ScopeFund(it.instrumentId.toString(), it.name) }
        .sortedBy { it.name.lowercase() }
    val selectedFundId = fundIdText.takeIf { id ->
        fundOptions.any { it.id == id }
    }
    val incomplete = snapshot.holdings.filter { it.isIncomplete }
    val qualityCaption = if (incomplete.isEmpty()) {
        null
    } else {
        val affected = incomplete.mapNotNull { it.marketValue }
            .takeIf { it.isNotEmpty() }
            ?.fold(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)
        "${incomplete.size} to fix" +
            (affected?.let {
                " · ${it.moneyText(hidden = amountsHidden)} affected"
            } ?: "")
    }
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                ),
            ),
    ) {
        // Restore host wraps the shell so centre Add → Restore
        // launches the real preview/merge flow from any tab.
        BackupRestoreHost(
            state = state,
            onRestored = { onDestination(Destination.Summary) },
        ) { launchRestore, _, _ ->
            AppShell(
                destination = destination,
                onDestination = onDestination,
                scopeOptions = scopeOptions,
                scopeId = scopeId,
                onScope = { state.selectScopeId(it) },
                bucket = bucket,
                onBucket = onBucket,
                amountsHidden = amountsHidden,
                onTogglePrivacy = { state.toggleAmountsHidden() },
                themeMode = themeMode,
                onThemeMode = onThemeMode,
                look = themeLook,
                onLook = onThemeLook,
                isSample = snapshot.isSample,
                onLeaveSample = { state.startManually() },
                updating = refresh.running,
                badges = mapOf(
                    Destination.Inbox to if (
                        importState.phase ==
                        com.homefolio.app.ui.state.ImportPhase.PREVIEW
                    ) {
                        maxOf(importState.needsReview.size, 1)
                    } else {
                        0
                    },
                ),
                onFirstRunOptions = onFirstRunOptions,
                paletteHoldings = snapshot.holdings.map { row ->
                    val instrument = data.instrumentsById[row.instrumentId]
                    val identifier = instrument?.isin ?: instrument?.symbol
                        ?: instrument?.schemeCode
                    PaletteHolding(
                        id = state.holdingId(row),
                        label = row.name,
                        detail = listOfNotNull(
                            identifier,
                            row.assetClass.name.replace('_', ' ').lowercase(),
                            row.personName,
                        ).joinToString(" · "),
                        keywords = listOfNotNull(
                            identifier, row.accountLabel, row.personName,
                        ).joinToString(" "),
                    )
                },
                onPaletteHolding = onHoldingClick,
                onSyncFeeds = if (snapshot.isSample) {
                    null
                } else {
                    { state.refreshPrices() }
                },
                selectedTab = selectedTab,
                onBack = onBack,
                showTopBar = showTopBar,
                topBarTitle = topBarTitle,
                fundOptions = fundOptions,
                selectedFundId = selectedFundId,
                onFund = { onFundIdText(it ?: "") },
                fyLabel = financialYear.label.replace("-", "–"),
                fyOptions = state.availableFinancialYears(data)
                    .map { it.label.replace("-", "–") },
                onFy = { label ->
                    label.take(4).toIntOrNull()?.let { year ->
                        state.selectFinancialYear(
                            com.homefolio.tax.FiscalYear(year),
                        )
                    }
                },
                qualityCaption = qualityCaption,
                onGuide = onGuide,
                onPrivacy = onPrivacy,
                onBackup = onBackup,
                onAddImport = onAddImport,
                onAddManual = onAddManual,
                onAddRestore = launchRestore,
                onAddFooter = onAddFooter,
            ) {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        Modifier
                            .widthIn(
                                max = if (destination == Destination.Summary) {
                                    1280.dp
                                } else {
                                    HfShape.ContentMaxWidth
                                },
                            )
                            .fillMaxWidth(),
                    ) {
                        content(bucket, onBucket)
                    }
                }
            }
        }
    }
}

/**
 * Guide: the one HTML place for verbose explanations (SPEC-FIXES
 * §9). Native sends the app theme by postMessage on open; the app
 * setting outranks any ?theme= hint and a reload cannot revert it.
 * No bottom bar on this screen (chrome matrix).
 */
@Composable
private fun GuideScreen(
    themeMode: ThemeMode,
    onBack: () -> Unit,
    anchor: String? = null,
) {
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = HfShape.MinTouchTarget)
                .padding(horizontal = HfSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.IconButton(onClick = onBack) {
                com.homefolio.app.ui.components.HfIcon(
                    icon = com.homefolio.app.ui.components.HfIcons.back,
                    contentDescription = "Back",
                    tint = HfColors.Ivory,
                )
            }
            Text(
                text = "Guide",
                style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
            )
        }
        Hairline()
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                android.webkit.WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun onPageFinished(
                            view: android.webkit.WebView,
                            url: String?,
                        ) {
                            val theme = if (dark) "dark" else "light"
                            view.evaluateJavascript(
                                "window.postMessage({type:'homefolio-theme'," +
                                    "theme:'$theme'},'*');",
                                null,
                            )
                        }
                    }
                    // Deep link to the stat's anchor (§9): the
                    // fragment scrolls on load; theme still
                    // arrives by postMessage and outranks it.
                    val safeAnchor = anchor?.filter {
                        it.isLetterOrDigit() || it == '-' || it == '_'
                    }?.takeIf { it.isNotEmpty() }
                    loadUrl(
                        "file:///android_asset/homefolio-guide.html" +
                            (safeAnchor?.let { "#$it" } ?: ""),
                    )
                }
            },
            update = { view ->
                val theme = if (dark) "dark" else "light"
                view.evaluateJavascript(
                    "window.postMessage({type:'homefolio-theme'," +
                        "theme:'$theme'},'*');",
                    null,
                )
            },
        )
    }
}

@Composable
private fun LoadingScreen() {
    Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
        RouteInsets { LedgerLoadingState("Opening your ledger") }
    }
}

@Composable
private fun StartupErrorScreen(
    error: Throwable,
    checkpoint: String = "",
    onRetry: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
        RouteInsets {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(HfShape.PageMargin),
            ) {
                DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkLarge))
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    "Homefolio could not start",
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Assertive },
                    style = HfTextStyles.ScreenTitle.copy(color = Ivory),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    "Your data has not been deleted. Try again, and if it " +
                        "keeps happening, copy the details below and share " +
                        "them with whoever helps you with Homefolio.",
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    "Stopped at step: " + checkpoint + "\\n" +
                        error.javaClass.simpleName + ": " + (error.message ?: ""),
                    style = HfTextStyles.MonoCaption.copy(color = HfColors.Secondary),
                )
                Spacer(Modifier.height(HfSpace.Xl))
                if (onRetry != null) {
                    PrimaryButton(text = "Try again", onClick = onRetry)
                    Spacer(Modifier.height(HfSpace.Sm))
                }
                SecondaryButton(
                    text = "Copy details",
                    onClick = {
                        val clipboard = context.getSystemService(
                            android.content.ClipboardManager::class.java,
                        )
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "Homefolio startup error",
                                "Step: $checkpoint\\n" +
                                    error.javaClass.name + ": " + (error.message ?: ""),
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun LastLaunchStoppedScreen(
    checkpoint: String,
    crashReport: String?,
    onContinue: () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
        RouteInsets {
            // Scrollable: a long crash report must never push
            // Continue off-screen (font_scale 1.3, landscape).
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(HfShape.PageMargin),
            ) {
                DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkLarge))
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    if (checkpoint == StartupCheckpoint.FIRST_SCREEN) {
                        "Homefolio crashed last time"
                    } else {
                        "Homefolio stopped last launch"
                    },
                    style = HfTextStyles.ScreenTitle.copy(color = Ivory),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    "Last launch stopped at:",
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    checkpoint,
                    style = HfTextStyles.SectionTitle.copy(
                        color = Champagne,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    "Please screenshot this screen, then tap Continue.",
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
                if (!crashReport.isNullOrBlank()) {
                    Spacer(Modifier.height(HfSpace.Lg))
                    Text(
                        crashReport.take(1500),
                        style = HfTextStyles.MonoCaption.copy(color = HfColors.Secondary),
                    )
                }
                Spacer(Modifier.height(HfSpace.Xxl))
                PrimaryButton(text = "Continue", onClick = onContinue)
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    "v" + BuildConfig.VERSION_NAME,
                    style = HfTextStyles.MonoCaption.copy(color = MutedSlate),
                )
            }
        }
    }
}

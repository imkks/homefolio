package com.homefolio.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import com.homefolio.app.data.importing.IncomingStatementIntent
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Shapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.homefolio.app.feature.backup.BackupRestoreHost
import com.homefolio.app.feature.datahealth.DataHealthEntryRow
import com.homefolio.app.feature.datahealth.DataHealthScreen
import com.homefolio.app.feature.detail.HoldingDetailScreen
import com.homefolio.app.feature.firstrun.FirstRunScreen
import com.homefolio.app.feature.holdings.HoldingsScreen
import com.homefolio.app.feature.inbox.InboxScreen
import com.homefolio.app.feature.inbox.StatementImportHost
import com.homefolio.app.feature.importreview.ImportReviewScreen
import com.homefolio.app.feature.privacy.PrivacyScreen
import com.homefolio.app.feature.settings.LicencesScreen
import com.homefolio.app.feature.settings.SettingsScreen
import com.homefolio.app.feature.summary.SummaryScreen
import com.homefolio.app.feature.tax.TaxScreen
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.HfContentWidth
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.ScreenHeader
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

// Midnight Champagne tokens — no green shades anywhere. Values live in
// the design system (ui/components/Tokens.kt); these names stay for the shell.
val InkNavy = HfColors.Background
val RaisedNavy = HfColors.Raised
val Champagne = HfColors.Champagne
val Ivory = HfColors.Ivory
val MutedSlate = HfColors.MutedSlate
val Hairline = HfColors.Hairline
val MutedRose = HfColors.LossRose

private val HomefolioColors = darkColorScheme(
    primary = Champagne, onPrimary = HfColors.OnChampagne,
    primaryContainer = HfColors.ChampagneTint,
    onPrimaryContainer = HfColors.OnChampagneWash,
    inversePrimary = HfColors.OnChampagne,
    secondary = HfColors.Secondary, onSecondary = InkNavy,
    secondaryContainer = HfColors.Higher, onSecondaryContainer = Ivory,
    tertiary = HfColors.SegmentMauve, onTertiary = InkNavy,
    tertiaryContainer = HfColors.Higher, onTertiaryContainer = Ivory,
    background = InkNavy, onBackground = Ivory,
    surface = RaisedNavy, onSurface = Ivory,
    surfaceVariant = HfColors.Higher, onSurfaceVariant = HfColors.Secondary,
    surfaceTint = RaisedNavy,
    inverseSurface = Ivory, inverseOnSurface = InkNavy,
    surfaceDim = InkNavy, surfaceBright = HfColors.Higher,
    surfaceContainerLowest = InkNavy,
    surfaceContainerLow = RaisedNavy,
    surfaceContainer = RaisedNavy,
    surfaceContainerHigh = HfColors.Higher,
    surfaceContainerHighest = HfColors.Higher,
    outline = HfColors.Outline, outlineVariant = Hairline,
    error = MutedRose, onError = InkNavy,
    errorContainer = HfColors.Higher, onErrorContainer = Ivory,
    scrim = InkNavy,
)

private val HomefolioShapes = Shapes(
    extraSmall = RoundedCornerShape(HfShape.SmallRadius),
    small = RoundedCornerShape(HfShape.SmallRadius),
    medium = RoundedCornerShape(HfShape.ControlRadius),
    large = RoundedCornerShape(HfShape.CardRadius),
    extraLarge = RoundedCornerShape(HfShape.ArchTopRadius),
)

// Material defaults (dialogs, menus, fields in every stream) speak the
// same type scale as the design system instead of Roboto defaults.
private val HomefolioTypography = Typography(
    displayLarge = HfTextStyles.DisplayFigure.copy(color = Ivory),
    displayMedium = HfTextStyles.FigureLarge.copy(color = Ivory),
    displaySmall = HfTextStyles.ScreenTitle.copy(color = Ivory),
    headlineLarge = HfTextStyles.ScreenTitle.copy(color = Ivory),
    headlineMedium = HfTextStyles.ScreenTitle.copy(color = Ivory),
    headlineSmall = HfTextStyles.SectionTitle.copy(color = Ivory),
    titleLarge = HfTextStyles.SectionTitle.copy(color = Ivory),
    titleMedium = HfTextStyles.CardTitle.copy(color = Ivory),
    titleSmall = HfTextStyles.Input.copy(color = Ivory),
    bodyLarge = HfTextStyles.Body.copy(color = Ivory),
    bodyMedium = HfTextStyles.Body.copy(color = Ivory),
    bodySmall = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
    labelLarge = HfTextStyles.Label.copy(color = Ivory),
    labelMedium = HfTextStyles.Label.copy(color = Ivory),
    labelSmall = HfTextStyles.Caption.copy(color = HfColors.Secondary),
)

class MainActivity : FragmentActivity() {
    private val pendingSharedUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingSharedUri.value = IncomingStatementIntent.extractUri(intent)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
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
            var gateDismissed by remember { mutableStateOf(!stoppedEarly) }
            var state by remember { mutableStateOf<HomefolioStateHolder?>(null) }
            var startupError by remember { mutableStateOf<Throwable?>(null) }
            var retryKey by remember { mutableStateOf(0) }
            val liveCheckpoint by StartupCheckpoint.current.collectAsState()
            val sharedUri by pendingSharedUri.collectAsState()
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
                !gateDismissed -> MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography, shapes = HomefolioShapes) {
                    LastLaunchStoppedScreen(
                        checkpoint = previousCheckpoint ?: "unknown",
                        crashReport = previousCrash,
                    ) { gateDismissed = true }
                }
                error != null -> MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography, shapes = HomefolioShapes) {
                    StartupErrorScreen(error, liveCheckpoint, onRetry = { startupError = null; retryKey++ })
                }
                readyState != null -> HomefolioApp(
                    state = readyState,
                    sharedUri = sharedUri,
                    onConsumeSharedUri = { pendingSharedUri.value = null },
                )
                else -> MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography, shapes = HomefolioShapes) {
                    LoadingScreen()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IncomingStatementIntent.extractUri(intent)?.let {
            pendingSharedUri.value = it
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Summary("Summary", HfIcons.summary),
    Holdings("Holdings", HfIcons.holdings),
    Inbox("Inbox", HfIcons.inbox),
    More("More", HfIcons.more),
}

private sealed interface Route {
    data object FirstRun : Route
    data class Main(val tab: Tab) : Route
    data class Detail(val holdingId: String) : Route
    data object ImportReview : Route
    data object Tax : Route
    data object Privacy : Route
    data object Settings : Route
    data object Licences : Route
    data object DataHealth : Route
}

@Composable
fun HomefolioApp(
    state: HomefolioStateHolder,
    sharedUri: Uri? = null,
    onConsumeSharedUri: () -> Unit = {},
) {
    val appContext = LocalContext.current
    // Async startup failures (Room/SQLCipher/DataStore collectors)
    // land here; show the error screen instead of crashing or
    // presenting empty/default data as if it were real.
    val asyncStartupError by state.startupError.collectAsState()
    val liveCheckpoint by StartupCheckpoint.current.collectAsState()
    if (asyncStartupError != null) {
        MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography, shapes = HomefolioShapes) {
            StartupErrorScreen(asyncStartupError!!, liveCheckpoint)
        }
        return
    }
    LaunchedEffect(Unit) {
        StartupCheckpoint.write(appContext, StartupCheckpoint.FIRST_SCREEN)
    }
    MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography, shapes = HomefolioShapes) {
        var route by remember { mutableStateOf<Route>(Route.FirstRun) }
        var routed by remember { mutableStateOf(false) }
        val onboarded by state.onboarded.collectAsState()
        // Restart restores: onboarded users go straight to Summary;
        // delete-all clears onboarding and returns to first-run.
        LaunchedEffect(onboarded) {
            when (onboarded) {
                true -> if (!routed) {
                    route = Route.Main(Tab.Summary)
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
            is Route.Detail -> Route.Main(Tab.Holdings)
            Route.ImportReview -> Route.Main(Tab.Inbox)
            Route.Licences -> Route.Settings
            Route.Tax, Route.Privacy, Route.Settings, Route.DataHealth ->
                Route.Main(Tab.More)
            is Route.Main -> if (current.tab != Tab.Summary) {
                Route.Main(Tab.Summary)
            } else {
                null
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
        // Handle Share / "Open with Homefolio" from email or file apps
        // only after App Lock unlocks and onboarding state is known.
        LaunchedEffect(sharedUri, locked, onboarded) {
            val uri = sharedUri ?: return@LaunchedEffect
            if (locked != false || onboarded == null) return@LaunchedEffect
            onConsumeSharedUri()
            if (onboarded == true) {
                route = Route.Main(Tab.Inbox)
                routed = true
            } else {
                state.startImport()
            }
            state.importPickedFile(uri)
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
                            route = Route.Main(Tab.Summary)
                            routed = true
                        },
                    ) { launchRestore, restoreStatus, _ ->
                        StatementImportHost(
                            state = state,
                            onReviewReady = { route = Route.ImportReview },
                            onManualEntry = {
                                state.startManually()
                                route = Route.Main(Tab.Holdings)
                                routed = true
                            },
                        ) { launchPicker ->
                            FirstRunScreen(
                                onExploreSample = {
                                    state.exploreSampleData()
                                    route = Route.Main(Tab.Summary)
                                    routed = true
                                },
                                onImportStatement = {
                                    // Import starts from an empty database, then
                                    // the system picker chooses the statement.
                                    state.startImport()
                                    launchPicker()
                                },
                                onStartManually = {
                                    state.startManually()
                                    route = Route.Main(Tab.Summary)
                                    routed = true
                                },
                                onRestoreBackup = launchRestore,
                                restoreStatus = restoreStatus,
                            )
                        }
                    }
                }
                is Route.Detail -> RouteInsets {
                    HoldingDetailScreen(
                        state = state,
                        holdingId = r.holdingId,
                        onBack = { route = Route.Main(Tab.Holdings) },
                    )
                }
                Route.ImportReview -> RouteInsets {
                    ImportReviewScreen(
                        state = state,
                        onBack = { route = Route.Main(Tab.Inbox) },
                    )
                }
                Route.Tax -> ScaffoldWithNav(Tab.More, { route = Route.Main(it) }) {
                    TaxScreen(state)
                }
                Route.Privacy -> ScaffoldWithNav(Tab.More, { route = Route.Main(it) }) {
                    PrivacyScreen(state)
                }
                Route.Settings -> ScaffoldWithNav(Tab.More, { route = Route.Main(it) }) {
                    SettingsScreen(
                        state = state,
                        onBack = { route = Route.Main(Tab.More) },
                        onOpenPrivacy = { route = Route.Privacy },
                        onOpenLicences = { route = Route.Licences },
                    )
                }
                Route.Licences -> ScaffoldWithNav(Tab.More, { route = Route.Main(it) }) {
                    LicencesScreen(onBack = { route = Route.Settings })
                }
                Route.DataHealth -> ScaffoldWithNav(Tab.More, { route = Route.Main(it) }) {
                    DataHealthScreen(
                        state = state,
                        onBack = { route = Route.Main(Tab.More) },
                        onHoldingClick = { route = Route.Detail(it) },
                        onOpenSettings = { route = Route.Settings },
                        onOpenHoldings = { route = Route.Main(Tab.Holdings) },
                    )
                }
                is Route.Main -> ScaffoldWithNav(r.tab, { route = Route.Main(it) }) {
                    when (r.tab) {
                        Tab.Summary -> SummaryScreen(
                            state = state,
                            onReviewIncomplete = { route = Route.Main(Tab.Holdings) },
                            onOpenDataHealth = { route = Route.DataHealth },
                        )
                        Tab.Holdings -> HoldingsScreen(
                            state = state,
                            onHoldingClick = { route = Route.Detail(it) },
                        )
                        Tab.Inbox -> InboxScreen(
                            state = state,
                            onReviewReady = { route = Route.ImportReview },
                            onManualEntry = {
                                route = Route.Main(Tab.Holdings)
                            },
                        )
                        Tab.More -> MoreScreen(
                            state = state,
                            onDataHealth = { route = Route.DataHealth },
                            onSettings = { route = Route.Settings },
                            onTax = { route = Route.Tax },
                            onPrivacy = { route = Route.Privacy },
                            onFirstRunOptions = { route = Route.FirstRun },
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
 * Tab routes get the same guarantee from ScaffoldWithNav instead —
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

@Composable
private fun ScaffoldWithNav(tab: Tab, onTab: (Tab) -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        // The one status-bar inset for every tab-bar route (Summary,
        // Holdings, Inbox, More, Tax, Privacy, Settings, Licences,
        // DataHealth). No navigationBarsPadding here: the content box
        // ends above the tab bar, which carries that inset itself.
        // Top/start/end insets only: safeDrawingPadding also added the
        // bottom nav inset above the tab bar (dead band).
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .windowInsetsPadding(
                    androidx.compose.foundation.layout.WindowInsets.safeDrawing
                        .only(
                            androidx.compose.foundation.layout.WindowInsetsSides.Top +
                                androidx.compose.foundation.layout.WindowInsetsSides.Horizontal,
                        ),
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.widthIn(max = HfShape.ContentMaxWidth).fillMaxWidth()) { content() }
        }
        Hairline()
        Row(
            Modifier
                .fillMaxWidth()
                .background(InkNavy)
                .navigationBarsPadding(),
        ) {
            Tab.entries.forEach { t ->
                val selected = t == tab
                val tint = if (selected) Champagne else MutedSlate
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(HfShape.ControlRadius))
                        .selectable(selected = selected, role = Role.Tab) { onTab(t) }
                        .semantics(mergeDescendants = true) {
                            contentDescription = t.label
                        }
                        .padding(vertical = HfSpace.Sm, horizontal = HfSpace.Xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    HfIcon(icon = t.icon, contentDescription = null, tint = tint)
                    Spacer(Modifier.height(HfSpace.Xs))
                    // One line, always: at font_scale 2 "Holdings"
                    // is wider than its 72dp cell on a 320dp phone and
                    // previously wrapped mid-word, growing the bar.
                    Text(
                        t.label,
                        textAlign = TextAlign.Center,
                        softWrap = false,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = HfTextStyles.Caption.copy(
                            color = tint,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreScreen(
    state: HomefolioStateHolder,
    onDataHealth: () -> Unit,
    onSettings: () -> Unit,
    onTax: () -> Unit,
    onPrivacy: () -> Unit,
    onFirstRunOptions: () -> Unit,
) {
    // No statusBarsPadding here: ScaffoldWithNav applies it once for
    // every tab route, More included.
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "More", showArchMark = true)
        Hairline()
        // Scrollable so the rows never clip at font_scale 1.3 or in
        // landscape; the header stays put above the scroll region.
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = HfShape.PageMargin,
                    end = HfShape.PageMargin,
                    bottom = HfSpace.Lg,
                ),
        ) {
            DataHealthEntryRow(
                state = state,
                onClick = onDataHealth,
                modifier = Modifier.hfEntrance(),
            )
            MoreRow(
                HfIcons.settings,
                "Settings",
                "People, accounts, display, licences, about",
                onClick = onSettings,
            )
            MoreRow(
                HfIcons.doc,
                "Tax",
                "Realised gains, 112A headroom, harvesting",
                onClick = onTax,
            )
            MoreRow(
                HfIcons.shield,
                "Privacy centre",
                "What left this phone, app lock, delete data",
                onClick = onPrivacy,
            )
            MoreRow(
                HfIcons.refresh,
                "First-run options",
                "Sample data, import, manual or restore — your holdings stay",
                onClick = onFirstRunOptions,
            )
        }
    }
}

@Composable
private fun MoreRow(
    icon: ImageVector,
    title: String,
    sub: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $sub"
            }
            // 64dp pitch, matching Settings/Privacy NavRows exactly:
            // title stack is 40 (CardTitle 20 + Xs + Caption 16, the
            // same subtitle style NavRow uses — this row previously
            // used BodySmall, so More subtitles sat a size larger
            // than every other menu row) plus Md padding top and
            // bottom. A wrapping sub still grows the row.
            .padding(vertical = HfSpace.Md),
        // Tile top aligns with the title and the 20dp chevron box
        // exactly spans the 20dp CardTitle line, so the chevron
        // glyph (centred in its box) centres on the title; neither
        // drifts when the sub wraps.
        verticalAlignment = Alignment.Top,
    ) {
        HfIcon(icon = icon, contentDescription = null, tint = HfColors.Secondary)
        Spacer(Modifier.width(HfSpace.Lg))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = HfTextStyles.CardTitle.copy(color = Ivory),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                sub,
                style = HfTextStyles.Caption.copy(color = MutedSlate),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(HfSpace.Md))
        // Same −1dp cap-line lift as NavRow/KeyValueRow chevrons;
        // this one previously sat 3dp lower than NavRow's for the
        // same title style.
        HfIcon(
            icon = HfIcons.chevron,
            contentDescription = null,
            modifier = Modifier.offset(y = (-1).dp),
            tint = MutedSlate,
        )
    }
    Hairline()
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

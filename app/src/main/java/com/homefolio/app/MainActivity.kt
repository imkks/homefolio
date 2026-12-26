package com.homefolio.app

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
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
    secondary = Champagne, onSecondary = HfColors.OnChampagne,
    secondaryContainer = HfColors.ChampagneTint, onSecondaryContainer = Ivory,
    tertiary = HfColors.Secondary, onTertiary = InkNavy,
    background = InkNavy, onBackground = Ivory,
    surface = RaisedNavy, onSurface = Ivory,
    surfaceVariant = RaisedNavy, onSurfaceVariant = HfColors.Secondary,
    surfaceContainer = RaisedNavy,
    surfaceContainerHigh = HfColors.Higher,
    surfaceContainerHighest = HfColors.Higher,
    outline = Hairline, outlineVariant = Hairline, error = MutedRose,
)

// Material defaults (dialogs, menus, fields in every stream) speak the
// same type scale as the design system instead of Roboto defaults.
private val HomefolioTypography = Typography(
    displayLarge = HfTextStyles.DisplayFigure.copy(color = Ivory),
    headlineMedium = HfTextStyles.ScreenTitle.copy(color = Ivory),
    titleLarge = HfTextStyles.SectionTitle.copy(color = Ivory),
    titleMedium = HfTextStyles.CardTitle.copy(color = Ivory),
    bodyLarge = HfTextStyles.Body.copy(color = Ivory, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = HfTextStyles.Body.copy(color = Ivory),
    bodySmall = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
    labelLarge = HfTextStyles.Label.copy(color = Ivory, fontWeight = FontWeight.SemiBold),
    labelMedium = HfTextStyles.Label.copy(color = Ivory),
    labelSmall = HfTextStyles.Caption.copy(color = HfColors.Secondary),
)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
            val liveCheckpoint by StartupCheckpoint.current.collectAsState()
            LaunchedEffect(gateDismissed) {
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
                !gateDismissed -> MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography) {
                    LastLaunchStoppedScreen(
                        checkpoint = previousCheckpoint ?: "unknown",
                        crashReport = previousCrash,
                    ) { gateDismissed = true }
                }
                error != null -> MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography) {
                    StartupErrorScreen(error, liveCheckpoint)
                }
                readyState != null -> HomefolioApp(readyState)
                else -> MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography) {
                    LoadingScreen(liveCheckpoint)
                }
            }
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
fun HomefolioApp(state: HomefolioStateHolder) {
    val appContext = LocalContext.current
    // Async startup failures (Room/SQLCipher/DataStore collectors)
    // land here; show the error screen instead of crashing or
    // presenting empty/default data as if it were real.
    val asyncStartupError by state.startupError.collectAsState()
    val liveCheckpoint by StartupCheckpoint.current.collectAsState()
    if (asyncStartupError != null) {
        MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography) {
            StartupErrorScreen(asyncStartupError!!, liveCheckpoint)
        }
        return
    }
    LaunchedEffect(Unit) {
        StartupCheckpoint.write(appContext, StartupCheckpoint.FIRST_SCREEN)
    }
    MaterialTheme(colorScheme = HomefolioColors, typography = HomefolioTypography) {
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
        DisposableEffect(lifecycleOwner, policy, onboarded) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> backgroundedAt = Instant.now()
                    Lifecycle.Event.ON_START -> {
                        if (onboarded == true &&
                            policy.shouldLock(backgroundedAt, Instant.now())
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
            authenticate(
                activity = act,
                onSuccess = { locked = false; lockError = null },
                onError = { lockError = it },
                onUnavailable = { message ->
                    // Nothing enrolled to verify against: never lock the
                    // user out of their own data; surface it honestly.
                    lockUnavailable = message
                    locked = false
                },
            )
        }
        LaunchedEffect(locked) {
            if (locked == true) tryUnlock()
        }

        Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
            if (locked != false) {
                LockScreen(errorMessage = lockError, onUnlockClick = { tryUnlock() })
                return@Surface
            }
            lockUnavailable?.let { message ->
                AlertDialog(
                    onDismissRequest = { lockUnavailable = null },
                    containerColor = HfColors.Raised,
                    shape = RoundedCornerShape(HfShape.CardRadius),
                    title = {
                        Text(
                            text = "App lock unavailable",
                            style = HfTextStyles.SectionTitle.copy(color = Ivory),
                        )
                    },
                    text = {
                        Text(
                            text = message,
                            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { lockUnavailable = null },
                            modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                        ) {
                            Text(
                                text = "Got it",
                                style = HfTextStyles.Label.copy(color = Champagne),
                            )
                        }
                    },
                )
            }
            when (val r = route) {
                Route.FirstRun -> BackupRestoreHost(
                    state = state,
                    onRestored = {
                        route = Route.Main(Tab.Summary)
                        routed = true
                    },
                ) { launchRestore, restoreStatus, _ ->
                    StatementImportHost(
                        state = state,
                        onReviewReady = { route = Route.ImportReview },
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
                is Route.Detail -> HoldingDetailScreen(
                    state = state,
                    holdingId = r.holdingId,
                    onBack = { route = Route.Main(Tab.Holdings) },
                )
                Route.ImportReview -> ImportReviewScreen(
                    state = state,
                    onBack = { route = Route.Main(Tab.Inbox) },
                )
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
                        )
                        Tab.More -> MorePlaceholder(
                            state = state,
                            onDataHealth = { route = Route.DataHealth },
                            onSettings = { route = Route.Settings },
                            onTax = { route = Route.Tax },
                            onPrivacy = { route = Route.Privacy },
                            onStartOver = { route = Route.FirstRun },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScaffoldWithNav(tab: Tab, onTab: (Tab) -> Unit, content: @Composable () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { content() }
        HorizontalDivider(color = Hairline)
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
                        .clickable(role = Role.Tab) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTab(t)
                        }
                        .semantics {
                            contentDescription = t.label + if (selected) ", selected" else ""
                        }
                        .padding(vertical = HfSpace.Sm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HfIcon(icon = t.icon, contentDescription = null, tint = tint)
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        t.label,
                        style = HfTextStyles.Caption.copy(
                            color = tint,
                            fontWeight = if (selected) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MorePlaceholder(
    state: HomefolioStateHolder,
    onDataHealth: () -> Unit,
    onSettings: () -> Unit,
    onTax: () -> Unit,
    onPrivacy: () -> Unit,
    onStartOver: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        ScreenHeader(title = "More", showArchMark = true)
        Hairline()
        Column(Modifier.padding(horizontal = HfShape.PageMargin)) {
            DataHealthEntryRow(state = state, onClick = onDataHealth)
            MoreRow(
                HfIcons.settings,
                "Settings",
                "People, accounts, display, licences, about",
                onSettings,
            )
            MoreRow(
                HfIcons.doc,
                "Tax",
                "Realised gains, 112A headroom, harvesting",
                onTax,
            )
            MoreRow(
                HfIcons.shield,
                "Privacy centre",
                "What left this phone, app lock, delete data",
                onPrivacy,
            )
            MoreRow(
                HfIcons.refresh,
                "Start over",
                "Sample data, import, or start manually",
                onStartOver,
            )
        }
    }
}

@Composable
private fun MoreRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $sub"
            }
            .padding(vertical = HfSpace.Lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .background(HfColors.Higher),
            contentAlignment = Alignment.Center,
        ) {
            HfIcon(icon = icon, contentDescription = null, tint = HfColors.Secondary)
        }
        Spacer(Modifier.width(HfSpace.Lg))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = HfTextStyles.CardTitle.copy(color = Ivory, fontSize = 17.sp),
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                sub,
                style = HfTextStyles.BodySmall.copy(color = MutedSlate),
            )
        }
        Spacer(Modifier.width(HfSpace.Md))
        HfIcon(icon = HfIcons.chevron, contentDescription = null, tint = MutedSlate)
    }
    Hairline()
}

@Composable
private fun LoadingScreen(checkpoint: String = "") {
    Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ArchMark(modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(HfSpace.Xxl))
                Text(
                    "Homefolio",
                    style = HfTextStyles.ScreenTitle.copy(color = Ivory, fontSize = 32.sp),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    "Opening your ledger",
                    style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                )
                Spacer(Modifier.height(HfSpace.Xxl))
                LinearProgressIndicator(
                    modifier = Modifier
                        .width(128.dp)
                        .height(HfSpace.Xs)
                        .clip(RoundedCornerShape(HfSpace.Xs)),
                    color = Champagne,
                    trackColor = Hairline,
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    "v" + BuildConfig.VERSION_NAME,
                    style = HfTextStyles.MonoCaption.copy(color = Champagne),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    "Step: " + checkpoint,
                    style = HfTextStyles.Caption.copy(color = MutedSlate),
                )
            }
        }
    }
}

@Composable
private fun StartupErrorScreen(error: Throwable, checkpoint: String = "") {
    Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
        Column(
            Modifier
                .padding(HfShape.PageMargin)
                .statusBarsPadding()
        ) {
            ArchMark()
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                "Homefolio could not start",
                style = HfTextStyles.SectionTitle.copy(color = Ivory, fontSize = 24.sp),
            )
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                "Your data has not been deleted. Please screenshot this screen.\n\n" +
                    "Stopped at step: " + checkpoint + "\n\n" +
                    error.javaClass.simpleName + ": " + (error.message ?: ""),
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        }
    }
}

@Composable
private fun CrashReportScreen(report: String, onDismiss: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = InkNavy) {
        Column(
            Modifier
                .padding(HfShape.PageMargin)
                .statusBarsPadding()
        ) {
            ArchMark()
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                "Homefolio crashed last time",
                style = HfTextStyles.SectionTitle.copy(color = Ivory, fontSize = 24.sp),
            )
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                report.take(2000),
                style = HfTextStyles.MonoCaption.copy(
                    color = HfColors.Secondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                ),
            )
            Spacer(Modifier.height(HfSpace.Xl))
            PrimaryButton(text = "Continue", onClick = onDismiss)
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
        Column(
            Modifier
                .padding(HfShape.PageMargin)
                .statusBarsPadding()
        ) {
            ArchMark()
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                if (checkpoint == StartupCheckpoint.FIRST_SCREEN) {
                    "Homefolio crashed last time"
                } else {
                    "Homefolio stopped last launch"
                },
                style = HfTextStyles.SectionTitle.copy(color = Ivory, fontSize = 24.sp),
            )
            Spacer(Modifier.height(HfSpace.Lg))
            Text(
                "Last launch stopped at:",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                checkpoint,
                style = HfTextStyles.Figure.copy(
                    color = Champagne,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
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
                    style = HfTextStyles.MonoCaption.copy(
                        color = HfColors.Secondary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    ),
                )
            }
            Spacer(Modifier.height(HfSpace.Xxl))
            PrimaryButton(text = "Continue", onClick = onContinue)
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                "v" + BuildConfig.VERSION_NAME,
                style = HfTextStyles.MonoCaption.copy(color = Champagne),
            )
        }
    }
}

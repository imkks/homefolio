package com.homefolio.app

import android.os.Bundle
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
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

// Midnight Champagne tokens — no green shades anywhere.
val InkNavy = Color(0xFF0B1020)
val RaisedNavy = Color(0xFF141A2E)
val Champagne = Color(0xFFC9A86A)
val Ivory = Color(0xFFF4EFE6)
val MutedSlate = Color(0xFF9AA3B8)
val Hairline = Color(0xFF262E47)
val MutedRose = Color(0xFFC47A7A)

private val HomefolioColors = darkColorScheme(
    primary = Champagne, onPrimary = InkNavy,
    background = InkNavy, onBackground = Ivory,
    surface = RaisedNavy, onSurface = Ivory,
    surfaceVariant = RaisedNavy, onSurfaceVariant = MutedSlate,
    outline = Hairline, error = MutedRose,
)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // One state holder for the whole app: repositories, shared scope
        // and hide-amounts. ViewModel-scoped, so it survives rotation.
        val state = ViewModelProvider(this)[HomefolioStateHolder::class.java]
        setContent { HomefolioApp(state) }
    }
}

private enum class Tab(val label: String) {
    Summary("Summary"), Holdings("Holdings"), Inbox("Inbox"), More("More")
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
}

@Composable
fun HomefolioApp(state: HomefolioStateHolder) {
    MaterialTheme(colorScheme = HomefolioColors) {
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
                false -> route = Route.FirstRun
                null -> Unit
            }
        }
        // ---- App lock + FLAG_SECURE ---------------------------------
        val privacy by state.privacy.collectAsState()
        val policy = privacy.appLockPolicy
        val activity = LocalContext.current as? FragmentActivity
        var locked by remember { mutableStateOf<Boolean?>(null) }
        var backgroundedAt by remember { mutableStateOf<Instant?>(null) }
        var lockError by remember { mutableStateOf<String?>(null) }
        var lockUnavailable by remember { mutableStateOf<String?>(null) }
        // Cold start: lock if enabled. Policy loads from Room async;
        // until first emission the default policy (enabled) applies,
        // so content is never shown before the lock decision.
        LaunchedEffect(privacy.loaded, policy.isEnabled) {
            if (!privacy.loaded) return@LaunchedEffect
            if (locked == null) locked = policy.isEnabled
            if (!policy.isEnabled) locked = false
        }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner, policy) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> backgroundedAt = Instant.now()
                    Lifecycle.Event.ON_START -> {
                        if (policy.shouldLock(backgroundedAt, Instant.now())) {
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
            when (val r = route) {
                Route.FirstRun -> StatementImportHost(
                    state = state,
                    onReviewReady = { route = Route.ImportReview },
                ) { launchPicker ->
                    FirstRunScreen(
                        onExploreSample = {
                            state.exploreSampleData()
                            route = Route.Main(Tab.Summary)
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
                        },
                    )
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
                is Route.Main -> ScaffoldWithNav(r.tab, { route = Route.Main(it) }) {
                    when (r.tab) {
                        Tab.Summary -> SummaryScreen(
                            state = state,
                            onReviewIncomplete = { route = Route.Main(Tab.Holdings) },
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
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Tab) { onTab(t) }
                        .semantics {
                            contentDescription = t.label + if (selected) ", selected" else ""
                        }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (selected) "●" else "○",
                        color = if (selected) Champagne else MutedSlate,
                        fontSize = 12.sp,
                    )
                    Text(
                        t.label,
                        color = if (selected) Champagne else MutedSlate,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MorePlaceholder(
    onSettings: () -> Unit,
    onTax: () -> Unit,
    onPrivacy: () -> Unit,
    onStartOver: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp)
            .statusBarsPadding(),
    ) {
        Text("More", color = Ivory, fontFamily = FontFamily.Serif, fontSize = 28.sp)
        Spacer(Modifier.height(24.dp))
        MoreRow("Settings", "People, accounts, display, licences, about", onSettings)
        MoreRow("Tax", "Realised gains, 112A headroom, harvesting", onTax)
        MoreRow("Privacy centre", "What left this phone, app lock, delete data", onPrivacy)
        MoreRow("Start over", "Sample data, import, or start manually", onStartOver)
    }
}

@Composable
private fun MoreRow(title: String, sub: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $sub"
            }
            .padding(vertical = 16.dp),
    ) {
        Text(title, color = Ivory, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, color = MutedSlate, fontSize = 14.sp)
    }
    HorizontalDivider(color = Hairline)
}

package com.homefolio.app.ui.shell

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.Eyebrow
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextField
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.LedgerSegmented
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.ScopeOption
import com.homefolio.app.ui.theme.LocalInkMarigold
import com.homefolio.app.ui.theme.LocalPassbook
import com.homefolio.app.ui.theme.PassbookScale
import com.homefolio.app.ui.theme.PassbookTheme
import com.homefolio.app.ui.theme.ThemeLook
import com.homefolio.app.ui.theme.ThemeMode

/**
 * App shell (Ink & Marigold, SPEC-FIXES §1 chrome matrix):
 * bottom bar Overview · Holdings · [Add] · Tax · Inbox (badge),
 * gear top-right on tab screens opening the destinations sheet,
 * eye beside it, one scope pill opening one scope sheet. No bell,
 * no More tab. Quality / Look-through / Reconcile / Settings are
 * pushed screens: back, origin tab stays selected. Tablet/wide
 * keeps the left rail with all destinations.
 */
enum class Destination(
    val label: String,
    val shortLabel: String,
    val group: String,
    val icon: ImageVector,
    val scopeTab: Boolean,
) {
    Summary("Overview", "Overview", "Portfolio", HfIcons.summary, true),
    Holdings("Holdings", "Holdings", "Portfolio", HfIcons.holdings, true),
    Quality("Quality", "Quality", "Portfolio", HfIcons.quality, true),
    LookThrough("Look-through", "Look", "Portfolio", HfIcons.lookThrough, true),
    Inbox("Inbox", "Inbox", "Operations", HfIcons.inbox, false),
    Reconcile("Reconcile", "Reconcile", "Operations", HfIcons.reconcile, true),
    Tax("Tax", "Tax", "Tax & System", HfIcons.tax, true),
    Settings("Settings", "Settings", "Tax & System", HfIcons.settings, false),
    ;

    companion object {
        /** Bottom-bar tabs around the centre Add button. */
        val tabs: List<Destination> =
            listOf(Summary, Holdings, Tax, Inbox)

        /** Pushed from the gear sheet / rows; origin tab stays lit. */
        val pushed: List<Destination> =
            listOf(Quality, LookThrough, Reconcile, Settings)
    }
}

/** One holding the command palette can jump to (web palette Holdings). */
data class PaletteHolding(
    val id: String,
    val label: String,
    val detail: String,
    val keywords: String = "",
)

/** One fund in the scope sheet's fund group. */
data class ScopeFund(val id: String, val name: String)

/**
 * Shell root: re-themes everything inside the shell, chrome
 * included, in the look MainActivity owns (Passbook / Graphite /
 * High contrast, persisted there with the mode) so routes
 * outside the shell keep the same look.
 */
@Composable
fun AppShell(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    scopeOptions: List<ScopeOption>,
    scopeId: String,
    onScope: (String) -> Unit,
    bucket: AssetBucket,
    onBucket: (AssetBucket) -> Unit,
    amountsHidden: Boolean,
    onTogglePrivacy: () -> Unit,
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    isSample: Boolean,
    onLeaveSample: () -> Unit,
    updating: Boolean,
    badges: Map<Destination, Int> = emptyMap(),
    onFirstRunOptions: () -> Unit = {},
    paletteHoldings: List<PaletteHolding> = emptyList(),
    onPaletteHolding: (String) -> Unit = {},
    onSyncFeeds: (() -> Unit)? = null,
    look: ThemeLook = ThemeLook.Passbook,
    onLook: (ThemeLook) -> Unit = {},
    /** Origin tab lit in the bottom bar for pushed screens. */
    selectedTab: Destination = destination,
    /** Back for pushed screens; null on tab screens. */
    onBack: (() -> Unit)? = null,
    /** False when the screen renders its own header (holding detail). */
    showTopBar: Boolean = true,
    /** Title-only top bar (Privacy, Licences): back + title, no pill. */
    topBarTitle: String? = null,
    fundOptions: List<ScopeFund> = emptyList(),
    selectedFundId: String? = null,
    onFund: (String?) -> Unit = {},
    fyLabel: String? = null,
    fyOptions: List<String> = emptyList(),
    onFy: (String) -> Unit = {},
    qualityCaption: String? = null,
    onGuide: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onBackup: () -> Unit = {},
    onAddImport: () -> Unit = {},
    onAddManual: () -> Unit = {},
    onAddRestore: () -> Unit = {},
    /** CSV template / format override doors (live in Inbox). */
    onAddFooter: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    PassbookTheme(mode = themeMode, look = look) {
        AppShellInner(
            destination = destination,
            onDestination = onDestination,
            scopeOptions = scopeOptions,
            scopeId = scopeId,
            onScope = onScope,
            bucket = bucket,
            onBucket = onBucket,
            amountsHidden = amountsHidden,
            onTogglePrivacy = onTogglePrivacy,
            themeMode = themeMode,
            onThemeMode = onThemeMode,
            look = look,
            onLook = onLook,
            isSample = isSample,
            onLeaveSample = onLeaveSample,
            updating = updating,
            badges = badges,
            onFirstRunOptions = onFirstRunOptions,
            paletteHoldings = paletteHoldings,
            onPaletteHolding = onPaletteHolding,
            onSyncFeeds = onSyncFeeds,
            selectedTab = selectedTab,
            onBack = onBack,
            showTopBar = showTopBar,
            topBarTitle = topBarTitle,
            fundOptions = fundOptions,
            selectedFundId = selectedFundId,
            onFund = onFund,
            fyLabel = fyLabel,
            fyOptions = fyOptions,
            onFy = onFy,
            qualityCaption = qualityCaption,
            onGuide = onGuide,
            onPrivacy = onPrivacy,
            onBackup = onBackup,
            onAddImport = onAddImport,
            onAddManual = onAddManual,
            onAddRestore = onAddRestore,
            onAddFooter = onAddFooter,
            content = content,
        )
    }
}

@Composable
private fun AppShellInner(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    scopeOptions: List<ScopeOption>,
    scopeId: String,
    onScope: (String) -> Unit,
    bucket: AssetBucket,
    onBucket: (AssetBucket) -> Unit,
    amountsHidden: Boolean,
    onTogglePrivacy: () -> Unit,
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    isSample: Boolean,
    onLeaveSample: () -> Unit,
    updating: Boolean,
    badges: Map<Destination, Int> = emptyMap(),
    onFirstRunOptions: () -> Unit = {},
    look: ThemeLook = ThemeLook.Passbook,
    onLook: (ThemeLook) -> Unit = {},
    paletteHoldings: List<PaletteHolding> = emptyList(),
    onPaletteHolding: (String) -> Unit = {},
    onSyncFeeds: (() -> Unit)? = null,
    selectedTab: Destination = destination,
    onBack: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    topBarTitle: String? = null,
    fundOptions: List<ScopeFund> = emptyList(),
    selectedFundId: String? = null,
    onFund: (String?) -> Unit = {},
    fyLabel: String? = null,
    fyOptions: List<String> = emptyList(),
    onFy: (String) -> Unit = {},
    qualityCaption: String? = null,
    onGuide: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onBackup: () -> Unit = {},
    onAddImport: () -> Unit = {},
    onAddManual: () -> Unit = {},
    onAddRestore: () -> Unit = {},
    onAddFooter: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val p = LocalPassbook.current
    var paletteOpen by remember { mutableStateOf(false) }
    var shortcutsOpen by remember { mutableStateOf(false) }
    var scopeSheetOpen by remember { mutableStateOf(false) }
    var gearSheetOpen by remember { mutableStateOf(false) }
    var addSheetOpen by remember { mutableStateOf(false) }
    // Sample-data confirm before Import / Manual / Restore (§8.1):
    // the pending action runs only after leaving sample.
    var pendingAddAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var chordAt by remember { mutableLongStateOf(0L) }
    val shellFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { shellFocus.requestFocus() } }

    fun runAddAction(action: () -> Unit) {
        addSheetOpen = false
        if (isSample) {
            pendingAddAction = action
        } else {
            action()
        }
    }

    // Hardware-keyboard shortcuts. Ancestor onKeyEvent fires after
    // the focused child, so text fields that consume typing never
    // trigger single-key shortcuts; Ctrl/Cmd+K still toggles.
    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if ((event.isCtrlPressed || event.isMetaPressed) &&
            event.key == Key.K
        ) {
            shortcutsOpen = false
            paletteOpen = !paletteOpen
            return true
        }
        if (paletteOpen || shortcutsOpen) return false
        if (event.key == Key.Escape) {
            chordAt = 0L
            return true
        }
        if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) {
            return false
        }
        if (event.key == Key.Slash && event.isShiftPressed) {
            shortcutsOpen = true
            return true
        }
        val now = System.currentTimeMillis()
        if (chordAt != 0L && now - chordAt <= 900L) {
            val dest = when (event.key) {
                Key.O -> Destination.Summary
                Key.H -> Destination.Holdings
                Key.D -> Destination.Quality
                Key.T -> Destination.Tax
                Key.I -> Destination.Inbox
                Key.R -> Destination.Reconcile
                Key.L -> Destination.LookThrough
                Key.S -> Destination.Settings
                else -> null
            }
            chordAt = 0L
            if (dest != null) {
                onDestination(dest)
                return true
            }
            return false
        }
        chordAt = 0L
        return when (event.key) {
            Key.G -> {
                chordAt = now
                true
            }
            Key.P -> {
                onTogglePrivacy()
                true
            }
            else -> false
        }
    }

    if (paletteOpen) {
        CommandPalette(
            destination = destination,
            onDestination = { paletteOpen = false; onDestination(it) },
            scopeOptions = scopeOptions,
            onScope = { paletteOpen = false; onScope(it) },
            amountsHidden = amountsHidden,
            onTogglePrivacy = { paletteOpen = false; onTogglePrivacy() },
            themeMode = themeMode,
            onThemeMode = { paletteOpen = false; onThemeMode(it) },
            look = look,
            onLook = { paletteOpen = false; onLook(it) },
            holdings = paletteHoldings,
            onHolding = { paletteOpen = false; onPaletteHolding(it) },
            isSample = isSample,
            onSyncFeeds = onSyncFeeds?.let { sync ->
                { paletteOpen = false; sync() }
            },
            onShortcuts = {
                paletteOpen = false
                shortcutsOpen = true
            },
            onDismiss = { paletteOpen = false },
        )
    }
    if (shortcutsOpen) {
        ShortcutsDialog(onDismiss = { shortcutsOpen = false })
    }
    if (scopeSheetOpen) {
        ScopeSheet(
            destination = destination,
            scopeOptions = scopeOptions,
            scopeId = scopeId,
            bucket = bucket,
            fundOptions = fundOptions,
            selectedFundId = selectedFundId,
            fyLabel = fyLabel,
            fyOptions = fyOptions,
            onApply = { personId, newBucket, fundId, fy ->
                scopeSheetOpen = false
                onScope(personId)
                if (destination != Destination.Tax) {
                    onBucket(newBucket)
                    onFund(fundId)
                }
                if (fy != null) onFy(fy)
            },
            onDismiss = { scopeSheetOpen = false },
        )
    }
    if (gearSheetOpen) {
        GearSheet(
            qualityCaption = qualityCaption,
            onDestination = { gearSheetOpen = false; onDestination(it) },
            onGuide = { gearSheetOpen = false; onGuide() },
            onSearch = { gearSheetOpen = false; paletteOpen = true },
            onPrivacy = { gearSheetOpen = false; onPrivacy() },
            onBackup = { gearSheetOpen = false; onBackup() },
            onFirstRunOptions = {
                gearSheetOpen = false
                onFirstRunOptions()
            },
            onDismiss = { gearSheetOpen = false },
        )
    }
    if (addSheetOpen) {
        AddSheet(
            onImport = { runAddAction(onAddImport) },
            onManual = { runAddAction(onAddManual) },
            onRestore = { runAddAction(onAddRestore) },
            onFooter = { addSheetOpen = false; onAddFooter() },
            onDismiss = { addSheetOpen = false },
        )
    }
    pendingAddAction?.let { action ->
        HfDialog(
            onDismissRequest = { pendingAddAction = null },
            title = "Leave sample data?",
            confirmText = "Leave sample",
            onConfirm = {
                pendingAddAction = null
                onLeaveSample()
                action()
            },
            dismissText = "Stay in sample",
        ) {
            Text(
                text = "Your real ledger is unchanged. Sample numbers " +
                    "are replaced by your own data.",
                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
            )
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(p.surface)
            .focusRequester(shellFocus)
            .focusable()
            .onKeyEvent { handleKey(it) },
    ) {
        val wide = maxWidth >= 768.dp
        val xl = maxWidth >= 1280.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                LeftRail(
                    destination = destination,
                    selectedTab = selectedTab,
                    onDestination = onDestination,
                    badges = badges,
                    labelled = xl,
                    onSearch = { paletteOpen = true },
                    onShortcuts = { shortcutsOpen = true },
                    onAdd = { addSheetOpen = true },
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (showTopBar) {
                    TopBar(
                        destination = destination,
                        scopeOptions = scopeOptions,
                        scopeId = scopeId,
                        bucket = bucket,
                        fundOptions = fundOptions,
                        selectedFundId = selectedFundId,
                        fyLabel = fyLabel,
                        amountsHidden = amountsHidden,
                        onTogglePrivacy = onTogglePrivacy,
                        updating = updating,
                        onBack = onBack,
                        topBarTitle = topBarTitle,
                        onScopePill = { scopeSheetOpen = true },
                        onGear = { gearSheetOpen = true },
                    )
                }
                if (isSample) {
                    // Persistent sample strip on every tab and pushed
                    // data screen (§8.1): one line, Leave always visible.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.highlightSoft)
                            .padding(horizontal = HfShape.PageMargin),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Sample data",
                            modifier = Modifier.weight(1f),
                            style = HfTextStyles.Caption.copy(color = p.ink),
                            maxLines = 1,
                            softWrap = false,
                        )
                        QuietAction(text = "Leave", onClick = onLeaveSample)
                    }
                    Hairline()
                }
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                if (!wide) {
                    BottomNav(
                        selectedTab = selectedTab,
                        destination = destination,
                        onDestination = onDestination,
                        badges = badges,
                        onAdd = { addSheetOpen = true },
                    )
                }
            }
        }
    }
}

/**
 * Which scope the pill shows (SPEC-FIXES §1–§2): person · bucket
 * (· fund) on Overview/Holdings/Look-through, person · bucket on
 * Quality, person only on Reconcile, person · FY only on Tax
 * (bucket/fund never filter Tax), disabled "Household" on
 * Inbox/Settings.
 */
private enum class PillKind { PersonBucketFund, PersonBucket, Person, PersonFy, Household }

private fun pillKind(destination: Destination): PillKind = when (destination) {
    Destination.Summary, Destination.Holdings, Destination.LookThrough ->
        PillKind.PersonBucketFund
    Destination.Quality -> PillKind.PersonBucket
    Destination.Reconcile -> PillKind.Person
    Destination.Tax -> PillKind.PersonFy
    Destination.Inbox, Destination.Settings -> PillKind.Household
}

/** Masked identifier exactly as fixture: ••••4821, no spaced dots. */
internal fun maskedDisplay(masked: String?): String? {
    if (masked == null) return null
    val tail = masked.filter { it.isLetterOrDigit() }.takeLast(4)
    return if (tail.isEmpty()) masked else "••••$tail"
}

private fun personPillLabel(options: List<ScopeOption>, scopeId: String): String {
    val option = options.firstOrNull { it.id == scopeId }
        ?: return "Selected PAN"
    if (option.id == "family") return "Family"
    val masked = maskedDisplay(option.maskedPan)
    return if (masked != null) "${option.name} $masked" else option.name
}

@Composable
private fun TopBar(
    destination: Destination,
    scopeOptions: List<ScopeOption>,
    scopeId: String,
    bucket: AssetBucket,
    fundOptions: List<ScopeFund>,
    selectedFundId: String?,
    fyLabel: String?,
    amountsHidden: Boolean,
    onTogglePrivacy: () -> Unit,
    updating: Boolean,
    onBack: (() -> Unit)?,
    topBarTitle: String?,
    onScopePill: () -> Unit,
    onGear: () -> Unit,
) {
    val p = LocalPassbook.current
    val ink = LocalInkMarigold.current
    val isTab = destination in Destination.tabs
    Column(Modifier.fillMaxWidth().background(p.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PassbookScale.HeaderHeight)
                .padding(horizontal = HfSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (topBarTitle != null) {
                if (onBack != null) {
                    ShellIconButton(
                        icon = HfIcons.back,
                        description = "Back",
                        onClick = onBack,
                    )
                }
                Text(
                    text = topBarTitle,
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.SectionTitle.copy(color = p.ink),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                if (!isTab && onBack != null) {
                    ShellIconButton(
                        icon = HfIcons.back,
                        description = "Back",
                        onClick = onBack,
                    )
                }
                val kind = pillKind(destination)
                val pillText = when (kind) {
                    PillKind.Household -> "Household"
                    PillKind.Person -> personPillLabel(scopeOptions, scopeId)
                    PillKind.PersonFy ->
                        personPillLabel(scopeOptions, scopeId) +
                            (fyLabel?.let { " · FY $it" } ?: "")
                    PillKind.PersonBucket, PillKind.PersonBucketFund -> {
                        val fundName = if (kind == PillKind.PersonBucketFund) {
                            fundOptions.firstOrNull { it.id == selectedFundId }?.name
                        } else {
                            null
                        }
                        personPillLabel(scopeOptions, scopeId) +
                            " · " + bucket.label +
                            (fundName?.let { " · $it" } ?: "")
                    }
                }
                // One scope pill: open text + chevron, not a boxed chip.
                // Disabled "Household" has no chevron and no tap.
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(min = HfShape.MinTouchTarget)
                        .then(
                            if (kind == PillKind.Household) {
                                Modifier
                            } else {
                                Modifier
                                    .clip(RoundedCornerShape(HfShape.SmallRadius))
                                    .clickable(role = Role.Button) { onScopePill() }
                                    .semantics {
                                        contentDescription =
                                            "Scope, $pillText. Change scope."
                                    }
                            },
                        )
                        .padding(horizontal = HfSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.animation.AnimatedContent(
                        targetState = pillText,
                        transitionSpec = {
                            androidx.compose.animation.fadeIn(
                                androidx.compose.animation.core.tween(140),
                            ) togetherWith androidx.compose.animation.fadeOut(
                                androidx.compose.animation.core.tween(140),
                            )
                        },
                        label = "scopePill",
                    ) { pillLabel ->
                    Text(
                        text = pillLabel,
                        style = HfTextStyles.Body.copy(
                            color = if (kind == PillKind.Household) {
                                ink.muted
                            } else {
                                p.ink
                            },
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    }
                    if (kind != PillKind.Household) {
                        Spacer(Modifier.width(HfSpace.Xs))
                        HfIcon(
                            icon = HfIcons.chevronDown,
                            contentDescription = null,
                            tint = ink.muted,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                // Eye on tab screens and pushed amount screens;
                // Settings carries it as a toggle row instead (§1).
                if (destination != Destination.Settings) {
                    ShellIconButton(
                        icon = if (amountsHidden) HfIcons.eyeOff else HfIcons.eye,
                        description = if (amountsHidden) {
                            "Amounts hidden. Show amounts."
                        } else {
                            "Hide amounts."
                        },
                        selected = amountsHidden,
                        onClick = onTogglePrivacy,
                    )
                }
                // Gear on tab screens only; pushed screens have back.
                if (isTab) {
                    ShellIconButton(
                        icon = HfIcons.gear,
                        description = "App menu",
                        onClick = onGear,
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.rule))
        if (updating) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.indicator))
        }
    }
}

@Composable
private fun ShellIconButton(
    icon: ImageVector,
    description: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPassbook.current
    val ink = LocalInkMarigold.current
    Box(
        modifier = Modifier
            .size(HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics {
                contentDescription = description
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        HfIcon(
            icon = icon,
            contentDescription = null,
            tint = if (selected) ink.accentText else ink.muted,
        )
    }
}

@Composable
private fun BottomNav(
    selectedTab: Destination,
    destination: Destination,
    onDestination: (Destination) -> Unit,
    badges: Map<Destination, Int>,
    onAdd: () -> Unit,
) {
    val p = LocalPassbook.current
    Column(Modifier.fillMaxWidth().background(p.surfaceRaised)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.rule))
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomNavItem(
                dest = Destination.Summary,
                selected = selectedTab == Destination.Summary,
                badge = 0,
                modifier = Modifier.weight(1f),
                onClick = { onDestination(Destination.Summary) },
            )
            BottomNavItem(
                dest = Destination.Holdings,
                selected = selectedTab == Destination.Holdings,
                badge = 0,
                modifier = Modifier.weight(1f),
                onClick = { onDestination(Destination.Holdings) },
            )
            AddNavItem(
                modifier = Modifier.weight(1f),
                onClick = onAdd,
            )
            BottomNavItem(
                dest = Destination.Tax,
                selected = selectedTab == Destination.Tax,
                badge = 0,
                modifier = Modifier.weight(1f),
                onClick = { onDestination(Destination.Tax) },
            )
            BottomNavItem(
                dest = Destination.Inbox,
                selected = selectedTab == Destination.Inbox,
                // Badge clears while standing in Inbox (§1).
                badge = if (destination == Destination.Inbox) {
                    0
                } else {
                    badges[Destination.Inbox] ?: 0
                },
                modifier = Modifier.weight(1f),
                onClick = { onDestination(Destination.Inbox) },
            )
        }
    }
}

/**
 * One nav-selected treatment (SPEC-FIXES §4): marigold icon +
 * marigold label + 3dp marigold underline tick; unselected muted.
 * No pill, no solid block.
 */
@Composable
private fun BottomNavItem(
    dest: Destination,
    selected: Boolean,
    badge: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val ink = LocalInkMarigold.current
    val tint = if (selected) ink.accentText else ink.muted
    Column(
        modifier = modifier
            .heightIn(min = PassbookScale.BottomNavHeight)
            .selectable(selected = selected, role = Role.Tab) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = dest.label +
                    if (badge > 0) ", $badge items need attention" else ""
            }
            .padding(vertical = HfSpace.Sm, horizontal = HfSpace.Xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            HfIcon(icon = dest.icon, contentDescription = null, tint = tint)
            if (badge > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(start = 12.dp, bottom = 12.dp),
                ) { NavBadge(count = badge) }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = dest.shortLabel,
            textAlign = TextAlign.Center,
            softWrap = false,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = HfTextStyles.Caption.copy(
                color = tint,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
        Spacer(Modifier.height(3.dp))
        com.homefolio.app.ui.components.NavSelectedTick(
            selected = selected,
            color = ink.accentFill,
        )
    }
}

/** Centre Add: one button, labelled on every screen, opens Add sheet. */
@Composable
private fun AddNavItem(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ink = LocalInkMarigold.current
    Column(
        modifier = modifier
            .heightIn(min = PassbookScale.BottomNavHeight)
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "Add"
            }
            .padding(vertical = HfSpace.Sm, horizontal = HfSpace.Xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(HfShape.SmallRadius))
                .background(ink.accentFill),
            contentAlignment = Alignment.Center,
        ) {
            HfIcon(
                icon = HfIcons.add,
                contentDescription = null,
                tint = ink.onAccentFill,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Add",
            textAlign = TextAlign.Center,
            softWrap = false,
            maxLines = 1,
            style = HfTextStyles.Caption.copy(
                color = ink.accentText,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun NavBadge(count: Int) {
    val ink = LocalInkMarigold.current
    Box(
        modifier = Modifier
            .heightIn(min = 16.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(ink.accentFill)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = HfTextStyles.Eyebrow.copy(color = ink.onAccentFill),
            maxLines = 1,
            softWrap = false,
        )
    }
}

// ---------------------------------------------------------------------------
// Sheets: scope (§13.4), gear (§13.2), Add (§13.3). Destinations and
// choices only — no controls hiding in the gear sheet, no overflow
// inside the Add sheet.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HfSheet(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val p = LocalPassbook.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.surfaceRaised,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = HfShape.PageMargin)
                .padding(bottom = HfSpace.Lg),
        ) {
            content()
        }
    }
}

@Composable
private fun SheetTitle(text: String) {
    val p = LocalPassbook.current
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = HfSpace.Sm)
            .semantics { contentDescription = text },
        style = HfTextStyles.SectionTitle.copy(color = p.ink),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SheetRow(
    label: String,
    caption: String? = null,
    icon: ImageVector? = null,
    selected: Boolean = false,
    showRadio: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPassbook.current
    val ink = LocalInkMarigold.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .clickable(role = if (showRadio) Role.RadioButton else Role.Button) {
                onClick()
            }
            .semantics(mergeDescendants = true) {
                contentDescription = label +
                    (caption?.let { ", $it" } ?: "") +
                    if (selected) ", selected" else ""
                this.selected = selected
            }
            .padding(vertical = HfSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            HfIcon(icon = icon, contentDescription = null, tint = ink.muted)
            Spacer(Modifier.width(HfSpace.Md))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = HfTextStyles.Body.copy(
                    color = p.ink,
                    fontWeight = if (selected) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                ),
            )
            if (caption != null) {
                Text(
                    text = caption,
                    style = HfTextStyles.Caption.copy(color = ink.muted),
                )
            }
        }
        if (showRadio) {
            Text(
                text = if (selected) "◉" else "○",
                style = HfTextStyles.Body.copy(
                    color = if (selected) ink.accentText else ink.muted,
                ),
            )
        } else {
            HfIcon(
                icon = HfIcons.chevronRight,
                contentDescription = null,
                tint = ink.muted,
            )
        }
    }
}

@Composable
private fun GearSheet(
    qualityCaption: String?,
    onDestination: (Destination) -> Unit,
    onGuide: () -> Unit,
    onSearch: () -> Unit,
    onPrivacy: () -> Unit,
    onBackup: () -> Unit,
    onFirstRunOptions: () -> Unit,
    onDismiss: () -> Unit,
) {
    HfSheet(onDismiss = onDismiss) {
        SheetRow(
            label = "Quality",
            caption = qualityCaption,
            icon = HfIcons.quality,
            onClick = { onDestination(Destination.Quality) },
        )
        Hairline()
        SheetRow(
            label = "Look-through",
            icon = HfIcons.lookThrough,
            onClick = { onDestination(Destination.LookThrough) },
        )
        Hairline()
        SheetRow(
            label = "Reconcile",
            icon = HfIcons.reconcile,
            onClick = { onDestination(Destination.Reconcile) },
        )
        Hairline()
        SheetRow(label = "Guide", icon = HfIcons.doc, onClick = onGuide)
        Hairline()
        SheetRow(label = "Search", icon = HfIcons.search, onClick = onSearch)
        Hairline()
        SheetRow(
            label = "Privacy & feeds",
            icon = HfIcons.shield,
            onClick = onPrivacy,
        )
        Hairline()
        SheetRow(label = "Backup", icon = HfIcons.inbox, onClick = onBackup)
        Hairline()
        SheetRow(
            label = "Settings",
            icon = HfIcons.settings,
            onClick = { onDestination(Destination.Settings) },
        )
        Hairline()
        SheetRow(label = "First-run options", onClick = onFirstRunOptions)
    }
}

@Composable
private fun AddSheet(
    onImport: () -> Unit,
    onManual: () -> Unit,
    onRestore: () -> Unit,
    onFooter: () -> Unit,
    onDismiss: () -> Unit,
) {
    HfSheet(onDismiss = onDismiss) {
        SheetTitle("Add")
        SheetRow(
            label = "Import statements",
            caption = "CAMS, MFCentral, Zerodha and more · read on this phone",
            icon = HfIcons.doc,
            onClick = onImport,
        )
        Hairline()
        SheetRow(
            label = "Add manually",
            caption = "A holding, transaction or balance",
            icon = HfIcons.add,
            onClick = onManual,
        )
        Hairline()
        SheetRow(
            label = "Restore backup",
            caption = "From an encrypted backup file",
            icon = HfIcons.inbox,
            onClick = onRestore,
        )
        Spacer(Modifier.height(HfSpace.Md))
        // Quiet footer text rows, not an overflow inside the sheet.
        QuietAction(text = "CSV template", onClick = onFooter)
        QuietAction(text = "Format override", onClick = onFooter)
    }
}

@Composable
private fun ScopeSheet(
    destination: Destination,
    scopeOptions: List<ScopeOption>,
    scopeId: String,
    bucket: AssetBucket,
    fundOptions: List<ScopeFund>,
    selectedFundId: String?,
    fyLabel: String?,
    fyOptions: List<String>,
    onApply: (String, AssetBucket, String?, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val ink = LocalInkMarigold.current
    val kind = pillKind(destination)
    var draftPerson by remember(scopeId) { mutableStateOf(scopeId) }
    var draftBucket by remember(bucket) { mutableStateOf(bucket) }
    var draftFund by remember(selectedFundId) { mutableStateOf(selectedFundId) }
    var draftFy by remember(fyLabel) { mutableStateOf(fyLabel) }
    var fundQuery by remember { mutableStateOf("") }
    val showFund = kind == PillKind.PersonBucketFund &&
        (draftBucket == AssetBucket.MutualFunds || draftFund != null)
    val shownFunds = fundOptions.filter {
        fundQuery.isBlank() || it.name.contains(fundQuery, ignoreCase = true)
    }
    val primaryLabel = when (kind) {
        PillKind.PersonFy ->
            "Show " + personPillLabel(scopeOptions, draftPerson) +
                (draftFy?.let { " · FY $it" } ?: "")
        PillKind.Person -> "Show " + personPillLabel(scopeOptions, draftPerson)
        else -> {
            val fundName = fundOptions.firstOrNull { it.id == draftFund }?.name
            "Show " + personPillLabel(scopeOptions, draftPerson) +
                " · " + draftBucket.label +
                (fundName?.let { " · $it" } ?: "")
        }
    }
    HfSheet(onDismiss = onDismiss) {
        SheetTitle("Scope")
        Column(
            Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Eyebrow("Person")
            scopeOptions.forEach { option ->
                SheetRow(
                    label = personPillLabel(scopeOptions, option.id),
                    caption = option.caption,
                    selected = option.id == draftPerson,
                    showRadio = true,
                    onClick = { draftPerson = option.id },
                )
            }
            if (kind == PillKind.PersonFy) {
                Spacer(Modifier.height(HfSpace.Md))
                Eyebrow("Financial year")
                fyOptions.forEach { fy ->
                    SheetRow(
                        label = "FY $fy",
                        selected = fy == draftFy,
                        showRadio = true,
                        onClick = { draftFy = fy },
                    )
                }
            }
            if (kind == PillKind.PersonBucket ||
                kind == PillKind.PersonBucketFund
            ) {
                Spacer(Modifier.height(HfSpace.Md))
                Eyebrow("Asset bucket")
                AssetBucket.entries.forEach { option ->
                    SheetRow(
                        label = option.label,
                        selected = option == draftBucket,
                        showRadio = true,
                        onClick = {
                            draftBucket = option
                            if (option != AssetBucket.MutualFunds) {
                                draftFund = null
                            }
                        },
                    )
                }
            }
            if (showFund) {
                Spacer(Modifier.height(HfSpace.Md))
                Eyebrow("Fund")
                HfTextField(
                    value = fundQuery,
                    onValueChange = { fundQuery = it },
                    label = "Search funds",
                )
                SheetRow(
                    label = "All funds",
                    selected = draftFund == null,
                    showRadio = true,
                    onClick = { draftFund = null },
                )
                shownFunds.forEach { fund ->
                    SheetRow(
                        label = fund.name,
                        selected = fund.id == draftFund,
                        showRadio = true,
                        onClick = { draftFund = fund.id },
                    )
                }
                if (shownFunds.isEmpty()) {
                    Text(
                        text = "No funds match this search in this scope.",
                        style = HfTextStyles.BodySmall.copy(color = ink.muted),
                    )
                }
            }
        }
        Spacer(Modifier.height(HfSpace.Md))
        // Sticky primary naming the result (§13.4).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(HfShape.SmallRadius))
                .background(ink.accentFill)
                .clickable(role = Role.Button) {
                    onApply(draftPerson, draftBucket, draftFund, draftFy)
                }
                .semantics(mergeDescendants = true) {
                    contentDescription = primaryLabel
                }
                .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = primaryLabel,
                style = HfTextStyles.CardTitle.copy(color = ink.onAccentFill),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LeftRail(
    destination: Destination,
    selectedTab: Destination,
    onDestination: (Destination) -> Unit,
    badges: Map<Destination, Int>,
    labelled: Boolean,
    onSearch: () -> Unit,
    onShortcuts: () -> Unit = {},
    onAdd: () -> Unit = {},
) {
    val p = LocalPassbook.current
    Row(Modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(if (labelled) PassbookScale.RailWidthXl else PassbookScale.RailWidthMd)
                .fillMaxHeight()
                .background(p.rail)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = PassbookScale.HeaderHeight)
                    .padding(horizontal = HfSpace.Md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DoubleArchMark(modifier = Modifier.size(30.dp))
                if (labelled) {
                    Spacer(Modifier.width(HfSpace.Sm))
                    Column {
                        Text(
                            text = "Homefolio",
                            style = HfTextStyles.SectionTitle.copy(color = p.ink),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Eyebrow("Household ledger")
                    }
                }
            }
            Hairline()
            var lastGroup: String? = null
            Destination.entries.forEachIndexed { index, dest ->
                if (labelled && dest.group != lastGroup) {
                    lastGroup = dest.group
                    Eyebrow(
                        dest.group,
                        modifier = Modifier.padding(
                            start = HfSpace.Lg,
                            top = HfSpace.Lg,
                            bottom = HfSpace.Xs,
                        ),
                    )
                }
                val selected = dest == destination ||
                    (destination in Destination.pushed && dest == selectedTab &&
                        dest in Destination.tabs)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = HfShape.MinTouchTarget)
                        .background(
                            androidx.compose.ui.graphics.Color.Transparent,
                        )
                        .selectable(selected = selected, role = Role.Tab) {
                            onDestination(dest)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = dest.label +
                                (badges[dest]?.takeIf { it > 0 }
                                    ?.let { ", $it items need attention" } ?: "")
                        }
                        .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(28.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(p.indicator),
                        )
                        Spacer(Modifier.width(HfSpace.Sm))
                    }
                    if (labelled) {
                        Text(
                            text = "%02d".format(index + 1),
                            style = HfTextStyles.MonoCaption.copy(color = p.inkMuted),
                        )
                        Spacer(Modifier.width(HfSpace.Sm))
                        Text(
                            text = dest.label,
                            modifier = Modifier.weight(1f),
                            style = HfTextStyles.BodySmall.copy(
                                color = if (selected) p.ink else p.inkMuted,
                                fontWeight = if (selected) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                            ),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Box {
                                HfIcon(
                                    icon = dest.icon,
                                    contentDescription = null,
                                    tint = if (selected) p.accent else p.inkMuted,
                                )
                                val badge = badges[dest] ?: 0
                                if (badge > 0) {
                                    Box(Modifier.align(Alignment.TopEnd)) {
                                        NavBadge(count = badge)
                                    }
                                }
                            }
                        }
                    }
                    if (labelled) {
                        val badge = badges[dest] ?: 0
                        if (badge > 0) {
                            Text(
                                text = if (badge > 99) "99+" else badge.toString(),
                                style = HfTextStyles.MonoCaption.copy(color = p.warning),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(HfSpace.Lg))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clickable(role = Role.Button) { onAdd() }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Add"
                    }
                    .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HfIcon(
                    icon = HfIcons.add,
                    contentDescription = null,
                    tint = p.accent,
                )
                if (labelled) {
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = "Add",
                        style = HfTextStyles.BodySmall.copy(
                            color = p.accent,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(HfSpace.Xxl))
            if (labelled) {
                Column(Modifier.padding(HfSpace.Lg)) {
                    QuietAction(
                        text = "Quick jump ⌘K",
                        icon = HfIcons.search,
                        onClick = onSearch,
                    )
                    QuietAction(
                        text = "Keyboard shortcuts ?",
                        contentDescription = "Keyboard shortcuts",
                        onClick = onShortcuts,
                    )
                    Text(
                        text = "Saved locally",
                        style = HfTextStyles.MonoCaption.copy(color = p.inkMuted),
                    )
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(p.rule))
    }
}

private data class PaletteEntry(
    val section: String,
    val label: String,
    val detail: String,
    val keywords: String = "",
    val shortcut: String? = null,
    val current: Boolean = false,
    val action: () -> Unit,
)

/**
 * Command palette (inventory D §7.2): Navigate with g-chord hints,
 * Actions, Appearance (System/Light/Dark), PAN scopes, and while searching
 * deeper links and holdings. Matching is every-query-word over
 * label+detail+section+keywords, exact-label matches first.
 * Catalog (remote instrument) search is not ported: it needs the
 * catalog feed consent surface, flagged rather than faked.
 * ↑/↓/Enter operate the list; the query field is autofocused.
 */
@Composable
private fun CommandPalette(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    scopeOptions: List<ScopeOption>,
    onScope: (String) -> Unit,
    amountsHidden: Boolean,
    onTogglePrivacy: () -> Unit,
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    look: ThemeLook,
    onLook: (ThemeLook) -> Unit,
    holdings: List<PaletteHolding>,
    onHolding: (String) -> Unit,
    isSample: Boolean,
    onSyncFeeds: (() -> Unit)?,
    onShortcuts: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val queryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { queryFocus.requestFocus() } }

    val searching = query.isNotBlank()
    val entries = remember(
        query, destination, scopeOptions, amountsHidden, themeMode,
        look, holdings, isSample, onSyncFeeds,
    ) {
        val all = mutableListOf<PaletteEntry>()
        val chords = mapOf(
            Destination.Summary to "g o",
            Destination.Holdings to "g h",
            Destination.Quality to "g d",
            Destination.LookThrough to "g l",
            Destination.Inbox to "g i",
            Destination.Reconcile to "g r",
            Destination.Tax to "g t",
            Destination.Settings to "g s",
        )
        Destination.entries.forEach { dest ->
            all += PaletteEntry(
                section = "Navigate",
                label = dest.label,
                detail = dest.group,
                shortcut = chords[dest],
                current = dest == destination,
                action = { onDestination(dest) },
            )
        }
        all += PaletteEntry(
            section = "Actions",
            label = "Add manual transaction or asset",
            detail = "Holdings",
            keywords = "manual add buy holding asset",
            action = { onDestination(Destination.Holdings) },
        )
        if (!isSample && onSyncFeeds != null) {
            all += PaletteEntry(
                section = "Actions",
                label = "Sync feeds",
                detail = "Prices",
                keywords = "refresh prices nav update feeds",
                action = onSyncFeeds,
            )
        }
        all += PaletteEntry(
            section = "Actions",
            label = if (amountsHidden) {
                "Disable privacy masking"
            } else {
                "Enable privacy masking"
            },
            detail = "Action",
            keywords = "privacy mask hide amounts",
            shortcut = "P",
            action = onTogglePrivacy,
        )
        all += PaletteEntry(
            section = "Actions",
            label = "Keyboard shortcuts",
            detail = "Action",
            keywords = "keys help chord",
            shortcut = "?",
            action = onShortcuts,
        )
        // Appearance is System / Light / Dark only (SPEC-FIXES
        // §13.2): no look picker on any UI surface. Graphite /
        // High-contrast code paths stay harmless and unreachable.
        ThemeMode.entries.forEach { mode ->
            all += PaletteEntry(
                section = "Appearance",
                label = "Appearance: ${mode.label}",
                detail = "System, light or dark",
                keywords = "theme mode light dark system",
                current = mode == themeMode,
                action = { onThemeMode(mode) },
            )
        }
        scopeOptions.forEach { option ->
            all += PaletteEntry(
                section = "Switch PAN scope",
                label = if (option.name == "Family") {
                    "Family (All PANs)"
                } else {
                    option.name
                },
                detail = option.maskedPan ?: "PAN scope",
                keywords = "pan scope family person owner",
                action = { onScope(option.id) },
            )
        }
        if (searching) {
            val deeper = listOf(
                Triple(
                    "Import a statement", Destination.Inbox,
                    "upload cas pdf csv excel broker",
                ),
                Triple(
                    "To review", Destination.Inbox,
                    "review needs attention import preview",
                ),
                Triple(
                    "Import history", Destination.Inbox,
                    "imports past uploads undo",
                ),
                Triple(
                    "Settings: General", Destination.Settings,
                    "general preferences appearance",
                ),
                Triple(
                    "Settings: Family & PANs", Destination.Settings,
                    "family pan people accounts owner",
                ),
                Triple(
                    "Settings: Sync & Backups", Destination.Settings,
                    "backup sync export restore feeds",
                ),
                Triple(
                    "Settings: Security & Secrets", Destination.Settings,
                    "security lock password secrets privacy",
                ),
            )
            deeper.forEach { (label, dest, keywords) ->
                all += PaletteEntry(
                    section = "Go to",
                    label = label,
                    detail = dest.label,
                    keywords = keywords,
                    action = { onDestination(dest) },
                )
            }
            holdings.forEach { holding ->
                all += PaletteEntry(
                    section = "Holdings",
                    label = holding.label,
                    detail = holding.detail,
                    keywords = holding.keywords,
                    action = { onHolding(holding.id) },
                )
            }
        }
        val words = query.trim().lowercase()
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        val matched = if (words.isEmpty()) {
            all
        } else {
            all.filter { entry ->
                val haystack = (
                    entry.label + " " + entry.detail + " " +
                        entry.section + " " + entry.keywords
                    ).lowercase()
                words.all { it in haystack }
            }
        }
        val exactFirst = matched.sortedByDescending {
            it.label.equals(query.trim(), ignoreCase = true)
        }
        // Keep the dialog bounded; holdings beyond the cap are
        // reachable by narrowing the query.
        exactFirst.take(60)
    }
    LaunchedEffect(query) { selectedIndex = 0 }

    HfDialog(
        onDismissRequest = onDismiss,
        title = "Quick jump",
        confirmText = null,
        dismissText = "Close",
    ) {
        Column(
            Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    return@onPreviewKeyEvent false
                }
                if ((event.isCtrlPressed || event.isMetaPressed) &&
                    event.key == Key.K
                ) {
                    onDismiss()
                    return@onPreviewKeyEvent true
                }
                when (event.key) {
                    Key.DirectionDown -> {
                        if (entries.isNotEmpty()) {
                            selectedIndex =
                                (selectedIndex + 1) % entries.size
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        if (entries.isNotEmpty()) {
                            selectedIndex =
                                (selectedIndex - 1 + entries.size) %
                                    entries.size
                        }
                        true
                    }
                    Key.Enter, Key.NumPadEnter -> {
                        entries.getOrNull(selectedIndex)?.let {
                            it.action()
                            true
                        } ?: false
                    }
                    else -> false
                }
            },
        ) {
            HfTextField(
                value = query,
                onValueChange = { query = it },
                label = "Jump to a screen, holding, PAN scope, or action…",
                modifier = Modifier.fillMaxWidth().focusRequester(queryFocus),
            )
            Spacer(Modifier.height(HfSpace.Md))
            if (entries.isEmpty()) {
                Text(
                    text = "Nothing matches. Try a screen, a holding " +
                        "name, or an action like privacy.",
                    style = HfTextStyles.BodySmall.copy(
                        color = LocalPassbook.current.inkMuted,
                    ),
                )
            }
            var lastSection: String? = null
            entries.forEachIndexed { index, entry ->
                if (entry.section != lastSection) {
                    lastSection = entry.section
                    Eyebrow(
                        entry.section,
                        modifier = Modifier.padding(
                            top = HfSpace.Sm,
                            bottom = HfSpace.Xs,
                        ),
                    )
                }
                PaletteRow(
                    label = entry.label,
                    detail = entry.detail,
                    shortcut = entry.shortcut,
                    current = entry.current,
                    highlighted = index == selectedIndex,
                    onClick = entry.action,
                )
            }
        }
    }
}

@Composable
private fun PaletteRow(
    label: String,
    detail: String,
    shortcut: String? = null,
    current: Boolean = false,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPassbook.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .background(
                when {
                    highlighted -> p.surfaceHover
                    current -> p.accentSoft
                    else -> androidx.compose.ui.graphics.Color.Transparent
                },
            )
            .clickable(role = Role.Button) { onClick() }
            .semantics {
                contentDescription = label +
                    if (current) ", currently active" else ""
                selected = current
            }
            .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = HfTextStyles.Body.copy(
                color = p.ink,
                fontWeight = if (current) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                },
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (shortcut != null) {
            Text(
                text = shortcut,
                style = HfTextStyles.MonoCaption.copy(color = p.inkMuted),
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(HfSpace.Md))
        }
        Text(
            text = detail,
            style = HfTextStyles.Caption.copy(color = p.inkMuted),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The 13 listed global shortcuts (inventory D §9.1), web order. */
@Composable
private fun ShortcutsDialog(onDismiss: () -> Unit) {
    val p = LocalPassbook.current
    val rows = listOf(
        "⌘K / Ctrl+K" to "Quick jump & command palette",
        "P" to "Toggle privacy masking",
        "/" to "Focus the filter in Holdings",
        "?" to "Show or hide keyboard shortcuts",
        "Esc" to "Close the open dialog or drawer",
        "g o" to "Go to Overview",
        "g h" to "Go to Holdings",
        "g d" to "Go to Quality",
        "g t" to "Go to Tax",
        "g i" to "Go to Inbox",
        "g r" to "Go to Reconcile",
        "g l" to "Go to Look-through",
        "g s" to "Go to Settings",
    )
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Keyboard shortcuts",
        confirmText = null,
        dismissText = "Close",
    ) {
        Column(
            Modifier.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.isCtrlPressed || event.isMetaPressed) &&
                    event.key == Key.K
                ) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
        ) {
            rows.forEach { (keys, action) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = HfShape.MinTouchTarget)
                        .padding(vertical = HfSpace.Xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = keys,
                        modifier = Modifier.width(110.dp),
                        style = HfTextStyles.MonoCaption.copy(color = p.ink),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = action,
                        style = HfTextStyles.Body.copy(color = p.ink),
                    )
                }
                Hairline()
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Single-key shortcuts pause while you are typing " +
                    "in a field. In the palette, ↑ and ↓ move and " +
                    "Enter opens.",
                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
            )
        }
    }
}

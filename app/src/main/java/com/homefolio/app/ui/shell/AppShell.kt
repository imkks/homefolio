package com.homefolio.app.ui.shell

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.homefolio.app.ui.theme.LocalPassbook
import com.homefolio.app.ui.theme.PassbookScale
import com.homefolio.app.ui.theme.PassbookTheme
import com.homefolio.app.ui.theme.ThemeLook
import com.homefolio.app.ui.theme.ThemeMode

/**
 * App shell (map §1): 8 destinations in web groups/order, sticky
 * 52px top bar with PAN scope + asset buckets, mobile bottom nav
 * (5 primary + More), tablet/wide left rail, sample strip, privacy
 * and theme controls, command palette entry. Sign-out is a web
 * server concept — the phone equivalent is the app lock, so no
 * sign-out button is faked here.
 */
enum class Destination(
    val label: String,
    val shortLabel: String,
    val group: String,
    val icon: ImageVector,
    val scopeTab: Boolean,
) {
    Summary("Summary", "Summary", "Portfolio", HfIcons.summary, true),
    Holdings("Holdings", "Holdings", "Portfolio", HfIcons.holdings, true),
    Quality("Quality", "Quality", "Portfolio", HfIcons.quality, true),
    LookThrough("Look-through", "Look", "Portfolio", HfIcons.lookThrough, true),
    Inbox("Inbox", "Inbox", "Operations", HfIcons.inbox, false),
    Reconcile("Reconcile", "Reconcile", "Operations", HfIcons.reconcile, true),
    Tax("Tax", "Tax", "Tax & System", HfIcons.tax, true),
    Settings("Settings", "Settings", "Tax & System", HfIcons.settings, false),
    ;

    companion object {
        /** Mobile bottom nav primaries, web order. */
        val primary: List<Destination> =
            listOf(Summary, Holdings, Quality, Tax, Inbox)

        /** Behind More on mobile, web order. */
        val more: List<Destination> =
            listOf(Reconcile, LookThrough, Settings)
    }
}

/** One holding the command palette can jump to (web palette Holdings). */
data class PaletteHolding(
    val id: String,
    val label: String,
    val detail: String,
    val keywords: String = "",
)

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
    content: @Composable () -> Unit,
) {
    val p = LocalPassbook.current
    var paletteOpen by remember { mutableStateOf(false) }
    var shortcutsOpen by remember { mutableStateOf(false) }
    var chordAt by remember { mutableLongStateOf(0L) }
    val shellFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { shellFocus.requestFocus() } }

    // Hardware-keyboard shortcuts (inventory D §9). Ancestor
    // onKeyEvent fires after the focused child, so text fields
    // that consume typing never trigger single-key shortcuts;
    // Ctrl/Cmd+K is not consumed by fields and still toggles.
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
        val shellMaxWidth = maxWidth
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                LeftRail(
                    destination = destination,
                    onDestination = onDestination,
                    badges = badges,
                    labelled = xl,
                    onSearch = { paletteOpen = true },
                    onShortcuts = { shortcutsOpen = true },
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TopBar(
                    destination = destination,
                    scopeOptions = scopeOptions,
                    scopeId = scopeId,
                    onScope = onScope,
                    bucket = bucket,
                    onBucket = onBucket,
                    showBucketInline = shellMaxWidth >= 1024.dp,
                    amountsHidden = amountsHidden,
                    onTogglePrivacy = onTogglePrivacy,
                    themeMode = themeMode,
                    onThemeMode = onThemeMode,
                    look = look,
                    onLook = onLook,
                    updating = updating,
                    showBrand = !wide,
                    showSearchLabel = shellMaxWidth >= 1280.dp,
                    onSearch = { paletteOpen = true },
                )
                if (destination.scopeTab && shellMaxWidth < 1024.dp) {
                    // Bucket strip under the bar (<lg on web).
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(p.surface)
                            .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                    ) {
                        LedgerSegmented(
                            options = AssetBucket.entries.map { it.label },
                            selectedIndex = bucket.ordinal,
                            onSelect = { onBucket(AssetBucket.entries[it]) },
                            modifier = Modifier.fillMaxWidth(),
                            contentDescription = "Asset type",
                        )
                    }
                    Hairline()
                }
                if (isSample) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.highlightSoft)
                            .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Eyebrow("Sample data", color = p.highlight)
                            Text(
                                text = "Made-up numbers. Your ledger is unchanged; " +
                                    "feeds do not run.",
                                style = HfTextStyles.BodySmall.copy(color = p.ink),
                            )
                        }
                        QuietAction(text = "Leave", onClick = onLeaveSample)
                    }
                    Hairline()
                }
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                if (!wide) {
                    BottomNav(
                        destination = destination,
                        onDestination = onDestination,
                        badges = badges,
                        onFirstRunOptions = onFirstRunOptions,
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    destination: Destination,
    scopeOptions: List<ScopeOption>,
    scopeId: String,
    onScope: (String) -> Unit,
    bucket: AssetBucket,
    onBucket: (AssetBucket) -> Unit,
    showBucketInline: Boolean,
    amountsHidden: Boolean,
    onTogglePrivacy: () -> Unit,
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    look: ThemeLook,
    onLook: (ThemeLook) -> Unit,
    updating: Boolean,
    showBrand: Boolean,
    showSearchLabel: Boolean,
    onSearch: () -> Unit,
) {
    val p = LocalPassbook.current
    var scopeMenu by remember { mutableStateOf(false) }
    var themeMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(p.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PassbookScale.HeaderHeight)
                .padding(horizontal = HfSpace.Md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBrand) {
                DoubleArchMark(modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(HfSpace.Sm))
            }
            if (destination.scopeTab) {
                if (showBucketInline) {
                    Eyebrow("Scope")
                    Spacer(Modifier.width(HfSpace.Sm))
                }
                // Weight without fill: a long "Name · masked PAN"
                // label ellipsises instead of pushing the search/
                // privacy/theme icons off a phone-width bar.
                Box(Modifier.weight(1f, fill = false)) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clip(RoundedCornerShape(HfShape.SmallRadius))
                                .clickable(role = Role.Button) { scopeMenu = true }
                                .semantics {
                                    contentDescription = "PAN scope, " +
                                        scopeDisplayName(scopeOptions, scopeId) +
                                        ". Change scope."
                                }
                                .padding(end = HfSpace.Sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = scopeDisplayName(scopeOptions, scopeId),
                                style = HfTextStyles.Body.copy(
                                    color = p.ink,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(HfSpace.Xs))
                            HfIcon(
                                icon = HfIcons.chevronDown,
                                contentDescription = null,
                                tint = p.inkMuted,
                            )
                        }
                        // Plain/underlined select appearance (web PAN scope).
                        Box(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(p.ruleStrong),
                        )
                        DropdownMenu(
                            expanded = scopeMenu,
                            onDismissRequest = { scopeMenu = false },
                        ) {
                            scopeOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = com.homefolio.app
                                                    .feature.scope
                                                    .ScopeSelection
                                                    .label(option) +
                                                    if (option.id == scopeId) {
                                                        "  ✓"
                                                    } else {
                                                        ""
                                                    },
                                                style = HfTextStyles.Body.copy(
                                                    color = p.ink,
                                                    fontWeight = if (
                                                        option.id == scopeId
                                                    ) {
                                                        FontWeight.SemiBold
                                                    } else {
                                                        FontWeight.Normal
                                                    },
                                                ),
                                            )
                                        }
                                    },
                                    onClick = {
                                        scopeMenu = false
                                        onScope(option.id)
                                    },
                                )
                            }
                        }
                    }
                if (showBucketInline) {
                    Spacer(Modifier.width(HfSpace.Lg))
                    LedgerSegmented(
                        options = AssetBucket.entries.map { it.label },
                        selectedIndex = bucket.ordinal,
                        onSelect = { onBucket(AssetBucket.entries[it]) },
                        contentDescription = "Asset type",
                    )
                }
            } else {
                Text(
                    text = destination.label,
                    style = HfTextStyles.BodySmall.copy(
                        color = p.ink,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(HfSpace.Sm))
                Text(
                    text = "· Household-wide",
                    style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.weight(1f))
            if (updating) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(HfShape.SmallRadius))
                        .background(p.accentSoft)
                        .padding(horizontal = HfSpace.Sm, vertical = HfSpace.Xs)
                        .semantics { contentDescription = "Updating" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = p.accent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(HfSpace.Xs))
                    Text(
                        text = "Updating…",
                        style = HfTextStyles.Caption.copy(color = p.accent),
                    )
                }
                Spacer(Modifier.width(HfSpace.Sm))
            }
            if (showSearchLabel) {
                QuietAction(
                    text = "Search… ⌘K",
                    icon = HfIcons.search,
                    contentDescription = "Search, quick jump",
                    onClick = onSearch,
                )
            } else {
                ShellIconButton(
                    icon = HfIcons.search,
                    description = "Search",
                    onClick = onSearch,
                )
            }
            ShellIconButton(
                icon = if (amountsHidden) HfIcons.eyeOff else HfIcons.eye,
                description = if (amountsHidden) {
                    "Privacy masked. Show amounts."
                } else {
                    "Privacy. Hide amounts."
                },
                selected = amountsHidden,
                onClick = onTogglePrivacy,
            )
            Box {
                ShellIconButton(
                    icon = HfIcons.theme,
                    description = "Theme, ${look.label}, ${themeMode.label}",
                    onClick = { themeMenu = true },
                )
                DropdownMenu(
                    expanded = themeMenu,
                    onDismissRequest = { themeMenu = false },
                ) {
                    Eyebrow(
                        "Look",
                        modifier = Modifier.padding(
                            horizontal = HfSpace.Lg,
                            vertical = HfSpace.Sm,
                        ),
                    )
                    ThemeLook.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    LookSwatch(option, dark = p.dark)
                                    Spacer(Modifier.width(HfSpace.Md))
                                    Column {
                                        Text(
                                            text = option.label +
                                                if (option == look) "  ✓" else "",
                                            style = HfTextStyles.Body.copy(
                                                color = if (option == look) {
                                                    p.accent
                                                } else {
                                                    p.ink
                                                },
                                                fontWeight = if (option == look) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            ),
                                        )
                                        Text(
                                            text = option.description,
                                            style = HfTextStyles.Caption.copy(
                                                color = p.inkMuted,
                                            ),
                                        )
                                    }
                                }
                            },
                            onClick = {
                                themeMenu = false
                                onLook(option)
                            },
                        )
                    }
                    Hairline()
                    Eyebrow(
                        "Light or dark",
                        modifier = Modifier.padding(
                            horizontal = HfSpace.Lg,
                            vertical = HfSpace.Sm,
                        ),
                    )
                    ThemeMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = mode.label +
                                        if (mode == themeMode) "  ✓" else "",
                                    style = HfTextStyles.Body.copy(
                                        color = if (mode == themeMode) p.accent else p.ink,
                                        fontWeight = if (mode == themeMode) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    ),
                                )
                            },
                            onClick = {
                                themeMenu = false
                                onThemeMode(mode)
                            },
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.ruleStrong))
        if (updating) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.indicator))
        }
    }
}

private fun scopeDisplayName(options: List<ScopeOption>, scopeId: String): String {
    // Web panOptionLabel: "Family (All PANs)" / "Name · masked
    // PAN", so two same-named holders stay tellable apart. A
    // stale scope id says "Selected PAN", never Family.
    val option = options.firstOrNull { it.id == scopeId }
        ?: return "Selected PAN"
    return com.homefolio.app.feature.scope.ScopeSelection.label(option)
}

@Composable
private fun ShellIconButton(
    icon: ImageVector,
    description: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPassbook.current
    Box(
        modifier = Modifier
            .size(HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .background(if (selected) p.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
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
            tint = if (selected) p.accent else p.inkMuted,
        )
    }
}

@Composable
private fun BottomNav(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    badges: Map<Destination, Int>,
    onFirstRunOptions: () -> Unit,
) {
    val p = LocalPassbook.current
    var moreOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(p.surfaceRaised)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.ruleStrong))
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Destination.primary.forEach { dest ->
                BottomNavItem(
                    label = dest.shortLabel,
                    icon = dest.icon,
                    selected = dest == destination,
                    badge = badges[dest] ?: 0,
                    modifier = Modifier.weight(1f),
                    onClick = { onDestination(dest) },
                )
            }
            Box(Modifier.weight(1f)) {
                BottomNavItem(
                    label = "More",
                    icon = HfIcons.more,
                    selected = destination in Destination.more,
                    badge = Destination.more.sumOf { badges[it] ?: 0 },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { moreOpen = true },
                )
                DropdownMenu(
                    expanded = moreOpen,
                    onDismissRequest = { moreOpen = false },
                ) {
                    Destination.more.forEach { dest ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    HfIcon(
                                        icon = dest.icon,
                                        contentDescription = null,
                                        tint = if (dest == destination) {
                                            p.accent
                                        } else {
                                            p.inkMuted
                                        },
                                    )
                                    Spacer(Modifier.width(HfSpace.Md))
                                    Text(
                                        text = dest.label,
                                        style = HfTextStyles.Body.copy(
                                            color = if (dest == destination) {
                                                p.accent
                                            } else {
                                                p.ink
                                            },
                                            fontWeight = if (dest == destination) {
                                                FontWeight.SemiBold
                                            } else {
                                                FontWeight.Normal
                                            },
                                        ),
                                    )
                                    val badge = badges[dest] ?: 0
                                    if (badge > 0) {
                                        Spacer(Modifier.width(HfSpace.Sm))
                                        NavBadge(count = badge)
                                    }
                                }
                            },
                            onClick = {
                                moreOpen = false
                                onDestination(dest)
                            },
                        )
                    }
                    Hairline()
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "First-run options",
                                style = HfTextStyles.Body.copy(color = p.ink),
                            )
                        },
                        onClick = {
                            moreOpen = false
                            onFirstRunOptions()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badge: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPassbook.current
    val tint = if (selected) p.accent else p.inkMuted
    Column(
        modifier = modifier
            .heightIn(min = PassbookScale.BottomNavHeight)
            .selectable(selected = selected, role = Role.Tab) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = label +
                    if (badge > 0) ", $badge items need attention" else ""
            }
            .padding(vertical = HfSpace.Sm, horizontal = HfSpace.Xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            HfIcon(icon = icon, contentDescription = null, tint = tint)
            if (badge > 0) {
                Box(Modifier.align(Alignment.TopEnd)) { NavBadge(count = badge) }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            textAlign = TextAlign.Center,
            softWrap = false,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = HfTextStyles.Caption.copy(
                color = tint,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

@Composable
private fun NavBadge(count: Int) {
    val p = LocalPassbook.current
    Box(
        modifier = Modifier
            .heightIn(min = 15.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(p.warning)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = HfTextStyles.Eyebrow.copy(color = p.warningInk),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun LeftRail(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    badges: Map<Destination, Int>,
    labelled: Boolean,
    onSearch: () -> Unit,
    onShortcuts: () -> Unit = {},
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
                        Eyebrow("Wealth passbook")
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
                val selected = dest == destination
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = HfShape.MinTouchTarget)
                        .background(
                            if (selected) p.accentSoft
                            else androidx.compose.ui.graphics.Color.Transparent,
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
                                .width(2.dp)
                                .height(28.dp)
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

/** Miniature look preview: surface, ink and accent/chart swatches. */
@Composable
private fun LookSwatch(look: ThemeLook, dark: Boolean) {
    val palette = look.palette(dark)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(look.tokens.radiusBox))
            .background(palette.surface)
            .border(1.dp, palette.ruleStrong, RoundedCornerShape(look.tokens.radiusBox))
            .padding(HfSpace.Xs),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(10.dp).background(palette.ink))
        Box(Modifier.size(10.dp).background(palette.accent))
        Box(Modifier.size(10.dp).background(palette.chartMain))
        Box(Modifier.size(10.dp).background(palette.chartCompare))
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
 * Actions, Theme (looks + modes), PAN scopes, and while searching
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
        ThemeLook.entries.forEach { option ->
            all += PaletteEntry(
                section = "Theme",
                label = option.label,
                detail = if (option == look) {
                    "Currently active"
                } else {
                    option.description
                },
                keywords = "theme look appearance ${option.webId}",
                current = option == look,
                action = { onLook(option) },
            )
        }
        ThemeMode.entries.forEach { mode ->
            all += PaletteEntry(
                section = "Theme",
                label = "Light or dark: ${mode.label}",
                detail = "Theme",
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
        "g o" to "Go to Summary",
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

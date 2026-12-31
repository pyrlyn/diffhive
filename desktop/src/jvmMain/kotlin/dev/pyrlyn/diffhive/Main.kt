package dev.pyrlyn.diffhive

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.awt.GraphicsEnvironment
import kotlin.system.exitProcess

@OptIn(ExperimentalTextApi::class)
private fun uiFont(host: DesktopHost): FontFamily {
    val names = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toList() }
        .getOrDefault(emptyList())
    return preferredUiFont(host, names)?.let { FontFamily(it) } ?: FontFamily.Default
}

private fun platformTypography(font: FontFamily): Typography {
    val t = Typography()
    return t.copy(
        displayLarge = t.displayLarge.copy(fontFamily = font),
        displayMedium = t.displayMedium.copy(fontFamily = font),
        displaySmall = t.displaySmall.copy(fontFamily = font),
        headlineLarge = t.headlineLarge.copy(fontFamily = font),
        headlineMedium = t.headlineMedium.copy(fontFamily = font),
        headlineSmall = t.headlineSmall.copy(fontFamily = font),
        titleLarge = t.titleLarge.copy(fontFamily = font),
        titleMedium = t.titleMedium.copy(fontFamily = font),
        titleSmall = t.titleSmall.copy(fontFamily = font),
        bodyLarge = t.bodyLarge.copy(fontFamily = font),
        bodyMedium = t.bodyMedium.copy(fontFamily = font),
        bodySmall = t.bodySmall.copy(fontFamily = font),
        labelLarge = t.labelLarge.copy(fontFamily = font),
        labelMedium = t.labelMedium.copy(fontFamily = font),
        labelSmall = t.labelSmall.copy(fontFamily = font),
    )
}

fun main(args: Array<String>) {
    if ("--inbox-smoke" in args) exitProcess(runInboxSmoke(GitHubSettings.read(System.getenv()), ::println))
    runWindow(smoke = "--window-smoke" in args)
}

private fun runWindow(smoke: Boolean) = application {
    val app = remember { DiffhiveApp(smoke) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Diffhive — Code review (offline preview)",
        state = rememberWindowState(width = 1240.dp, height = 820.dp),
        // Real system window decorations: no duplicate fake caption buttons.
        onPreviewKeyEvent = app::handleShortcut,
    ) {
        val awtWindow = window
        app.ThemedWorkbench()
        if (app.smoke) LaunchedEffect(Unit) {
            withTimeout(10_000) { while (!awtWindow.isShowing) delay(50) }
            println("DIFFHIVE_FIXTURE_WINDOW_SHOWING")
            exitApplication()
        }
    }
}

/** Window content and keyboard command routing, shared by the real window and UI tests. */
internal class DiffhiveApp(
    internal val smoke: Boolean,
    private val host: DesktopHost = DesktopHost.fromOsName(System.getProperty("os.name", "")),
) {
    val tokens = WorkspaceStyle.forHost(host)
    val platformFont = uiFont(host)
    val initial = run {
        if (smoke) Result.success(ReviewViewPreferences())
        else runCatching { LocalPreferences.read() }
    }
    var state by mutableStateOf(
        demoWorkspace().restoreViewPreferences(initial.getOrDefault(ReviewViewPreferences())),
    )
    var preferencesError by mutableStateOf(initial.isFailure)
    var settings by mutableStateOf(false)
    private var searchFocused by mutableStateOf(false)

    private fun update(next: Workspace) {
        val changed = state.viewPreferences != next.viewPreferences
        state = next
        if (!smoke && changed) preferencesError = runCatching { LocalPreferences.write(next.viewPreferences) }.isFailure
    }

    fun handleShortcut(event: KeyEvent): Boolean {
        val commandPressed = event.isCtrlPressed || event.isMetaPressed
        if (event.type != KeyEventType.KeyDown || !commandPressed) return false
        if (searchFocused && editsSearchText(event)) return false
        return when (event.key) {
            Key.J -> { update(state.moveReader(ReaderMove.NEXT_REVIEW)); true }
            Key.K -> { update(state.moveReader(ReaderMove.PREVIOUS_REVIEW)); true }
            Key.DirectionRight -> { update(state.moveReader(ReaderMove.NEXT_FILE)); true }
            Key.DirectionLeft -> { update(state.moveReader(ReaderMove.PREVIOUS_FILE)); true }
            Key.I -> { update(state.toggleBoard()); true }
            else -> false
        }
    }

    /**
     * Ctrl/Command combinations that belong to the focused search field: on macOS Command+Left/Right
     * move to the line start/end and Control+K deletes to the line end; on Windows and Linux
     * Ctrl+Left/Right move by word. Every other shortcut keeps working while the query is edited.
     */
    private fun editsSearchText(event: KeyEvent): Boolean = when (event.key) {
        Key.DirectionLeft, Key.DirectionRight -> true
        Key.K -> host == DesktopHost.MACOS && event.isCtrlPressed
        else -> false
    }

    @Composable
    fun ThemedWorkbench() {
        CompositionLocalProvider(LocalStyle provides tokens, LocalHost provides host) {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = tokens.accent.color, onPrimary = Color.White,
                    surface = tokens.panel.color, onSurface = tokens.text.color,
                    background = tokens.canvas.color, onBackground = tokens.text.color,
                    outline = tokens.border.color, onSurfaceVariant = tokens.muted.color,
                ),
                typography = platformTypography(platformFont),
                shapes = Shapes(small = RoundedCornerShape(tokens.corner.dp / 2),
                    medium = RoundedCornerShape(tokens.corner.dp)),
            ) {
                ProvideTextStyle(LocalTextStyle.current.copy(fontFamily = platformFont)) {
                    Workbench(
                        state, ::update, settings, { settings = it }, preferencesError,
                        onSearchFocusChanged = { searchFocused = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val s = workspaceStyle
    Surface(modifier, shape = RoundedCornerShape(s.corner.dp), color = s.panel.color,
        border = androidx.compose.foundation.BorderStroke(1.dp, s.border.color), content = content)
}

@Composable
private fun Workbench(
    state: Workspace,
    update: (Workspace) -> Unit,
    settings: Boolean,
    setSettings: (Boolean) -> Unit,
    preferencesError: Boolean,
    onSearchFocusChanged: (Boolean) -> Unit,
) {
    val s = workspaceStyle
    BoxWithConstraints(Modifier.fillMaxSize().background(s.canvas.color).padding(s.edge.dp)) {
        val layout = WorkbenchLayout.forWidth(maxWidth.value.toInt() + 2 * s.edge)
        val boardFits = maxHeight >= 565.dp
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(s.gap.dp)) {
            if (layout == WorkbenchLayout.FULL) Panel(Modifier.width(155.dp).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().background(s.rail.color).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Diffhive", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = s.text.color)
                    Text("Code review", fontSize = 12.sp, color = s.muted.color)
                    Spacer(Modifier.height(8.dp))
                    SharedChoice("Reviews", !settings, { setSettings(false) }, Modifier.fillMaxWidth(), ChoiceSurface.NAVIGATION)
                    SharedChoice("Settings", settings, { setSettings(true) }, Modifier.fillMaxWidth(), ChoiceSurface.NAVIGATION)
                    Spacer(Modifier.weight(1f))
                    Text("Offline preview", fontWeight = FontWeight.Medium, color = s.muted.color, fontSize = 11.sp)
                    Text("Synthetic fixtures", color = s.muted.color, fontSize = 11.sp)
                    Text("Not connected", color = s.muted.color, fontSize = 11.sp)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(s.gap.dp)) {
                if (layout != WorkbenchLayout.FULL) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Diffhive", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = s.text.color)
                    Spacer(Modifier.weight(1f))
                    SharedChoice("Reviews", !settings, { setSettings(false) }, surface = ChoiceSurface.NAVIGATION)
                    SharedChoice("Settings", settings, { setSettings(true) }, surface = ChoiceSurface.NAVIGATION)
                }
                if (settings) SettingsPanel(state, update, Modifier.weight(1f).fillMaxWidth())
                else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Reviews", fontWeight = FontWeight.Bold, fontSize = 23.sp, color = s.text.color)
                        Spacer(Modifier.weight(1f))
                        if (layout != WorkbenchLayout.FOCUSED) {
                            SharedAction("New review", {}, enabled = false, tone = ActionTone.PRIMARY)
                            SharedAction("Fetch", {}, enabled = false)
                        }
                        SharedAction(if (state.boardVisible) "Hide board" else "Show board", { update(state.toggleBoard()) })
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SharedSearch(
                            state.query, { update(state.changeQuery(it)) }, Modifier.width(210.dp),
                            onFocusChanged = onSearchFocusChanged,
                        )
                        SharedSegments(InboxFilter.entries, state.filter, ::filterLabel, { update(state.changeFilter(it)) })
                    }
                    if (state.boardVisible && boardFits) ReviewBoard(state, update)
                    else if (state.boardVisible) Text("Board temporarily hidden at this window height", color = s.muted.color, fontSize = 11.sp)
                    Reader(state, update, Modifier.weight(1f).fillMaxWidth(), layout)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (preferencesError) "Preferences unavailable · session only" else "Local fixture · no remote writes",
                        color = s.muted.color, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    if (layout != WorkbenchLayout.FOCUSED) Text("Ctrl/⌘ J,K reviews · ←,→ files · I board", color = s.muted.color, fontSize = 11.sp)
                }
            }
        }
    }
}

private fun filterLabel(filter: InboxFilter): String = when (filter) {
    InboxFilter.ALL -> "All"
    InboxFilter.PASSING -> "Passing"
    InboxFilter.ATTENTION -> "Needs attention"
}

private fun laneLabel(lane: CheckLane): String = when (lane) {
    CheckLane.FAILING -> "Failing checks"
    CheckLane.PENDING -> "Pending checks"
    CheckLane.UNKNOWN -> "Unknown checks"
    CheckLane.PASSING -> "Passing checks"
}

private fun laneColor(lane: CheckLane): Color = when (lane) {
    CheckLane.FAILING -> Color(0xFFFBE6E7)
    CheckLane.PENDING -> Color(0xFFE5EEFF)
    CheckLane.UNKNOWN -> Color(0xFFECEEF0)
    CheckLane.PASSING -> Color(0xFFE4F4E8)
}

@Composable
private fun ReviewBoard(state: Workspace, update: (Workspace) -> Unit) {
    val s = workspaceStyle
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Review board", fontWeight = FontWeight.SemiBold, color = s.text.color, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                Text("${state.visible.size} items · CI evidence", color = s.muted.color, fontSize = 11.sp)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val available = (maxWidth - 18.dp) / 4
                val laneWidth = if (available < 160.dp) 160.dp else available
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.boardLanes.forEach { lane ->
                        Panel(Modifier.width(laneWidth).height(123.dp)) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("${laneLabel(lane.lane)} · ${lane.items.size}",
                                    Modifier.fillMaxWidth().background(laneColor(lane.lane)).padding(7.dp),
                                    fontWeight = FontWeight.SemiBold, fontSize = 11.sp, color = s.text.color)
                                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    if (lane.items.isEmpty()) Text("No items", color = s.muted.color, fontSize = 11.sp)
                                    lane.items.forEach { item ->
                                        SharedChoice("#${item.key.number} ${item.title}", item.key == state.selected,
                                            { update(state.select(item.key)) }, Modifier.fillMaxWidth(), ChoiceSurface.CARD,
                                            detail = item.key.repo)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun tabLabel(tab: ReaderTab, item: ReviewItem): String = when (tab) {
    ReaderTab.REVIEW -> "Review"
    ReaderTab.FILES -> "Files (${item.files.size})"
    ReaderTab.CHECKS -> "Checks"
    ReaderTab.DISCUSSION -> "Discussion (${item.notes.size})"
}

@Composable
private fun Reader(state: Workspace, update: (Workspace) -> Unit, modifier: Modifier, layout: WorkbenchLayout) {
    val s = workspaceStyle
    Panel(modifier) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val item = state.active
            if (item == null) {
                Text("No matching reviews", color = s.muted.color, fontSize = 15.sp)
                SharedAction("Clear filters", { update(state.changeQuery("").changeFilter(InboxFilter.ALL)) })
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("#${item.key.number} ${item.title}", Modifier.weight(1f), color = s.text.color,
                        fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                    SharedStatus(item.checks)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${item.key.owner}/${item.key.repo} · ${item.author} · ${item.files.size} files",
                        Modifier.weight(1f), color = s.muted.color, fontSize = 12.sp)
                    SharedAction("Previous", { update(state.moveReader(ReaderMove.PREVIOUS_REVIEW)) },
                        enabled = state.visible.indexOf(item) > 0)
                    Spacer(Modifier.width(5.dp))
                    SharedAction("Next", { update(state.moveReader(ReaderMove.NEXT_REVIEW)) },
                        enabled = state.visible.indexOf(item) < state.visible.lastIndex)
                }
                Text(item.summary, color = s.muted.color, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        ReaderTab.entries.forEach { tab ->
                            SharedChoice(tabLabel(tab, item), state.readerTab == tab, { update(state.changeReaderTab(tab)) },
                                surface = ChoiceSurface.TAB)
                        }
                    }
                    SharedAction("Request changes", {}, enabled = false)
                    SharedAction("Approve", {}, enabled = false, tone = ActionTone.PRIMARY)
                }
                HorizontalDivider(color = s.border.color)
                when (state.readerTab) {
                    ReaderTab.REVIEW, ReaderTab.FILES -> {
                        if (layout != WorkbenchLayout.FULL) FileChips(state, update)
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (layout == WorkbenchLayout.FULL) Outline(state, update, Modifier.width(185.dp).fillMaxHeight())
                            DiffEvidence(state, Modifier.weight(1f).fillMaxHeight())
                            if (layout == WorkbenchLayout.FULL && state.readerTab == ReaderTab.REVIEW)
                                Discussion(state, update, Modifier.width(235.dp).fillMaxHeight())
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            SharedAction("Previous file", { update(state.moveReader(ReaderMove.PREVIOUS_FILE)) }, enabled = state.fileIndex > 0)
                            SharedAction("Next file", { update(state.moveReader(ReaderMove.NEXT_FILE)) }, enabled = state.fileIndex < item.files.lastIndex)
                            Spacer(Modifier.weight(1f))
                            SharedAction(if (state.isViewed) "Viewed ✓" else "Mark viewed", { update(state.toggleViewed()) },
                                enabled = state.activeFile != null)
                        }
                    }
                    ReaderTab.CHECKS -> CheckEvidence(item, Modifier.weight(1f).fillMaxWidth())
                    ReaderTab.DISCUSSION -> Discussion(state, update, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun FileChips(state: Workspace, update: (Workspace) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        state.active?.files?.forEachIndexed { index, file ->
            SharedChoice(file.path.substringAfterLast('/'), state.fileIndex == index,
                { update(state.selectFile(index)) }, surface = ChoiceSurface.CARD)
        }
    }
}

@Composable
private fun Outline(state: Workspace, update: (Workspace) -> Unit, modifier: Modifier) {
    val s = workspaceStyle
    Panel(modifier) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Outline", fontWeight = FontWeight.SemiBold, color = s.text.color)
            Text("Files (${state.active?.files?.size ?: 0})", color = s.muted.color, fontSize = 12.sp)
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val files = state.active?.files.orEmpty()
                itemsIndexed(files) { index, file ->
                    val reviewed = state.active?.let { RevisionKey(it.key, it.revision, file.path) in state.viewed } == true
                    SharedChoice((if (reviewed) "✓ " else "") + file.path.substringAfterLast('/'),
                        state.fileIndex == index, { update(state.selectFile(index)) }, Modifier.fillMaxWidth(),
                        ChoiceSurface.CARD, detail = file.path)
                }
            }
        }
    }
}

@Composable
private fun DiffEvidence(state: Workspace, modifier: Modifier) {
    val s = workspaceStyle
    val file = state.activeFile
    val notes = state.active?.notes.orEmpty().filter { it.filePath == file?.path }
    Panel(modifier) {
        Column(Modifier.fillMaxSize()) {
            Text(file?.path ?: "No file selected", Modifier.fillMaxWidth().background(s.rail.color).padding(9.dp),
                color = s.text.color, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Text("Synthetic diff · display rows, not provider line anchors", Modifier.padding(6.dp), color = s.muted.color, fontSize = 10.sp)
            if (file != null) SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().background(s.panel.color)) {
                    itemsIndexed(file.lines) { index, line ->
                        val (prefix, color) = when (line.kind) {
                            DiffKind.CONTEXT -> " " to s.panel.color
                            DiffKind.ADDED -> "+" to Color(0xFFE6F5EB)
                            DiffKind.REMOVED -> "−" to Color(0xFFFBE8E7)
                        }
                        Row(Modifier.fillMaxWidth().background(color).padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text((index + 1).toString(), Modifier.width(27.dp), color = s.muted.color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            Text(prefix, color = s.text.color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            Text(line.text, Modifier.weight(1f), color = s.text.color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                        notes.filter { it.rowIndex == index + 1 }.forEach { note ->
                            Column(Modifier.fillMaxWidth().padding(start = 34.dp, end = 5.dp, top = 4.dp, bottom = 4.dp)
                                .background(s.rail.color, RoundedCornerShape(6.dp)).padding(8.dp)) {
                                Text("${note.author} · fixture note", fontWeight = FontWeight.Medium, fontSize = 11.sp, color = s.text.color)
                                Text(note.body, fontSize = 12.sp, color = s.text.color)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Discussion(state: Workspace, update: (Workspace) -> Unit, modifier: Modifier) {
    val s = workspaceStyle
    val item = state.active
    Panel(modifier) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Discussion", fontWeight = FontWeight.SemiBold, color = s.text.color)
            Text("Synthetic read-only notes", color = s.muted.color, fontSize = 11.sp)
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(item?.notes.orEmpty()) { note ->
                    Text(note.author, fontWeight = FontWeight.Medium, color = s.text.color, fontSize = 12.sp)
                    Text(note.body, color = s.text.color, fontSize = 12.sp)
                    val index = item?.files?.indexOfFirst { it.path == note.filePath } ?: -1
                    SharedAction("Open ${note.filePath.substringAfterLast('/')}", {
                        update(state.selectFile(index).changeReaderTab(ReaderTab.REVIEW))
                    }, enabled = index >= 0)
                    HorizontalDivider(color = s.border.color)
                }
                if (item?.notes.isNullOrEmpty()) this.item { Text("No fixture notes", color = s.muted.color, fontSize = 12.sp) }
            }
            Text("Replies unavailable offline", color = s.muted.color, fontSize = 11.sp)
        }
    }
}

@Composable
private fun CheckEvidence(item: ReviewItem, modifier: Modifier) {
    val s = workspaceStyle
    Panel(modifier) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Checks", color = s.text.color, fontWeight = FontWeight.SemiBold)
            SharedStatus(item.checks)
            Text("Fixture aggregate only. Individual runs, logs and remote checks are not connected.",
                color = s.muted.color, fontSize = 12.sp)
        }
    }
}

private fun fallbackLabel(reason: WindowMaterialReason): String = when (reason) {
    WindowMaterialReason.USER_OPAQUE -> "Opaque selected"
    WindowMaterialReason.USER_REDUCES_TRANSPARENCY -> "App reduce-transparency selected"
    WindowMaterialReason.ACCESSIBILITY_REDUCES_TRANSPARENCY -> "System accessibility requires opaque chrome"
    WindowMaterialReason.ACCESSIBILITY_UNKNOWN -> "Accessibility/backdrop adapter not yet connected"
    WindowMaterialReason.BACKDROP_UNAVAILABLE -> "Host backdrop unavailable"
    WindowMaterialReason.BACKDROP_UNKNOWN -> "Host backdrop support unknown"
    WindowMaterialReason.SYSTEM_OPAQUE -> "System prefers opaque chrome"
    WindowMaterialReason.SYSTEM_UNKNOWN -> "System preference unknown"
    WindowMaterialReason.SYSTEM_TRANSLUCENT -> "System prefers translucent chrome"
    WindowMaterialReason.USER_TRANSLUCENT -> "Translucent selected"
}

private fun materialLabel(mode: WindowMaterialPreference): String = when (mode) {
    WindowMaterialPreference.SYSTEM -> "System"
    WindowMaterialPreference.OPAQUE -> "Opaque"
    WindowMaterialPreference.TRANSLUCENT -> "Translucent"
}

@Composable
private fun SettingsPanel(state: Workspace, update: (Workspace) -> Unit, modifier: Modifier) {
    val s = workspaceStyle
    val pref = state.viewPreferences
    val decision = resolveWindowMaterial(pref.windowMaterial, WindowMaterialCapabilities(), pref.reduceTransparency)
    Panel(modifier) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Settings", color = s.text.color, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text("Window appearance", color = s.text.color, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WindowMaterialPreference.entries.forEach { mode ->
                    SharedChoice(materialLabel(mode), pref.windowMaterial == mode,
                        { update(state.changeWindowMaterial(mode)) }, Modifier.fillMaxWidth(), ChoiceSurface.RADIO)
                }
            }
            SharedCheckbox("Reduce transparency", pref.reduceTransparency, { update(state.changeReducedTransparency(it)) })
            Text("Effective appearance: ${decision.chrome.name.lowercase()}", color = s.text.color, fontWeight = FontWeight.Medium)
            Text(fallbackLabel(decision.reason) + ". Native backdrop capability is not yet connected; preview remains opaque. Reader and code stay solid.",
                color = s.muted.color, fontSize = 12.sp)
            HorizontalDivider(color = s.border.color)
            Text("Review workspace", color = s.text.color, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            SharedCheckbox("Show Kanban board", state.boardVisible, { update(state.toggleBoard()) })
            Text("Board and window appearance choices are stored locally. No system settings are changed.", color = s.muted.color, fontSize = 12.sp)
        }
    }
}

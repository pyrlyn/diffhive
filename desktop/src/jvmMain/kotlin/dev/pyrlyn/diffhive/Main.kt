package dev.pyrlyn.diffhive

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.awt.GraphicsEnvironment

private val LocalStyle = staticCompositionLocalOf { WorkspaceStyle.forHost(DesktopHost.OTHER) }
private val style: WorkspaceStyle @Composable get() = LocalStyle.current
private val Long.color: Color get() = Color(this)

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

fun main(args: Array<String>) = application {
    val smoke = "--window-smoke" in args
    val host = DesktopHost.fromOsName(System.getProperty("os.name", ""))
    val tokens = WorkspaceStyle.forHost(host)
    val platformFont = remember(host) { uiFont(host) }
    var state by remember { mutableStateOf(demoWorkspace()) }
    var focusedQueue by remember { mutableStateOf(false) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Diffhive — offline preview",
        state = rememberWindowState(width = 1220.dp, height = 780.dp),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown || !(event.isCtrlPressed || event.isMetaPressed)) false
            else when (event.key) {
                Key.J -> { state = state.step(Direction.NEXT); true }
                Key.K -> { state = state.step(Direction.PREVIOUS); true }
                Key.I -> { focusedQueue = !focusedQueue; true }
                else -> false
            }
        },
    ) {
        val awtWindow = window
        CompositionLocalProvider(LocalStyle provides tokens) {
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
                    Workbench(state, { state = it }, focusedQueue, { focusedQueue = it })
                }
            }
        }
        if (smoke) LaunchedEffect(Unit) {
            withTimeout(10_000) { while (!awtWindow.isShowing) delay(50) }
            println("DIFFHIVE_FIXTURE_WINDOW_SHOWING")
            exitApplication()
        }
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(style.corner.dp), color = style.panel.color,
        border = androidx.compose.foundation.BorderStroke(1.dp, style.border.color), content = content)
}

@Composable
private fun Workbench(state: Workspace, update: (Workspace) -> Unit, focusedQueue: Boolean, setFocusedQueue: (Boolean) -> Unit) {
    val s = style
    BoxWithConstraints(Modifier.fillMaxSize().background(s.canvas.color).padding(s.edge.dp)) {
        val layout = WorkbenchLayout.forWidth(maxWidth.value.toInt() + 2 * s.edge)
        val availableWidth = maxWidth
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(s.gap.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Diffhive", fontWeight = FontWeight.Bold, fontSize = 21.sp, color = s.text.color)
            Spacer(Modifier.width(12.dp))
            Text("Review workspace", color = s.muted.color, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("OFFLINE PREVIEW", color = s.muted.color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(s.gap.dp)) {
                if (layout == WorkbenchLayout.FULL) {
                    Panel(Modifier.width(150.dp).fillMaxHeight()) {
                        Column(Modifier.fillMaxSize().background(s.rail.color).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("WORKSPACE", fontSize = 11.sp, color = s.muted.color, fontWeight = FontWeight.Bold)
                            InboxFilter.entries.forEach { filter ->
                                SelectableRow(filterLabel(filter), state.filter == filter, { update(state.changeFilter(filter)) })
                            }
                            Spacer(Modifier.weight(1f))
                            Text("Synthetic data", fontSize = 12.sp, color = s.muted.color)
                            Text("Not connected", fontSize = 12.sp, color = s.muted.color)
                        }
                    }
                }
                if (layout != WorkbenchLayout.FOCUSED || focusedQueue) {
                    InboxPanel(state, update, Modifier.width(if (layout == WorkbenchLayout.FOCUSED) availableWidth else 280.dp).fillMaxHeight(),
                        showFilter = layout != WorkbenchLayout.FULL,
                        onOpen = if (layout == WorkbenchLayout.FOCUSED) { { setFocusedQueue(false) } } else null)
                }
                if (layout != WorkbenchLayout.FOCUSED || !focusedQueue) {
                    ReviewPanel(state, update, Modifier.weight(1f).fillMaxHeight(), layout == WorkbenchLayout.FULL)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Local only · no remote actions", fontSize = 11.sp, color = s.muted.color)
            Spacer(Modifier.weight(1f))
            if (layout == WorkbenchLayout.FOCUSED) TextButton({ setFocusedQueue(!focusedQueue) }) { Text(if (focusedQueue) "Show review" else "Show inbox") }
            Text("Ctrl/⌘ J, K · navigate", fontSize = 11.sp, color = s.muted.color)
        }
        }
    }
}

private fun filterLabel(filter: InboxFilter) = when (filter) {
    InboxFilter.ALL -> "All reviews"
    InboxFilter.PASSING -> "Passing checks"
    InboxFilter.ATTENTION -> "Needs attention"
}

@Composable
private fun SelectableRow(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    val s = style
    Surface(
        modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect, role = Role.Tab),
        shape = RoundedCornerShape((s.corner / 2).dp),
        color = if (selected) s.selected.color else s.rail.color,
    ) {
        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            color = s.text.color, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun InboxPanel(state: Workspace, update: (Workspace) -> Unit, modifier: Modifier, showFilter: Boolean, onOpen: (() -> Unit)?) {
    val s = style
    Panel(modifier) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PR Inbox · ${state.visible.size}", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = s.text.color)
            if (showFilter) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                InboxFilter.entries.forEach { filter ->
                    FilterChip(state.filter == filter, { update(state.changeFilter(filter)) }, label = { Text(filterLabel(filter), fontSize = 11.sp) })
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.visible, key = { it.key }) { item ->
                    val selected = item.key == state.selected
                    Surface(
                        modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.Tab, onClick = {
                            update(state.select(item.key)); onOpen?.invoke()
                        }),
                        shape = RoundedCornerShape((s.corner / 2).dp),
                        color = if (selected) s.selected.color else s.panel.color,
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.key.display, color = s.muted.color, fontSize = 12.sp)
                            Text(item.title, color = s.text.color, fontWeight = FontWeight.Medium)
                            Text("${item.author} · ${checkLabel(item.checks)}", color = s.muted.color, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun checkLabel(state: CheckState) = when (state) {
    CheckState.PASSING -> "Checks passing"
    CheckState.PENDING -> "Checks pending"
    CheckState.FAILING -> "Checks failing"
    CheckState.UNKNOWN -> "Checks unknown"
}

@Composable
private fun ReviewPanel(state: Workspace, update: (Workspace) -> Unit, modifier: Modifier, showFileRail: Boolean) {
    val s = style
    Panel(modifier) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val item = state.active
            if (item == null) {
                Text("No reviews in this filter", color = s.muted.color)
            } else {
                Text(item.key.display, color = s.muted.color, fontSize = 13.sp)
                Text(item.title, color = s.text.color, fontWeight = FontWeight.SemiBold, fontSize = 23.sp)
                Text(item.summary, color = s.muted.color, fontSize = 13.sp)
                HorizontalDivider(color = s.border.color)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Files · ${item.files.size}", fontWeight = FontWeight.SemiBold, color = s.text.color)
                    Spacer(Modifier.weight(1f))
                    Text(checkLabel(item.checks), color = s.muted.color, fontSize = 12.sp)
                }
                if (!showFileRail) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.files.forEachIndexed { index, file ->
                        FilterChip(state.fileIndex == index, { update(state.selectFile(index)) }, label = { Text(file.path, fontSize = 11.sp) })
                    }
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showFileRail) LazyColumn(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(item.files.size) { index ->
                            SelectableRow(item.files[index].path, state.fileIndex == index, { update(state.selectFile(index)) })
                        }
                    }
                    DiffEvidence(state.activeFile, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Fixture changes · not a real PR", color = s.muted.color, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedButton({ update(state.toggleViewed()) }, enabled = state.activeFile != null) {
                        Text(if (state.isViewed) "Viewed ✓" else "Mark viewed", color = s.text.color)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffEvidence(file: ReviewFile?, modifier: Modifier) {
    val s = style
    Panel(modifier) {
        Column(Modifier.fillMaxSize()) {
            Text(file?.path ?: "No file selected", Modifier.fillMaxWidth().background(s.rail.color).padding(10.dp),
                color = s.text.color, fontWeight = FontWeight.Medium, fontSize = 12.sp)
            if (file != null) SelectionContainer {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(file.lines) { line ->
                        val (prefix, color) = when (line.kind) {
                            DiffKind.CONTEXT -> " " to s.panel.color
                            DiffKind.ADDED -> "+" to Color(0xFFE6F5EB)
                            DiffKind.REMOVED -> "−" to Color(0xFFFBE8E7)
                        }
                        Text("$prefix  ${line.text}", Modifier.fillMaxWidth().background(color).padding(horizontal = 10.dp, vertical = 5.dp),
                            color = s.text.color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

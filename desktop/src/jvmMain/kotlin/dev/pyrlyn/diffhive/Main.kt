package dev.pyrlyn.diffhive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

private val ink = Color(0xFF172E31)
private val quiet = Color(0xFF53686B)
private val paper = Color(0xFFFAFAF5)
private val rail = Color(0xFFE9EFEB)
private val accent = Color(0xFF166C61)

fun main(args: Array<String>) = application {
    val smoke = "--window-smoke" in args
    Window(onCloseRequest = ::exitApplication, title = "Diffhive — offline preview",
        state = rememberWindowState(width = 1120.dp, height = 760.dp)) {
        val awtWindow = window
        MaterialTheme(colorScheme = lightColorScheme(primary = accent, onSurface = ink, surface = paper)) {
            Workbench()
        }
        if (smoke) LaunchedEffect(Unit) {
            withTimeout(10_000) { while (!awtWindow.isShowing) delay(50) }
            println("DIFFHIVE_FIXTURE_WINDOW_SHOWING")
            exitApplication()
        }
    }
}

@Composable
private fun Workbench() {
    var state by remember { mutableStateOf(demoWorkspace()) }
    Column(Modifier.fillMaxSize().background(paper).onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || !(event.isCtrlPressed || event.isMetaPressed)) false
        else when (event.key) {
            Key.J -> { state = state.step(Direction.NEXT); true }
            Key.K -> { state = state.step(Direction.PREVIOUS); true }
            else -> false
        }
    }) {
        Row(Modifier.fillMaxWidth().background(ink).padding(horizontal = 24.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("DIFFHIVE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.width(18.dp))
            Text("Review workspace", color = Color(0xFFCEE0D8))
            Spacer(Modifier.weight(1f))
            Text("OFFLINE · SYNTHETIC DATA", color = Color(0xFFCEE0D8), fontSize = 11.sp)
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.width(310.dp).fillMaxHeight().background(rail).padding(16.dp)) {
                Text("Queue", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("${state.visible.size} reviews", color = quiet, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    InboxFilter.entries.forEach { filter ->
                        FilterChip(state.filter == filter, { state = state.changeFilter(filter) },
                            label = { Text(when (filter) {
                                InboxFilter.ALL -> "All"
                                InboxFilter.PASSING -> "Green"
                                InboxFilter.ATTENTION -> "Needs work"
                            }, fontSize = 10.sp) })
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.visible, key = { it.key }) { item ->
                        Surface(color = if (item.key == state.selected) Color(0xFFD0E7DE) else paper,
                            modifier = Modifier.fillMaxWidth().clickable { state = state.select(item.key) }) {
                            Column(Modifier.padding(12.dp)) {
                                Text(item.key.display, color = quiet, fontSize = 11.sp)
                                Text(item.title, fontWeight = FontWeight.Medium)
                                Text("${item.author} · ${item.checks.name.lowercase()}", color = quiet, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Text("Ctrl/⌘ J / K · next / previous", color = quiet, fontSize = 12.sp)
            }
            val active = state.active
            Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp)) {
                if (active == null) Text("No reviews in this filter")
                else {
                    Text(active.key.display, color = quiet, fontSize = 13.sp)
                    Text(active.title, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
                    Text(active.summary, color = quiet)
                    Spacer(Modifier.height(20.dp))
                    Text("CHANGESET", color = quiet, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        active.files.forEachIndexed { index, file ->
                            FilterChip(state.fileIndex == index, { state = state.selectFile(index) }, label = { Text(file.path, fontSize = 11.sp) })
                        }
                    }
                    state.activeFile?.let { file ->
                        HorizontalDivider()
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
                            items(file.lines) { line ->
                                val background = when (line.kind) {
                                    DiffKind.CONTEXT -> Color.White
                                    DiffKind.ADDED -> Color(0xFFE1F2E9)
                                    DiffKind.REMOVED -> Color(0xFFF7E5DF)
                                }
                                val prefix = when (line.kind) {
                                    DiffKind.CONTEXT -> " "
                                    DiffKind.ADDED -> "+"
                                    DiffKind.REMOVED -> "−"
                                }
                                BasicText("$prefix  ${line.text}", Modifier.fillMaxWidth().background(background).padding(8.dp),
                                    style = TextStyle(color = ink, fontFamily = FontFamily.Monospace, fontSize = 13.sp))
                            }
                        }
                    } ?: Spacer(Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Local review only · remote actions unavailable", color = quiet, fontSize = 12.sp)
                        OutlinedButton({ state = state.toggleViewed() }, enabled = state.activeFile != null,
                            border = BorderStroke(1.dp, accent)) {
                            Text(if (state.isViewed) "Viewed ✓" else "Mark viewed")
                        }
                    }
                }
            }
        }
    }
}

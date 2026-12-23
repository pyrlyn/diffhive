package dev.pyrlyn.diffhive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.LocalTextStyle

internal val LocalStyle = staticCompositionLocalOf { WorkspaceStyle.forHost(DesktopHost.OTHER) }
internal val LocalHost = staticCompositionLocalOf { DesktopHost.OTHER }
internal val workspaceStyle: WorkspaceStyle @Composable get() = LocalStyle.current
internal val Long.color: Color get() = Color(this)

internal enum class ActionTone { PRIMARY, SECONDARY, DESTRUCTIVE }
internal enum class ChoiceSurface { NAVIGATION, CARD, TAB, SEGMENT, RADIO }

private data class ControlMetrics(val radius: Int, val height: Int, val horizontal: Int, val badgeRadius: Int)

private fun metrics(host: DesktopHost): ControlMetrics = when (host) {
    DesktopHost.MACOS -> ControlMetrics(8, 30, 12, 12)
    DesktopHost.WINDOWS -> ControlMetrics(4, 32, 10, 5)
    DesktopHost.LINUX, DesktopHost.OTHER -> ControlMetrics(12, 34, 12, 12)
}

/** One action contract: label, tone, enabled state, activation; only metrics and paint vary by host. */
@Composable
internal fun SharedAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: ActionTone = ActionTone.SECONDARY,
    description: String? = null,
) {
    val s = workspaceStyle
    val host = LocalHost.current
    val m = metrics(host)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(m.radius.dp)
    val accent = if (tone == ActionTone.DESTRUCTIVE) Color(0xFFBF262B) else s.accent.color
    val neutral = tone == ActionTone.SECONDARY
    val fill = when {
        !enabled -> Color(0xFFE6E7E9)
        neutral && pressed -> Color(0xFFD7DCE4)
        neutral && hovered -> Color(0xFFECEFF4)
        neutral -> s.panel.color
        pressed -> Color(0xFF123D91).takeIf { tone == ActionTone.PRIMARY } ?: Color(0xFF8F1D20)
        hovered -> accent.copy(alpha = 0.86f)
        else -> accent
    }
    val ink = when {
        !enabled -> Color(0xFF666C75)
        neutral -> s.text.color
        else -> Color.White
    }
    val stroke = if (focused) s.accent.color else if (neutral) s.border.color else fill
    Box(
        modifier.heightIn(min = m.height.dp)
            .clip(shape).background(fill).border(if (focused) 2.dp else 1.dp, stroke, shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled,
                role = Role.Button, onClick = onClick)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
            .padding(horizontal = m.horizontal.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = ink, fontWeight = FontWeight.Medium, fontSize = 12.sp)
    }
}

/** Same selected/focus/hover semantics for platform-specific navigation, tabs and cards. */
@Composable
internal fun SharedChoice(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    surface: ChoiceSurface = ChoiceSurface.CARD,
    enabled: Boolean = true,
    detail: String? = null,
) {
    val s = workspaceStyle
    val host = LocalHost.current
    val m = metrics(host)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(m.radius.dp)
    val strong = selected && (surface == ChoiceSurface.SEGMENT ||
        (surface == ChoiceSurface.NAVIGATION && host == DesktopHost.MACOS))
    val underline = selected && surface == ChoiceSurface.TAB && host == DesktopHost.WINDOWS
    val fill = when {
        !enabled -> s.canvas.color
        strong -> s.accent.color
        pressed -> Color(0xFFDCE3ED)
        selected && !underline -> s.selected.color
        hovered -> Color(0xFFECEFF4)
        else -> Color.Transparent
    }
    val ink = when {
        !enabled -> s.muted.color
        strong -> Color.White
        else -> s.text.color
    }
    val role = when (surface) {
        ChoiceSurface.RADIO -> Role.RadioButton
        ChoiceSurface.TAB, ChoiceSurface.SEGMENT -> Role.Tab
        else -> Role.Button
    }
    val border = if (focused || selected && surface == ChoiceSurface.CARD) s.accent.color else Color.Transparent
    Column(
        modifier.heightIn(min = m.height.dp)
            .clip(shape).background(fill).border(if (focused) 2.dp else 1.dp, border, shape)
            .selectable(selected, interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onSelect)
            .padding(horizontal = m.horizontal.dp, vertical = 6.dp),
    ) {
        Text(if (surface == ChoiceSurface.RADIO) (if (selected) "◉  " else "○  ") + label else label,
            color = ink, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        detail?.let { Text(it, color = if (strong) Color.White else s.muted.color, fontSize = 11.sp) }
        if (underline) Box(Modifier.fillMaxWidth().height(2.dp).background(s.accent.color))
    }
}

@Composable
internal fun SharedCheckbox(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val s = workspaceStyle
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(metrics(LocalHost.current).radius.dp)
    Row(
        modifier.clip(shape).border(if (focused) 2.dp else 1.dp, if (focused) s.accent.color else Color.Transparent, shape)
            .toggleable(checked, interactionSource = interaction, indication = null, role = Role.Checkbox, onValueChange = onChange)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(18.dp).background(if (checked) s.accent.color else s.panel.color, RoundedCornerShape(4.dp))
            .border(1.dp, if (checked) s.accent.color else s.muted.color, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center) {
            if (checked) Text("✓", color = Color.White, fontSize = 12.sp)
        }
        Text(label, color = s.text.color, fontSize = 13.sp)
    }
}

@Composable
internal fun <T> SharedSegments(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val s = workspaceStyle
    val host = LocalHost.current
    val m = metrics(host)
    val shape = RoundedCornerShape(m.radius.dp)
    Row(modifier.clip(shape).background(s.rail.color).border(1.dp, s.border.color, shape).selectableGroup().padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        values.forEach { value ->
            SharedChoice(label(value), selected == value, { onSelect(value) }, surface = ChoiceSurface.SEGMENT)
        }
    }
}

@Composable
internal fun SharedSearch(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Search fixture reviews",
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val s = workspaceStyle
    val m = metrics(LocalHost.current)
    val shape = RoundedCornerShape(m.radius.dp)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // Leaving the composition (for example when Settings replaces Reviews) also drops focus.
    val focusCallback by rememberUpdatedState(onFocusChanged)
    DisposableEffect(Unit) {
        onDispose { focusCallback(false) }
    }
    BasicTextField(
        value, onChange,
        modifier = modifier.heightIn(min = m.height.dp)
            .onFocusChanged { focusCallback(it.isFocused) }
            .semantics { contentDescription = label },
        singleLine = true,
        interactionSource = interaction,
        textStyle = LocalTextStyle.current.merge(TextStyle(color = s.text.color, fontSize = 12.sp)),
        cursorBrush = SolidColor(s.accent.color),
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().clip(shape).background(s.panel.color)
                .border(if (focused) 2.dp else 1.dp, if (focused) s.accent.color else s.border.color, shape)
                .padding(horizontal = m.horizontal.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("⌕", color = s.muted.color, fontSize = 15.sp)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(label, color = s.muted.color, fontSize = 12.sp)
                    inner()
                }
            }
        },
    )
}

internal fun checkLabel(state: CheckState): String = when (state) {
    CheckState.PASSING -> "CI passed"
    CheckState.PENDING -> "CI pending"
    CheckState.FAILING -> "CI failed"
    CheckState.UNKNOWN -> "CI unknown"
}

@Composable
internal fun SharedStatus(state: CheckState, modifier: Modifier = Modifier) {
    val (fill, ink, symbol) = when (state) {
        CheckState.PASSING -> Triple(Color(0xFFE4F4E8), Color(0xFF125E2D), "✓")
        CheckState.PENDING -> Triple(Color(0xFFE5EEFF), Color(0xFF174C9A), "◷")
        CheckState.FAILING -> Triple(Color(0xFFFBE6E7), Color(0xFF912428), "×")
        CheckState.UNKNOWN -> Triple(Color(0xFFECEEF0), Color(0xFF4D5765), "–")
    }
    val shape = RoundedCornerShape(metrics(LocalHost.current).badgeRadius.dp)
    Text("$symbol ${checkLabel(state)}", modifier.clip(shape).background(fill).padding(horizontal = 9.dp, vertical = 5.dp),
        color = ink, fontWeight = FontWeight.Medium, fontSize = 11.sp)
}

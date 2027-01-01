package dev.pyrlyn.diffhive

internal enum class ActionTone { PRIMARY, SECONDARY, DESTRUCTIVE }
internal enum class ChoiceSurface { NAVIGATION, CARD, TAB, SEGMENT, RADIO }

/** What the pointer and the keyboard do to a control right now. */
internal data class ControlState(
    val enabled: Boolean = true,
    val hovered: Boolean = false,
    val pressed: Boolean = false,
    val focused: Boolean = false,
)

/** Colours of one control as 0xAARRGGBB. [edge] is the border and, while the control has focus, its focus ring. */
internal data class ControlPaint(val fill: Long, val ink: Long, val edge: Long)

/** Colours outside [WorkspaceStyle]. They are here, not in the renderer, so that tests can measure every pair. */
internal object Palette {
    const val CLEAR = 0x00000000L
    const val ON_ACCENT = 0xFFFFFFFF
    const val HOVER = 0xFFECEFF4
    const val ACTION_PRESSED = 0xFFD7DCE4
    const val CHOICE_PRESSED = 0xFFDCE3ED
    const val PRIMARY_PRESSED = 0xFF123D91
    const val DESTRUCTIVE = 0xFFBF262B
    const val DESTRUCTIVE_PRESSED = 0xFF8F1D20
    const val DISABLED = 0xFFE6E7E9
    const val ON_DISABLED = 0xFF666C75

    /** A hovered accent action lets 14 % of the surface under it through. */
    fun hovered(accent: Long): Long = (accent and 0xFFFFFF) or 0xDB000000
}

/** Fill and text of a check badge. A board lane has the same fill behind its header. */
internal data class CheckPaint(val fill: Long, val ink: Long)

internal fun checkPaint(state: CheckState): CheckPaint = when (state) {
    CheckState.PASSING -> CheckPaint(0xFFE4F4E8, 0xFF125E2D)
    CheckState.PENDING -> CheckPaint(0xFFE5EEFF, 0xFF174C9A)
    CheckState.FAILING -> CheckPaint(0xFFFBE6E7, 0xFF912428)
    CheckState.UNKNOWN -> CheckPaint(0xFFECEEF0, 0xFF4D5765)
}

internal fun diffFill(kind: DiffKind, style: WorkspaceStyle): Long = when (kind) {
    DiffKind.CONTEXT -> style.panel
    DiffKind.ADDED -> 0xFFE6F5EB
    DiffKind.REMOVED -> 0xFFFBE8E7
}

internal fun actionPaint(style: WorkspaceStyle, tone: ActionTone, state: ControlState): ControlPaint {
    val accent = if (tone == ActionTone.DESTRUCTIVE) Palette.DESTRUCTIVE else style.accent
    val neutral = tone == ActionTone.SECONDARY
    val fill = when {
        !state.enabled -> Palette.DISABLED
        neutral && state.pressed -> Palette.ACTION_PRESSED
        neutral && state.hovered -> Palette.HOVER
        neutral -> style.panel
        state.pressed -> if (tone == ActionTone.PRIMARY) Palette.PRIMARY_PRESSED else Palette.DESTRUCTIVE_PRESSED
        state.hovered -> Palette.hovered(accent)
        else -> accent
    }
    val ink = when {
        !state.enabled -> Palette.ON_DISABLED
        neutral -> style.text
        else -> Palette.ON_ACCENT
    }
    return ControlPaint(fill, ink, if (state.focused) style.accent else if (neutral) style.border else fill)
}

/** [ControlPaint.fill] of a strong choice is the accent, so its text is inverted. */
internal data class ChoicePaint(val control: ControlPaint, val detail: Long, val underline: Boolean)

internal fun choicePaint(
    style: WorkspaceStyle,
    host: DesktopHost,
    surface: ChoiceSurface,
    selected: Boolean,
    state: ControlState,
): ChoicePaint {
    val strong = selected && (surface == ChoiceSurface.SEGMENT ||
        (surface == ChoiceSurface.NAVIGATION && host == DesktopHost.MACOS))
    val underline = selected && surface == ChoiceSurface.TAB && host == DesktopHost.WINDOWS
    val fill = when {
        !state.enabled -> style.canvas
        strong -> style.accent
        state.pressed -> Palette.CHOICE_PRESSED
        selected && !underline -> style.selected
        state.hovered -> Palette.HOVER
        else -> Palette.CLEAR
    }
    val ink = when {
        !state.enabled -> style.muted
        strong -> Palette.ON_ACCENT
        else -> style.text
    }
    val edge = if (state.focused || selected && surface == ChoiceSurface.CARD) style.accent else Palette.CLEAR
    return ChoicePaint(ControlPaint(fill, ink, edge), if (strong) Palette.ON_ACCENT else style.muted, underline)
}

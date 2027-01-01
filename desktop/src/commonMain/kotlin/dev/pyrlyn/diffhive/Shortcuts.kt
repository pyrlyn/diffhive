package dev.pyrlyn.diffhive

/** The keys that the window gives a meaning together with Ctrl or Command. */
internal enum class ShortcutKey { J, K, I, LEFT, RIGHT }

/** One key press. [alt] is Alt, Option or AltGr. */
internal data class KeyChord(
    val key: ShortcutKey,
    val control: Boolean = false,
    val command: Boolean = false,
    val alt: Boolean = false,
)

internal enum class AppShortcut(val key: ShortcutKey, val apply: (Workspace) -> Workspace) {
    NEXT_REVIEW(ShortcutKey.J, { it.moveReader(ReaderMove.NEXT_REVIEW) }),
    PREVIOUS_REVIEW(ShortcutKey.K, { it.moveReader(ReaderMove.PREVIOUS_REVIEW) }),
    NEXT_FILE(ShortcutKey.RIGHT, { it.moveReader(ReaderMove.NEXT_FILE) }),
    PREVIOUS_FILE(ShortcutKey.LEFT, { it.moveReader(ReaderMove.PREVIOUS_FILE) }),
    TOGGLE_BOARD(ShortcutKey.I, { it.toggleBoard() }),
}

/**
 * What [chord] does, or null when the focused control or the system should get it.
 *
 * With Alt nothing is ours: Windows reports AltGr as Ctrl+Alt, and AltGr with a letter types a character on
 * many layouts (AltGr+I is "í" on US International).
 */
internal fun shortcutFor(chord: KeyChord, host: DesktopHost, editingText: Boolean): AppShortcut? {
    if (!(chord.control || chord.command) || chord.alt) return null
    if (editingText && chord.editsText(host)) return null
    return AppShortcut.entries.firstOrNull { it.key == chord.key }
}

/**
 * Combinations that belong to a focused text field: on macOS Command+Left/Right move to the line start/end
 * and Control+K deletes to the line end; on Windows and Linux Ctrl+Left/Right move by word. Every other
 * shortcut keeps working while the text is edited.
 */
private fun KeyChord.editsText(host: DesktopHost): Boolean = when (key) {
    ShortcutKey.LEFT, ShortcutKey.RIGHT -> true
    ShortcutKey.K -> host == DesktopHost.MACOS && control
    ShortcutKey.J, ShortcutKey.I -> false
}

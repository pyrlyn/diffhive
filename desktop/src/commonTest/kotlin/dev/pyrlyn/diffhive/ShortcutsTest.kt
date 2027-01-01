package dev.pyrlyn.diffhive

import kotlin.test.*

class ShortcutsTest {
    private val control = { key: ShortcutKey -> KeyChord(key, control = true) }
    private val command = { key: ShortcutKey -> KeyChord(key, command = true) }

    @Test fun noTwoShortcutsShareAKeyAndEveryKeyHasOne() {
        assertEquals(ShortcutKey.entries.toSet(), AppShortcut.entries.map { it.key }.toSet())
        assertEquals(ShortcutKey.entries.size, AppShortcut.entries.size)
    }

    @Test fun controlAndCommandBothWorkOnEveryHost() {
        for (host in DesktopHost.entries) for (shortcut in AppShortcut.entries) {
            for (chord in listOf(control, command)) {
                assertEquals(shortcut, shortcutFor(chord(shortcut.key), host, editingText = false), "$host $shortcut")
            }
        }
    }

    @Test fun aFocusedTextFieldKeepsTheCombinationsThatEditText() {
        for (host in DesktopHost.entries) {
            val kept = listOf(control, command).map { chord ->
                ShortcutKey.entries.filter { shortcutFor(chord(it), host, editingText = true) == null }
            }
            val arrows = listOf(ShortcutKey.LEFT, ShortcutKey.RIGHT)
            // Control+K deletes to the end of the line on macOS only.
            val withControl = if (host == DesktopHost.MACOS) listOf(ShortcutKey.K) + arrows else arrows
            assertEquals(listOf(withControl, arrows), kept, "$host")
        }
    }

    @Test fun aKeyAloneIsNeverAShortcut() {
        for (host in DesktopHost.entries) for (key in ShortcutKey.entries) {
            assertNull(shortcutFor(KeyChord(key), host, editingText = false))
            assertNull(shortcutFor(KeyChord(key, alt = true), host, editingText = false))
        }
    }

    @Test fun altGrTypesACharacterInsteadOfMovingAway() {
        for (host in DesktopHost.entries) for (key in ShortcutKey.entries) for (editing in listOf(true, false)) {
            assertNull(shortcutFor(KeyChord(key, control = true, alt = true), host, editing), "$host $key")
            assertNull(shortcutFor(KeyChord(key, command = true, alt = true), host, editing), "$host $key")
        }
    }

    @Test fun eachShortcutDoesWhatItsNameSays() {
        val start = demoWorkspace()
        val next = AppShortcut.NEXT_REVIEW.apply(start)
        assertEquals(18, next.active?.key?.number)
        assertEquals(start, AppShortcut.PREVIOUS_REVIEW.apply(next))
        val file = AppShortcut.NEXT_FILE.apply(start)
        assertEquals(1, file.fileIndex)
        assertEquals(start, AppShortcut.PREVIOUS_FILE.apply(file))
        val hidden = AppShortcut.TOGGLE_BOARD.apply(start)
        assertFalse(hidden.boardVisible)
        assertEquals(start, AppShortcut.TOGGLE_BOARD.apply(hidden))
    }
}

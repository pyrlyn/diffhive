package dev.pyrlyn.diffhive

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Window shortcuts are handled in the preview pass, before the focused search field sees them.
 * While the search field edits text, Ctrl/Command combinations must reach the text field instead
 * (Command+Left/Right and Control+K edit text on macOS, Ctrl+Left/Right move by word elsewhere).
 */
@OptIn(ExperimentalTestApi::class)
class KeyboardShortcutTest {
    private val search = "Search fixture reviews"

    private fun SemanticsNodeInteraction.pressWith(modifier: Key, key: Key) = performKeyInput {
        withKeyDown(modifier) { pressKey(key) }
    }

    @Test fun ctrlArrowsStillNavigateFilesWhenSearchIsNotFocused() = runComposeUiTest {
        val app = DiffhiveApp(smoke = true)
        setContent {
            Box(Modifier.onPreviewKeyEvent(app::handleShortcut)) { app.ThemedWorkbench() }
        }
        onNodeWithText("src/Workspace.kt").assertExists()
        onNodeWithText("Hide board").performClick()
        onNodeWithContentDescription(search).pressWith(Key.CtrlLeft, Key.DirectionRight)
        assertEquals(1, app.state.fileIndex)
        onNodeWithContentDescription(search).pressWith(Key.MetaLeft, Key.DirectionLeft)
        assertEquals(0, app.state.fileIndex)
    }

    @Test fun ctrlAndCommandArrowsDoNotChangeFileWhileSearchIsFocused() = runComposeUiTest {
        val app = DiffhiveApp(smoke = true)
        setContent {
            Box(Modifier.onPreviewKeyEvent(app::handleShortcut)) { app.ThemedWorkbench() }
        }
        onNodeWithContentDescription(search).performClick()
        onNodeWithContentDescription(search).assertIsFocused()
        onNodeWithContentDescription(search).performTextInput("workspace")
        for (modifier in listOf(Key.CtrlLeft, Key.MetaLeft)) {
            onNodeWithContentDescription(search).pressWith(modifier, Key.DirectionRight)
            assertEquals(
                0, app.state.fileIndex,
                "file changed on $modifier+Right while editing search",
            )
        }
        onNodeWithContentDescription(search).assertTextContains("workspace")
    }

    @Test fun ctrlKDoesNotChangeReviewWhileSearchIsFocused() = runComposeUiTest {
        val app = DiffhiveApp(smoke = true)
        setContent {
            Box(Modifier.onPreviewKeyEvent(app::handleShortcut)) { app.ThemedWorkbench() }
        }
        onNodeWithText("Hide board").performClick()
        onNodeWithContentDescription(search).pressWith(Key.CtrlLeft, Key.J)
        val second = app.state.selected
        assertEquals(18, app.state.active?.key?.number)
        onNodeWithContentDescription(search).performClick()
        onNodeWithContentDescription(search).assertIsFocused()
        onNodeWithContentDescription(search).pressWith(Key.CtrlLeft, Key.K)
        assertEquals(second, app.state.selected, "review changed on Ctrl+K while editing search")
    }

    @Test fun shortcutsWorkAgainAfterSearchLosesFocus() = runComposeUiTest {
        val app = DiffhiveApp(smoke = true)
        setContent {
            Box(Modifier.onPreviewKeyEvent(app::handleShortcut)) { app.ThemedWorkbench() }
        }
        onNodeWithContentDescription(search).performClick()
        onNodeWithContentDescription(search).assertIsFocused()
        onNodeWithText("Hide board").performClick()
        assertFalse(app.state.boardVisible)
        onNodeWithText("Show board").assertExists()
        onNodeWithContentDescription(search).pressWith(Key.CtrlLeft, Key.DirectionRight)
        assertEquals(1, app.state.fileIndex)
        onNodeWithContentDescription(search).pressWith(Key.CtrlLeft, Key.I)
        assertTrue(app.state.boardVisible)
    }

    @Test fun shortcutsWorkAgainAfterLeavingReviewsForSettings() = runComposeUiTest {
        val app = DiffhiveApp(smoke = true)
        setContent {
            Box(Modifier.onPreviewKeyEvent(app::handleShortcut)) { app.ThemedWorkbench() }
        }
        onNodeWithContentDescription(search).performClick()
        onNodeWithContentDescription(search).assertIsFocused()
        onNodeWithText("Settings").performClick()
        onNodeWithText("Reviews").performClick()
        onNodeWithContentDescription(search).pressWith(Key.CtrlLeft, Key.DirectionRight)
        assertEquals(1, app.state.fileIndex, "stale search focus kept blocking shortcuts")
    }
}

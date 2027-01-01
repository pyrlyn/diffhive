package dev.pyrlyn.diffhive

import kotlin.test.*

/**
 * Measures buttons, choices, badges and diff rows in every state against WCAG 2 AA: 4.5:1 for
 * text, which is never large enough here for the lower limit, and 3:1 for a focus ring against its own control.
 * Disabled controls are exempt.
 *
 * Pairs that miss it are listed by name. They are a question for the design, so they are not changed here; the
 * lists fail when a new one appears and also when a listed one is fixed, so they cannot go stale.
 */
class ControlPaintTest {
    private val states = listOf(
        "idle" to ControlState(),
        "hovered" to ControlState(hovered = true),
        "pressed" to ControlState(hovered = true, pressed = true),
    )

    private class Drawn(val name: String, val host: DesktopHost, val paint: ControlPaint, val detail: Long? = null)

    private fun controls(focused: Boolean): List<Drawn> = DesktopHost.entries.flatMap { host ->
        val style = WorkspaceStyle.forHost(host)
        states.flatMap { (state, control) ->
            val now = control.copy(focused = focused)
            ActionTone.entries.map { Drawn("$host $it action $state", host, actionPaint(style, it, now)) } +
                ChoiceSurface.entries.flatMap { surface ->
                    listOf(true, false).map { selected ->
                        val paint = choicePaint(style, host, surface, selected, now)
                        val name = "$host ${if (selected) "selected" else "other"} $surface $state"
                        Drawn(name, host, paint.control, paint.detail)
                    }
                }
        }
    }

    private fun surfaces(host: DesktopHost) = WorkspaceStyle.forHost(host).let { listOf(it.canvas, it.panel, it.rail) }

    private fun Drawn.worstText(): Double = surfaces(host).minOf { below ->
        val fill = over(paint.fill, below)
        listOfNotNull(paint.ink, detail).minOf { contrast(it, fill) }
    }

    private fun Drawn.worstRing(): Double = surfaces(host).minOf { contrast(paint.edge, over(paint.fill, it)) }

    @Test fun textOfControlsIsReadable() {
        // White on the macOS accent is 4.499:1, and 3.6:1 while hovered.
        val known = setOf(
            "MACOS PRIMARY action idle", "MACOS PRIMARY action hovered",
            "MACOS selected NAVIGATION idle", "MACOS selected NAVIGATION hovered", "MACOS selected NAVIGATION pressed",
            "MACOS selected SEGMENT idle", "MACOS selected SEGMENT hovered", "MACOS selected SEGMENT pressed",
        )
        assertEquals(known, controls(focused = false).filter { it.worstText() < 4.5 }.map { it.name }.toSet())
    }

    @Test fun focusIsVisibleOnEveryControl() {
        // The ring is the accent, so it vanishes on a control that is filled with the accent.
        val hosts = DesktopHost.entries
        val known = setOf("idle", "hovered", "pressed").flatMap { state ->
            hosts.map { "$it PRIMARY action $state" } + hosts.map { "$it DESTRUCTIVE action $state" } +
                hosts.map { "$it selected SEGMENT $state" } + "MACOS selected NAVIGATION $state"
        }.toSet()
        assertEquals(known, controls(focused = true).filter { it.worstRing() < 3 }.map { it.name }.toSet())
    }

    @Test fun checkBadgesAndLanesAreReadable() {
        for (state in CheckState.entries) {
            val paint = checkPaint(state)
            assertTrue(contrast(paint.ink, paint.fill) >= 4.5, "badge $state")
            for (host in DesktopHost.entries) {
                assertTrue(contrast(WorkspaceStyle.forHost(host).text, paint.fill) >= 4.5, "$host lane $state")
            }
        }
    }

    @Test fun diffRowsAndTheirNumbersAreReadable() {
        for (host in DesktopHost.entries) for (kind in DiffKind.entries) {
            val style = WorkspaceStyle.forHost(host)
            for (ink in listOf(style.text, style.muted)) {
                assertTrue(contrast(ink, diffFill(kind, style)) >= 4.5, "$host $kind")
            }
        }
    }

    @Test fun contrastMatchesTheValuesOfTheStandard() {
        assertEquals(21.0, contrast(0xFF000000, 0xFFFFFFFF), 1e-9)
        assertEquals(1.0, contrast(0xFF2F6BFF, 0xFF2F6BFF), 1e-9)
        // #767676 is the lightest grey that passes on white, #777777 the first that fails.
        assertTrue(contrast(0xFF767676, 0xFFFFFFFF) >= 4.5)
        assertTrue(contrast(0xFF777777, 0xFFFFFFFF) < 4.5)
        assertEquals(0xFF808080, over(0x80000000, 0xFFFFFFFF) + 0x010101)
        assertEquals(0xFF123456, over(Palette.CLEAR, 0xFF123456))
    }
}

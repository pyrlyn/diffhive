---
title: Accessibility
tags:
  - diffhive
  - reference
---

# Accessibility

What the code fixes about keyboard, contrast and screen readers, and what nobody has checked yet. The
rules are plain functions in `commonMain`, so they are tested without a window.

## Contrast

[`ControlPaint.kt`](../desktop/src/commonMain/kotlin/dev/pyrlyn/diffhive/ControlPaint.kt) decides the
colours of buttons, choices (navigation, cards, tabs, segments, radio buttons), badges and diff rows, and
the window only draws them. `ControlPaintTest` measures them in every state on each host against WCAG 2
AA: 4.5:1 for text, 3:1 for a focus ring against its own control. Disabled controls are exempt.

Two things miss it. They are questions for the design, so the colours are unchanged and the test lists
them by name; a new one fails the test.

| Where | Measured | Needed |
| --- | --- | --- |
| White text on the macOS accent `#2F6BFF`: a selected segment or navigation item, a primary button | 4.499:1 | 4.5:1 |
| The same on a hovered primary button, which lets the surface through | 3.60:1 | 4.5:1 |
| The focus ring of a control that is filled with the accent: a selected segment and a primary button on every host, a selected navigation item on macOS | 1:1, it has the same colour | 3:1 |
| The same ring on a destructive button | below 3:1 | 3:1 |

No primary button is enabled and no destructive button exists in the window today. The selected segment
and the selected navigation item do, so the keyboard focus cannot be seen on them.

The border of the search field is below 3:1 on every host (1.2 to 1.5). It is not in the test, because the
symbol and the text in the field also show where it is.

## Keyboard

`shortcutFor` in [`Shortcuts.kt`](../desktop/src/commonMain/kotlin/dev/pyrlyn/diffhive/Shortcuts.kt) is the
only place that gives a key a meaning. [[Usage#Keyboard shortcuts]] lists them.

- No two shortcuts share a key.
- While a text field has focus, the combinations that edit text on that system stay with it.
- A combination with Alt, Option or AltGr is never a shortcut, because AltGr types characters.

On Windows and Linux the Windows or Super key works like Ctrl. The system keeps some of these for itself.

## Screen readers

The name of a control comes from
[`SpokenLabels.kt`](../desktop/src/commonMain/kotlin/dev/pyrlyn/diffhive/SpokenLabels.kt) where the screen
shows a symbol, a colour or a position instead of words.

| On the screen | Spoken |
| --- | --- |
| A diff row with a colour and `+` or `−` | "Row 2, removed: selected = items.firstOrNull()" |
| A card in a lane of the board | "#18 Simplify build status loading, fern, CI failed" |
| A file with or without a check mark | "src/Workspace.kt, viewed" or "..., not viewed" |
| "Mark viewed", "Previous", "Next" | "Mark viewed, src/Workspace.kt", "Previous review", "Next review" |
| A badge, radio button or checkbox with a drawn symbol | Its words without the symbol |

A name keeps the visible words, so that voice control finds the control by them.

## Not checked

- A real screen reader: VoiceOver, Narrator or NVDA, and Orca.
- The order of the focus with Tab, and whether everything can be reached without a mouse.
- Headings and the announcement of changes, which are not marked yet.
- Larger text and the high-contrast modes of the systems.

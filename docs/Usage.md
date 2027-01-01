---
title: Usage
tags:
  - diffhive
  - guide
---

# Usage

Diffhive has no packaged release. Run it from a checkout with `gradle :desktop:run`; the
toolchain is listed in [[Build]]. The window title is "Diffhive — Code review (offline preview)"
and everything shown is synthetic fixture data.

## Keyboard shortcuts

Hold Ctrl or Command with each key. Together with Alt, Option or AltGr nothing happens, so that AltGr
can type characters.

| Keys | Action |
| --- | --- |
| Ctrl/Command+J | Next review in the filtered queue |
| Ctrl/Command+K | Previous review |
| Ctrl/Command+Right | Next file of the current review |
| Ctrl/Command+Left | Previous file |
| Ctrl/Command+I | Show or hide the board |

Navigation stops at the first and last item; it does not wrap. Moving to another review selects
its first file. Navigation never marks a file as viewed.

While the search field is focused, the combinations that edit text go to the field instead:
Ctrl/Command+Left and Right on every system, and Control+K on macOS. The other shortcuts keep
working, so Ctrl/Command+J moves through the results while you type.

## The screen

- **Navigation.** Reviews and Settings. In a wide window they are in a side rail, otherwise in a
  row at the top.
- **Search and filter.** The search field matches the review title, the `owner/repo #number`
  label and the author, ignoring case. The filter has three values: All, Passing and Needs
  attention (every review whose checks are not passing).
- **Board.** Lanes for failing, pending, unknown and passing checks, each showing the matching
  reviews from the filtered queue. Selecting a card selects the review in the reader. "Hide
  board" and "Show board" switch it; a window that is too short hides it temporarily without
  changing the saved setting.
- **Reader.** Title, check status, Previous and Next, and four tabs: Review, Files, Checks and
  Discussion. Review and Files show the diff of the selected file with "Previous file", "Next
  file" and "Mark viewed". Checks shows the aggregate fixture check state. Discussion lists the
  fixture notes with a button that opens the file a note belongs to.

The layout follows the window width: from 1120 dp the side rail, the file outline and, on the
Review tab, the discussion column are shown; narrower windows replace the outline with a row of
file chips; below 760 dp the disabled "New review" and "Fetch" buttons and the shortcut hint are
left out.

"New review", "Fetch", "Request changes" and "Approve" are always disabled, because the window is not
connected to a provider.

## Viewed state

"Mark viewed" toggles a mark for the selected file at the review's revision. The outline shows a
check mark next to viewed files. The mark is kept in memory for the session only.

## Settings

| Setting | Values | Effect today |
| --- | --- | --- |
| Window appearance | System, Opaque, Translucent | Stored. The window stays opaque; the screen shows the effective appearance and the reason. |
| Reduce transparency | on / off | Stored. An application-level override, not an operating-system setting. |
| Show Kanban board | on / off | Same as the board toggle and Ctrl/Command+I. |

These preferences are saved through Java Preferences under the user node `/dev/pyrlyn/diffhive`
and restored at the next start. No operating-system setting is changed. If the preferences cannot
be read or written, the status line shows "Preferences unavailable · session only" and the
application keeps working for the session. The decision rules are in
[[review-reader-contract#Optional window transparency (Settings)]].

## Window smoke mode

`gradle :desktop:run --args=--window-smoke` opens the window, prints
`DIFFHIVE_FIXTURE_WINDOW_SHOWING` once it is showing and exits. This mode does not read or write
the saved preferences. CI uses it on Linux.

## Read the GitHub inbox once

The window does not use the network. The GitHub inbox behind it can be read once from the command
line, for example to check that a token sees the selected repositories:

```sh
DIFFHIVE_GITHUB_TOKEN=... DIFFHIVE_GITHUB_REPOSITORIES=owner/name,owner/other \
  gradle :desktop:run --args=--inbox-smoke
```

| Variable | Meaning |
| --- | --- |
| `DIFFHIVE_GITHUB_TOKEN` | Required. A token with read access to pull requests. It is sent only to the API of the host and is not stored or printed. |
| `DIFFHIVE_GITHUB_REPOSITORIES` | Required. The repositories to read, separated by commas. No other repository is requested. |
| `DIFFHIVE_GITHUB_ACCOUNT` | Optional. The login the token must belong to; with another account nothing is read. |
| `DIFFHIVE_GITHUB_HOST` | Optional. The name of a GitHub Enterprise Server. The default is `github.com`. |

Only GET requests are sent. The command prints the number of repositories and open pull requests
and the reason for each repository that failed, but no titles, authors or account names. The exit
code is 0 when every repository was read, 1 when one failed and 2 when the settings are incomplete.
Other variables, such as `GITHUB_TOKEN`, are not used.

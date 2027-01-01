---
title: Modules
tags:
  - diffhive
  - module
---

# Modules

The Gradle build has one module, `:desktop` ([`desktop/`](../desktop)). It is a Kotlin
Multiplatform module with a single JVM target. The code is split into a platform-independent
source set that holds the state and rules, and a JVM source set that holds the Compose UI and
local storage. Everything is in the package `dev.pyrlyn.diffhive`.

```mermaid
flowchart LR
    subgraph commonMain
        W[Workspace]
        N[ReviewNavigation]
        A[WindowAppearance]
        S[DesktopStyle]
        I[Inbox]
        G[GitHubInbox]
        T[WorkspaceStore]
        R[GitHubReviews]
        B[GitHubApi]
        E[GitHubMerge]
        L[LocalDatabase]
        O[HostConnection]
        Y[SyncStore]
    end
    subgraph jvmMain
        M[Main]
        C[SharedControls]
        P[LocalPreferences]
        H[GitHubConnection]
        K[InboxSmoke]
        J[JdbcDatabase]
    end
    M -- "user action calls a Workspace method" --> W
    W -- "new immutable Workspace" --> M
    M --> C
    M -- "read on launch, write on preference change" --> P
    P -- "encode / decode" --> N
    W --> N
    M --> A
    M --> S
    C --> S
    M -- "--inbox-smoke" --> K
    K --> H
    H --> G
    G --> B
    R --> B
    E --> B
    E -- "checked" --> W
    R -- "open submission" --> T
    O -- "one adapter per host" --> G
    O --> R
    O --> E
    G --> I
    I -- "refreshed" --> W
    I -- "save" --> T
    T -- "toWorkspace" --> W
    T -- "change and outbox entry together" --> Y
    T --> L
    Y --> L
    J -- "implements" --> L
```

## commonMain: state and rules

Path: [`desktop/src/commonMain/kotlin/dev/pyrlyn/diffhive/`](../desktop/src/commonMain/kotlin/dev/pyrlyn/diffhive).
Depends on the Compose runtime, foundation and Material 3 artifacts and on
`kotlinx-serialization-json`, declared in the build file;
the code in this source set is plain Kotlin data classes, enums and functions.

### Workspace.kt

The domain model and the whole application state.

- `ReviewKey`: identity of a review. It includes host and account as well as owner, repository
  and number, so state cannot leak between accounts.
- `ReviewItem`, `ReviewFile`, `DiffLine`, `ReaderNote`: a review, its files, diff rows and
  fixture notes. `ReaderNote.rowIndex` is a display row, not a provider line anchor.
- `RevisionKey`: review key, revision and file path. The set of viewed files is keyed by it, so a
  viewed mark belongs to one revision.
- `Workspace`: an immutable data class holding the items, filter, search query, selected review,
  file index, viewed set, view preferences and reader tab. Every operation (`select`,
  `changeFilter`, `changeQuery`, `step`, `selectFile`, `moveReader`, `toggleViewed`,
  `toggleBoard`, `changeWindowMaterial`, `changeReducedTransparency`, `changeReaderTab`,
  `restoreViewPreferences`) returns a new `Workspace`.
- `Workspace.visible` is the queue after filter and search. `Workspace.boardLanes` groups the
  same list by check state, so the board and the reader always show the same queue.
- `demoWorkspace()`: the three synthetic reviews the preview shows.

Navigation clamps at both ends and does not wrap. Moving to another review resets the file index
to 0. Changing the filter or the query keeps the selection when it is still visible and otherwise
selects the first visible review.

### ReviewNavigation.kt

- `ReviewViewMode` (`BOARD_AND_READER`, `READER_ONLY`) and `ReviewViewPreferences` (mode,
  requested window material, reduce-transparency flag).
- `ReviewViewPreferencesCodec`: encodes the preferences as one string of the form
  `v3:<mode>:<material>:<reduce|auto>` and decodes it. It also reads the older `v1` and `v2`
  forms. A missing, malformed or unknown record decodes to the defaults.
- `CheckLane` and `ReviewLane`: the board lanes, in the order failing, pending, unknown, passing.
- `ReaderMove` and `ReaderTab`: the reader commands and tabs.

### UnifiedDiff.kt

`parseUnifiedDiff` reads the output of `git diff` into `FileDiff`s with hunks and numbered rows;
`fileDiffOf` does the same for a host that sends the rows of a file apart from its names.

- Added, deleted, renamed, copied, binary, empty and mode-only files are told apart. Quoted names are
  decoded.
- The counts in a hunk's header decide which lines are rows, so a row that looks like a header stays a
  row.
- Reading never fails. `DiffGap` says why rows are missing: the text was cut off, it is larger than
  `DiffLimits`, it is not a two-sided diff, or the host sent nothing. Show such a file as incomplete.

### ReviewDiff.kt

`ReviewDiff` is all files of a review at one revision as one list of `DiffEntry` by index, for a
reader that draws only what is in view.

- `step` moves to the next or previous file or hunk and does not wrap.
- `anchorAt` gives the `LineAnchor` of a row (review, revision, path, side, line), and `indexOf` finds
  it again. An anchor of another review or revision leads nowhere, so a stale one cannot be used.
- The window does not use either file yet.

### Inbox.kt

What a provider returns, independent of the host.

- `RepositoryRef`: one selected repository, parsed strictly from `owner/name`. Only for a host that has
  them, the owner may be several groups.
- `InboxProvider`: reads the open reviews of the selected repositories. It has no write operation.
- `InboxResult`: either a failure before any repository was read, or the host, the account and one
  `RepositoryInbox` per repository. A repository is loaded (with a flag when the host has more than
  was read) or failed; it is never shown as a partial list. `InboxFailure` holds no token and no
  response text.
- `Workspace.refreshed`: takes over a result. A failed repository keeps the reviews of the same host
  and account that were shown before. The selection, the file position and the viewed marks of an
  unchanged revision stay. The window does not call it yet.

### HostConnection.kt and GitHubHost.kt

`HostConnection` is one account on one host, whatever kind of host it is. It is built from the parts an
adapter has, `capabilities` says what they can do, and a missing part is refused before anything is
sent. `connectGitHub` builds it for GitHub. The rules are in [[host-adapters]]. The window does not use it
yet.

### GitHubInbox.kt

`GitHubInboxProvider` reads the GitHub REST API through `GitHubApi`. It is built without a writer.

- Each load first asks for the account of the token, because the account is part of `ReviewKey`. An
  expected account that differs ends the load.
- Lists are read in pages of 100, up to ten pages per repository. The address of the next page must
  be below the API root of the host, so the token cannot be sent elsewhere.
- When GitHub reports an exhausted or secondary rate limit, the load stops and everything on the same
  `GitHubApi` sends nothing until the reported time. Nothing is retried by itself.
- Check state is always unknown and the list of files is empty: reading them belongs to later
  roadmap tasks.

### LocalDatabase.kt and WorkspaceStore.kt

`WorkspaceStore` keeps the inbox, viewed marks, diffs, comments and drafts of each account in SQLite.
`LocalDatabase.kt` holds the `SqlDatabase` interface it runs on, the tables and their migrations. The
rules are in [[local-storage]]. The window does not use them yet.

### Sync.kt and SyncStore.kt

`Sync.kt` has the kinds of data that may be synced, the records and changes, and what happens when two
devices changed one draft. `SyncStore` is the outbox and the state of the server. `WorkspaceStore` takes one as an
option and queues marks and drafts in it. Nothing creates one yet. The rules are in [[sync-contract]].

### GitHubApi.kt

`GitHubApi` is one connection to the REST API: the token, pages and the rate limit. `HttpTransport` can
only read. Writing needs an `HttpWriter`, which the inbox does not get. A write has three results: done,
refused, or unknown when no clear answer came.

### Submission.kt and GitHubReviews.kt

Drafts become a `SubmissionPreview`, and only its `confirm()` gives the `ConfirmedSubmission` that
`ReviewSender` takes. `GitHubReviews` reads line comments and sends reviews and replies. The rules are in
[[sending-reviews]]. The window does not use them yet.

### MergeReadiness.kt and GitHubMerge.kt

`MergeEvidence` is what the host says about merging one pull request, `blockers` is why it cannot be
merged from here, and `Merger` takes only a `ConfirmedMerge`. `GitHubMerge` reads the evidence and
merges. `Workspace.checked` brings the checks of a revision to the board. The rules are in
[[checks-and-merge]]. The window does not use them yet.

### WindowAppearance.kt

`resolveWindowMaterial(preference, capabilities, userReducesTransparency)` is a pure function
that decides whether the window chrome may be translucent and returns the reason. The order of
checks is: explicit opaque, the application's reduce-transparency flag, accessibility, backdrop
support, explicit translucent, system preference. Any unknown input resolves to opaque.
`WindowMaterialCapabilities` defaults every field to unknown.

### DesktopStyle.kt

- `DesktopHost.fromOsName`: maps the `os.name` value to `MACOS`, `WINDOWS`, `LINUX` or `OTHER`.
- `WorkspaceStyle.forHost`: colour, corner, edge and gap tokens per host.
- `WorkbenchLayout.forWidth`: `FULL` from 1120 dp, `COMPACT` from 760 dp, otherwise `FOCUSED`.
- `preferredUiFont`: picks the first installed font from a per-host candidate list (SF Pro on
  macOS, Segoe UI on Windows, Cantarell on Linux) or returns null for the platform default.

### ControlPaint.kt, Shortcuts.kt and SpokenLabels.kt

The colours of buttons, choices, badges and diff rows in every state, the meaning of every key combination and the names for screen
readers. They are here and not in the renderer so that tests can check all of them. The rules are in
[[accessibility]].

## jvmMain: desktop application

Path: [`desktop/src/jvmMain/kotlin/dev/pyrlyn/diffhive/`](../desktop/src/jvmMain/kotlin/dev/pyrlyn/diffhive).
Depends on `commonMain`, Compose for Desktop for the current operating system and
`kotlinx-coroutines-swing`.

### Main.kt

The entry point `main` (main class `dev.pyrlyn.diffhive.MainKt`) opens one window with the normal
operating-system decorations and connects it to `DiffhiveApp`. `DiffhiveApp` detects the host,
loads the saved preferences, creates the state from `demoWorkspace()`, draws the themed content
and passes key presses to `shortcutFor` in `handleShortcut`. While the search field is focused, the
combinations that edit text stay with the field. The UI tests render the same
class, so they use the same shortcut routing as the window. The private composables
`Workbench`, `ReviewBoard`, `Reader`, `Outline`, `FileChips`, `DiffEvidence`, `Discussion`,
`CheckEvidence` and `SettingsPanel` draw the screen from the current `Workspace` and report
changes through one `update` function. `update` writes the preferences only when they changed.

With the argument `--window-smoke` the application does not read or write preferences, waits up
to 10 seconds for the window to show, prints `DIFFHIVE_FIXTURE_WINDOW_SHOWING` and exits.

`SettingsPanel` calls `resolveWindowMaterial` with default (unknown) capabilities, so the
effective appearance is always opaque.

### SharedControls.kt

The controls used by every screen: `SharedAction` (button), `SharedChoice` (navigation item,
card, tab, segment or radio), `SharedCheckbox`, `SharedSegments`, `SharedSearch` and
`SharedStatus`. `SharedSearch` reports its focus, which the shortcut routing uses. Their metrics
depend on the host, and the colours of buttons, choices and badges come from `ControlPaint.kt`.
`LocalStyle` and `LocalHost` carry the style tokens and the host through the composition.

### LocalPreferences.kt

`PreferenceStore` reads and writes the encoded preference string in a Java Preferences node under
the key `workspace-view-preferences`. `LocalPreferences` binds it to the user root node
`/dev/pyrlyn/diffhive`. Only the view preferences are stored: no review data, account data or
credentials.

### GitHubConnection.kt and InboxSmoke.kt

`JdkHttpTransport` sends the requests with the JDK client and never follows a redirect.
`GitHubSettings` reads the connection from the `DIFFHIVE_GITHUB_*` environment variables; an error
names the variable and never its value. `runInboxSmoke` reads the inbox once for `--inbox-smoke`.
The settings are listed in [[Usage#Read the GitHub inbox once]].

### JdbcDatabase.kt

`JdbcDatabase` is `SqlDatabase` on `sqlite-jdbc`, with one lock for its connection. `LocalStorage.open`
opens or creates the file and says why when it cannot; `LocalStorage.directory` names the folder of
each system.

## Tests

| Source set | File | Tests |
| --- | --- | --- |
| `commonTest` | `WorkspaceTest.kt` | 6 |
| `commonTest` | `ReviewNavigationTest.kt` | 8 |
| `commonTest` | `WindowAppearanceTest.kt` | 8 |
| `commonTest` | `DesktopStyleTest.kt` | 5 |
| `commonTest` | `ControlPaintTest.kt` | 5 |
| `commonTest` | `ShortcutsTest.kt` | 6 |
| `commonTest` | `SpokenLabelsTest.kt` | 6 |
| `commonTest` | `InboxTest.kt` | 5 |
| `commonTest` | `UnifiedDiffTest.kt` | 10 |
| `commonTest` | `ReviewDiffTest.kt` | 5 |
| `commonTest` | `SubmissionTest.kt` | 5 |
| `commonTest` | `MergeReadinessTest.kt` | 4 |
| `jvmTest` | `GitHubInboxTest.kt` | 14 |
| `jvmTest` | `GitHubSettingsTest.kt` | 6 |
| `jvmTest` | `GitHubReviewsTest.kt` | 14 |
| `jvmTest` | `GitHubMergeTest.kt` | 8 |
| `jvmTest` | `HostContractTest.kt` | 9, for each host in `HostConnectionTest.kt` |
| `jvmTest` | `HostConnectionTest.kt` | 8 |
| `jvmTest` | `LocalPreferencesTest.kt` | 1 |
| `jvmTest` | `WorkspaceStoreTest.kt` | 11 |
| `jvmTest` | `SyncStoreTest.kt` | 19 |
| `jvmTest` | `LocalStorageTest.kt` | 9 |
| `jvmTest` | `KeyboardShortcutTest.kt` | 6 |

`KeyboardShortcutTest` is a headless Compose UI test. `LocalPreferencesTest` writes to a
uniquely named disposable preferences node and removes it afterwards. `GitHubInboxTest`,
`GitHubReviewsTest`, `GitHubMergeTest` and `GitHubContractTest` run against an HTTP server on the loopback address; no test reaches the network, and
no test writes to a real host.
The storage and sync tests work on files in a temporary folder; the sync server is in memory.
How to run the tests is in [[Build]]. The rules the tests protect are written down in
[[review-reader-contract]].

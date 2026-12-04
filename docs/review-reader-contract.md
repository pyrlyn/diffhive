# Shared review workbench contract

Design direction: one Kanban context + primary review Reader across macOS,
Windows and Linux. Platform renderers differ in typography, controls, chrome,
surface/radius/density, not in semantic controls, state, data, command names
or review workflow. Preserve the approved macOS bright porcelain mood; the
final hybrid reference images are pending owner approval before visual changes.
The future Web B Nordic Focus renderer can consume the same contracts and
choose its own responsive navigation without native window chrome.

## State and persistence

- `Workspace` owns one account-qualified, filtered review queue. The Kanban
  projection is grouping only; selecting an item uses the same review key as
  the Reader. Fixture `CheckLane` groups actual known check evidence; unknown
  is distinct from passing. These lanes are not approval or remotely mutable
  workflow stages. Future real provider data can supply explicit review status.
- `ReviewViewPreferences.mode` is `BOARD_AND_READER` or `READER_ONLY`. Changing
  it never changes selected review/file/filter or revision-scoped viewed state.
  A narrow viewport may hide the board temporarily but must not rewrite the
  stored preference. A single explicit action and matching key command change
  mode; reopening restores exactly that preference.
- `ReviewViewPreferencesCodec` defines a tiny versioned single-value record,
  with safe fallback for missing/malformed/unknown versions. It deliberately
  persists no review IDs, account data, code, credentials or remote actions.
  A later local preferences store must read this at app launch and write only
  after explicit mode changes. This patch includes the model/round-trip tests,
  not a disk adapter, and makes no claim of actual restart persistence.
- Reader navigation stays inside the same filter and queue order; previous/next
  review resets file selection, previous/next file clamps to the current
  review; no wrapping, no implicit viewed mark, no remote state changes.
  Switching view modes does not disturb review navigation.
- Real provider comments/check details, line anchors, review draft actions and
  review lifecycle statuses remain separate roadmap tasks. Don't display
  nonexistent evidence or submit fake remote actions in the offline fixture.

## Reuse / Variant / New

| Semantic contract | macOS | Windows | Linux | Decision |
|---|---|---|---|---|
| Button, icon action, linked/segmented mode control | native-feeling Mac metrics/SF Pro/default | Fluent 11/Segoe UI/default | GNOME/Adwaita/Cantarell/system | Same action keys/labels/enabled/selected semantics; adapters vary |
| Sidebar/nav, board filters and cards | porcelain floating panels | native-like Fluent spacing/chrome | headerbar and linked controls | Shared structure, renderer variant; no fake native chrome |
| Reader tabs/file navigation/menu | platform theme/control variants | platform theme/control variants | platform theme/control variants | One command model with real selection and keyboard focus |
| Board projection and persisted mode | same pure model | same pure model | same pure model | New shared product functionality |
| Inline diff, comments, checks and viewed-state | same app-owned semantics | same | same | New reader domain/evidence; host variants appearance only |

Reuse existing toolkit primitives when authorized and verified, not product UI
or unreviewed package dependencies. See the separate shared UI source audit.
Prefer actual host window decorations until custom WindowsFrame can be
verified on Windows 11; platform fonts are app-scoped and have fallback.

## Verification

Common tests exercise one-item/empty/multi-item/filtered navigation, check-lane
partition, viewport-independent explicit mode transitions, revision-scoped
viewed state and preference record round trip/fallback. Later actual-host
tests must verify equivalent focus order, labels, shortcuts, selection,
responsive behavior, persisted mode across real stop/start, no visible fake
controls, and native window behavior. No local test execution was run on this
source-only patch while disk was below the 25 GiB guard. Hosted CI remains
blocked by the organization's billing issue.

---
title: Shared review workbench contract
tags:
  - diffhive
  - spec
---

# Shared review workbench contract

Design direction: one Kanban context + primary review Reader across macOS,
Windows and Linux. Platform renderers differ in typography, controls, chrome,
surface/radius/density, not in semantic controls, state, data, command names
or review workflow. Preserve the approved macOS bright porcelain mood; the
final hybrid reference and control sheets were approved for the source implementation; runtime visual verification is pending.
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
- `ReviewViewPreferencesCodec` defines a tiny versioned local preference record (v3 includes app reduce-transparency, migrates v1 layout and v2 material),
  with safe fallback for missing/malformed/unknown versions. It deliberately
  persists no review IDs, account data, code, credentials or remote actions.
  The JVM app-owned Java Preferences adapter reads it on launch and writes only
  after explicit preference changes; the smoke path never touches storage.
  A unique disposable test node is provided for independent store-instance
  testing: `LocalPreferencesTest` reads a record back through a second store
  instance. A restart of the real application remains unverified.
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

Common tests exercise one-item/empty/multi-item/filtered/search navigation, check-lane
partition, viewport-independent explicit mode transitions, revision-scoped
viewed state and preference record round trip/fallback. Later actual-host
tests must verify equivalent focus order, labels, shortcuts, selection,
responsive behavior, persisted mode across real stop/start, no visible fake
controls, and native window behavior.

The workflow `Foundation` (`.github/workflows/ci.yml`) runs the common and JVM
tests on Linux, macOS and Windows, and on Linux it also opens the fixture
window under `xvfb-run`. See [[Build#CI]]. It proves no visual parity.


## Optional window transparency (Settings)

The same application preference is available on every Desktop host:
`SYSTEM` (follow detected OS preference), `OPAQUE`, `TRANSLUCENT`.
It requests a change to the app's chrome only when a real capability adapter is available. The reader, diff lines, comments, checks,
menus and other reading surfaces remain solid and legible. It never modifies
global OS transparency, compositor, theme or accessibility settings.

`WindowMaterialCapabilities` is a host adapter contract, not asserted support.
A host reports proven backdrop availability, whether reduced transparency or
high-contrast accessibility requires opaque chrome, and actual system material
preference. Unknown capability or accessibility is conservative opaque; a
failed activation reports unavailable and re-resolves. Explicit opaque wins.
Explicit translucent is a request, not a way to override accessibility or an
unsupported compositor; System also requires detected system preference.
The app Reduce Transparency checkbox is a local override, not an OS setting. The preference record persists the user's request, not the effective result,
so moving monitors or changing environment will not destroy their choice.
Settings should explain the effective fallback reason and keep the local
selection unchanged.

| Host | Future adapter and honest acceptance gate |
|---|---|
| macOS | Liquid Glass-inspired/native material only if the supported host API truly applies a backdrop; ordinary native window and opaque fallback otherwise. Test Reduce Transparency and Increase Contrast enabled, disabled, and unknown, actual visual material and restore across restarts. |
| Windows | Consider existing Fluent WindowsFrame/DWM Mica or Acrylic only on supported Windows, with high-contrast/transparency settings and native frame fallback. Real Win11 host must prove actual applied material, resizing, Snap Layouts and controls; older/failed DWM stays opaque. |
| Linux | GNOME/Adwaita restraint; compositor-specific support only after real detection and proof on intended Wayland/X11 configurations. Unknown compositor/accessibility remains opaque; no simulated system support. |
| Reader | Across all modes and platforms, code/diff and evidence surfaces remain solid, contrast/focus/selection and keyboard behavior unchanged; avoid placing critical text on the translucent wallpaper. |

Pure tests cover all 81 mode/capability/accessibility/system combinations,
app reduction override, fallback reasons, v1/v2 migration, v3 round trip and
noninterference with review navigation. Settings UI and JVM persistence adapter
are now implemented in source, but not yet runtime-verified. Native backdrop
activation is intentionally absent and the actual window is opaque.

## Approved control source implementation

The shared JVM control renderer provides the same semantic action, selection,
radio, checkbox, segmented choice, search and status contracts on all hosts.
It changes control corner metrics, selected/tab/focus/hover/pressed/disabled
appearance, and type according to host. SF Pro and Segoe are used if installed;
GNOME Cantarell if installed, otherwise the platform resolver. Semantic status
uses explicit labels and not color alone. Native window decorations remain
the OS's; no fake caption buttons. Shared package dependencies remain absent.

Common fixture UI includes a collapsible horizontal board, main reader with
file outline and inline row-marked synthetic note, discussion/file/check tabs,
local search, review/file navigation, and app Settings. Small window height
temporarily hides the board without writing the preference. Unavailable
provider actions remain disabled; no fake commit history, checks detail,
GitHub line anchors, approval or remote action is created. Other control-sheet
atoms/combinations are visual requirements when their actual features arrive,
not nonfunctional placeholders.

## Cloud build evidence

Reviewed source commit `d7d39fb8ed22e5ba0b119733637290b707971ea4`
was exported as a Git archive and built in an isolated Linux cloud scratch
environment on 2026-12-04, without building on the owner's Mac. Official
Gradle 9.7.0 (verified SHA-256) and Temurin JDK 21.0.13.1+2 (verified
SHA-256), isolated Gradle cache and Java Preferences root:

```text
gradle :desktop:jvmTest :desktop:compileKotlinJvm --no-daemon --console=plain
BUILD SUCCESSFUL in 1m 59s
11 actionable tasks: 11 executed
DesktopStyleTest       5 tests
LocalPreferencesTest   1 test
ReviewNavigationTest   8 tests
WindowAppearanceTest   8 tests
WorkspaceTest          6 tests
Total                 28 tests, 0 failures, 0 errors, 0 skipped
```

An independent direct Kotlin 2.4.21/JUnit4 run also passed 28 tests.
This proves Linux JVM/Compose compilation and the state/persistence tests;
it does not establish actual host GUI parity. The cloud host lacks Xvfb;
an isolated non-root authenticated dummy Xorg attempt failed to establish
local/Unix listening sockets, so the fixture window was not launched or
screenshotted. No privilege or socket bypass was used.

This is the record of one build before hosted CI could run. The workflow
`Foundation` now does the same on every push to `main`, on three systems, and
launches the fixture window on Linux: [[Build#CI]].

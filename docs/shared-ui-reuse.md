---
title: Shared UI reuse audit
tags:
  - diffhive
  - research
---

# Shared UI reuse audit (Diffhive)

Research snapshot, 2026-12-04. No shared package, dependency graph, build settings,
license, or product API is changed by this document.

## Verified sources

- [pyrlyn/packages main at 97f3980](https://github.com/pyrlyn/packages/tree/97f3980216fe87d46036c747152285eca4163df3):
  [macOS](https://github.com/pyrlyn/packages/tree/97f3980216fe87d46036c747152285eca4163df3/pyrlyn-macos),
  [Fluent](https://github.com/pyrlyn/packages/tree/97f3980216fe87d46036c747152285eca4163df3/pyrlyn-fluent),
  [Adwaita](https://github.com/pyrlyn/packages/tree/97f3980216fe87d46036c747152285eca4163df3/pyrlyn-adwaita),
  [Glass](https://github.com/pyrlyn/packages/tree/97f3980216fe87d46036c747152285eca4163df3/pyrlyn-glass).
- [Ketch main at 2a0da0e](https://github.com/pyrlyn/ketch/tree/2a0da0ea6a361e6ec5f9d3f759ce16a6bdbb78ae):
  its [settings](https://github.com/pyrlyn/ketch/blob/2a0da0ea6a361e6ec5f9d3f759ce16a6bdbb78ae/settings.gradle.kts)
  include the shared builds; [desktop build](https://github.com/pyrlyn/ketch/blob/2a0da0ea6a361e6ec5f9d3f759ce16a6bdbb78ae/desktop/build.gradle.kts)
  uses all three Glass/Fluent/Adwaita; its [theme](https://github.com/pyrlyn/ketch/blob/2a0da0ea6a361e6ec5f9d3f759ce16a6bdbb78ae/desktop/src/main/kotlin/ketch/desktop/ui/Theme.kt)
  chooses Glass on macOS, Fluent on Windows, Adwaita on Linux, Material on
  unsupported/high-contrast Windows. macOS does not use pyrlyn-macos in Ketch.
- [DTCG Ketch design token notes](https://github.com/pyrlyn/ketch/blob/2a0da0ea6a361e6ec5f9d3f759ce16a6bdbb78ae/desktop/design/README.md):
  shared brand/status/spacing/type/radius values, appearance fallbacks;
  Linux colors are currently taken from the Adwaita toolkit (not those brand
  colors), and Glass maps a second set of macOS tokens.

## Component inventory

Status **reuse** means a promising existing primitive with a compatible contract,
not that it has already been integrated or tested here. **Variant** means retain
the semantic interface but adapt the visual/layout behavior or inspect constraints.
**New** means a product-specific or missing component should stay in Diffhive.

| Diffhive need | macOS porcelain | Windows Fluent-like | Linux neutral | Classification |
|---|---|---|---|---|
| App-level font/palette | `MacTheme(colors, fonts=MacFonts(...))`, light palette | `FluentTheme(colors, fonts=FluentFonts(...))`, light/dark colors | `AdwaitaTheme(colors, fonts=AdwaitaFonts(...))`; dark-only today | variant/theme adapters |
| Primary/secondary actions | `Button`, `IconButton`, explicit enabled/description | `FluentButton` enabled parameter | `PillButton`, `FlatButton` | reuse through app-owned action contract |
| Status/check labels | `Chip`, `Status`, `StatusDot`, map app status to Tone | badges, `InfoBar` | `StatusPill`, `DotBadge` | variant, always explicit text |
| Filter/search fields | `SearchField`, `TextField`, `TextArea`, keyboard options | `SearchBox` with FocusRequester | `Entry` with FocusRequester | reuse where behavior exists |
| Sidebar/navigation | `SidebarRow(title,subtitle,tone,selected,onClick,...)`, `ListRow`, `Toolbar` | `NavItem`, `TitleBar`, `ContentLayer` | `HeaderBar`, `ActionRow`, `BoxedList` | variant, list semantic roles + independent layout |
| Context menus/confirmations | `Menu`, `MenuItem`, `Sheet` | `ContentDialog`, activity flyout | `PopoverMenu`, `AlertDialog`, `Toast` | reuse when connected to actual app state |
| Native OS chrome | retain actual decorated Compose Window; do not draw duplicate traffic lights | decorated Window first; later `WindowsFrame.attach(window,zones)` on Win11 only | decorated Window per WM first, header bar inside | variant, actual host smoke required |
| Virtual inbox list, filters, selection density | row adapters | row adapters | row adapters | new app-owned list orchestration |
| File tree, split/unified diff, line anchors, viewed indicator, check evidence and thread interaction | same semantic state | same semantic state | same semantic state | new app-owned domain/UI |
| Web responsive shell, route navigation and command interaction | not macOS chrome | not Windows chrome | not GTK chrome | new web adapter later; no target implied |

Avoid switching to Glass for the approved macOS look: its translucent panels
over wallpaper are a separate design. MacOS-Pyrlyn-UI's light palette is derived
from a dark design and opaque, so tune the app-scoped light colors to the chosen
porcelain (#2F6BFF accent) and verify contrast. Its row/toolbar dimensions are
fixed in `MacSize`; if a variant cannot be composed with the public APIs,
keep the narrow Diffhive layout rather than altering Octo's defaults.

Fluent's Win11 `WindowsFrame` uses JNA/DWM, custom hit-test zones and attaches
before first show; `available` guards Windows 11 and attach returns null on
failure. Use a real decorated native window fallback; do not claim that a
simulated title bar or a macOS host test verifies Snap Layouts/system menu.
Adwaita currently documents a dark-only look and has hardcoded white-alpha
header/hover fills. Changing only `AdwaitaColors` cannot establish a correct
light variant. Keep the neutral light Compose fallback until a supported light
palette and all hardcoded state fills are exercised.

## Fonts/accessibility

The shared themes expose `MacFonts`, `FluentFonts`, `AdwaitaFonts` with
text and mono FontFamily inputs, so app-scoped resolved OS fonts are possible.
Do not use `pyrlyn.macos.bundledFonts()` by default: it loads Inter/Roboto Mono
TTF resources. Reuse Diffhive's installed SF Pro/Segoe candidates with
platform-default fallback; Linux uses platform/fontconfig default, Web will
use browser system-ui later. Propagate the font to each toolkit's
CompositionLocal rather than override global Octo or Ketch defaults.

The current packages supply some focus/selection/description semantics, but
no actual Diffhive keyboard, screen-reader, contrast, resizing, or deep review
workflow parity follows from the component choice. Keep status text and exact
line-side semantics independent of visuals. The current common state tests
remain dependency-free.

## Dependency resolution, reproducibility, licensing

All four UI modules use Kotlin 2.4.21, Compose 1.12.2, JVM 21 (matching
Diffhive); JVM and wasmJs targets for macOS/Fluent/Adwaita. Their coordinates
are **composite substitutions, not Maven publications**:
`pyrlyn.macos:macos`, `pyrlyn.fluent:fluent`, `pyrlyn.adwaita:adwaita`,
`pyrlyn.glass:glass`. Each build needs shared-settings (and its settings
plugin) through a workspace checkout or an environment path. Fluent/Adwaita
transitively include Glass, whose build configures AGP 9.5.3, Android SDK,
iOS targets, and other setup; that must not accidentally add mandatory
mobile SDK installations to a desktop-only developer workflow.

Ketch's actual CI pins packages SHA
`cc286918bf40a71aa09dd5cfcf6497fc173d36de` (not floating main; despite a tag
comment). The packages repo also has tags 0.0.1–0.0.5, but an unpinned or
unverified tag is not a tested dependency. Prefer a reviewed exact commit
with read-only checkout, Gradle dependency substitution and explicit missing
checkout error; do not silently fall back to a Maven repository. Verify
clean consumer resolution and host prerequisites in the workflow `Foundation`
(`.github/workflows/ci.yml`) before enabling a new default. No Gradle or local SDK setup was
run in this audit.

[Packages exact-main CI](https://github.com/pyrlyn/packages/actions/runs/47158747452):
overall failure; individually the four UI library check jobs succeeded on
macOS ARM64. That is not real Windows/Linux UI parity. [Ketch exact-main
CI](https://github.com/pyrlyn/ketch/actions/runs/47158768374) passed, but the
build commands run native CLI target tests/links and release CLI smoke, not
Desktop UI tests. Ketch has separate platform-dependent Roborazzi/e2e tests;
their source and presence are not proof they ran in that CI.

No repository-level license/NOTICE was found at the reviewed packages SHA;
the only license path found is an unrelated TOML fixture. In particular,
pyrlyn-macos packages seven Inter/Roboto Mono TTF resources in its JVM
module, and no font license/NOTICE was found beside them in this tree. An app
font override does not establish that resources disappear from its dependency
distribution. Confirm organization authorization, package redistribution
terms, and required font notices/attribution with the owner before wiring
these dependencies or bundling assets. No public distribution is authorized.

## Recommended sequence

1. Keep DH01's existing standalone fixture and verified common model. The
   workflow `Foundation` checks both on Linux, macOS and Windows; no merge just
   on direct compiler evidence.
2. Confirm reuse permission/license status and review package exact SHA, then
   make a small isolated **composite dependency resolution spike** for macOS
   primitives, with pinned checkout, no global shared-library edits. Check
   actual dependency graph and resulting package resources.
3. Introduce app-owned `ReviewShell`, `ReviewAction`, `CheckBadge`,
   `ReviewRow`, `SearchInput` contracts only where useful; apply platform
   adapters and semantic colors/fonts/spacing, not copies of Ketch's product
   views. Compare the actual rendered macOS, Windows, Linux images and
   keyboard/contrast/accessible state to approved concepts.
4. Incorporate Fluent controls and native Win11 frame only after real
   Windows execution and fallback evidence, and Linux Adwaita only after a
   compatible light variant is available or the user chose dark.
5. Keep future Web tokens, responsive navigation and renderer separate from
   desktop chrome; no JS/wasm application target or web backend is added by
   this audit. The reviewed packages' wasmJs targets are potential reuse,
   not proof that Diffhive has a working web app.

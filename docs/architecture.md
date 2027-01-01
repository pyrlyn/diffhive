---
title: Architecture and functional research
tags:
  - diffhive
  - architecture
---

# Architecture and functional research

## Product boundary

Diffhive is its own cross-platform, local-first review workbench, not a Shepherd fork. The initial scope is a narrow, genuine reviewer workflow: select a PR, inspect changed files and check status, retain revision-specific viewed state. GitHub first; additional hosts only after provider capability contracts are proven.

[Shepherd (MIT)](https://github.com/schnaq/shepherd) offers a consolidated review inbox, in-app diffs, queued reviews, keyboard navigation, viewed state, local cache and optional automation. Those are useful functional reference points, but no source code, assets, screenshots, visual layout or branding from Shepherd have been reused. Our independent Compose UI starts with a compact queue and a change-evidence work area; automation or AI is explicitly outside the foundation.

## Modules and decisions

- KMP common domain/state: host/account-qualified identity, revision-specific local viewed state; deterministic immutable transition tests.
- JVM Desktop adapter: Compose UI, separate platform I/O boundary. Kotlin/Compose 2.4.21/1.12.2, Java 21 and Gradle 9.9.4 per [KMP compatibility](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) and [Compose compatibility](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html).
- Provider adapter next: pagination, rate limits, account isolation, explicit capability discovery; no credentials in app database. Separate read-only operations from explicit writes; no shell interpolation.
- Diff model next: binary/renamed/truncated file representation, anchors keyed by path, side, line and exact revision. [GitHub review comment contract](https://docs.github.com/en/rest/pulls/comments) identifies commit and diff side/line; do not send stale anchors.
- SQLite: offline cache and durable local drafts exist behind the window ([[local-storage]]); so does the outbox for reviews ([[sending-reviews]]), with remote-authoritative results. Do not send a draft until user confirms. Ambiguous network results require reconciliation, not blind retries.
- Sync between devices ([[sync-contract]]): only the user's own marks, drafts and preferences, through the shared pyrlyn protocol. Off until the user allows a kind; there is no server yet.
- Merging ([[checks-and-merge]], not in the window yet): expected head and current server policies, explicit review/confirmation, no policy bypass. Remote confirmed merge is the only completed state.
- Local editor links are future work with explicit configured paths/arguments, not arbitrary commands from PR content. No AI by default.

## Roadmap and verification

1. #2 Offline foundation: model transition tests, JVM UI compile on three hosts, actual Linux fixture window smoke.
2. #3 Read-only GitHub provider, selected repositories, API rate/pagination tests.
3. #4 Actual diff parser with golden fixtures and revision-aware anchors.
4. #5 Local encrypted credential boundary and persistent review state.
5. #6 Confirmed reviews/comments with stale head and network reconciliation.
6. #7 Check evidence and safe user-driven merge.
7. #8 Accessibility and desktop smoke/packaging.
8. #9 Additional provider and release preparation.

Each task moves only after independent passing verification. The repository is public and has no license file; the first release and the license remain owner decisions. No feature in the prototype should be mistaken for a working hosted integration.

## Platform-adaptive presentation

The approved macOS direction is bright porcelain: floating rounded panels, airy rail, restrained #2F6BFF blue. The semantic tokens and responsive workbench are shared; Windows uses tighter, flatter Fluent-inspired surfaces and a darker blue, Linux/other use neutral desktop-friendly surfaces. These are Compose adaptations, not native-widget emulation. The normal OS window decorations stay in place; no fake traffic lights or caption buttons. The same data, selection, shortcuts and access paths remain available across platform variants.

All desktop modes use one Reviews/Settings workspace, collapsible Kanban board and main Review Reader. Wide mode shows sidebar, outline/diff/discussion; medium and compact mode use horizontally scrollable lanes and file/tabs with the same commands and selection. Small window height temporarily hides the board without changing its saved mode. Diff colors have explicit +/− prefixes and status is text, not color alone. Selection uses semantic roles and keyboard navigation is handled by the window. The mockup's conversation, search, actual checks and review submission are intentionally not shown as if implemented: fixture scope remains unchanged. Windows/Linux visual validation and true accessibility audits remain later work.

The shared semantic token structure is host-independent; the desktop host selects one profile at its adapter. A future Web renderer can provide its own profile and responsive navigation, use system/browser typography, and omit native window chrome while retaining common interaction and state. No Web target or browser compatibility is claimed by the current Desktop preview.

UI font choice is platform-specific: use installed SF Pro Text/SF Pro on macOS or Segoe UI Variable Text/Segoe UI on Windows when available; otherwise use Compose’s platform default resolver. Linux uses installed Cantarell when available, otherwise the system/fontconfig default. No Apple/Microsoft fonts are bundled; code retains a platform monospace family. Web will use the browser system-ui fallback. Actual glyph and scaling validation on all hosts is still required.

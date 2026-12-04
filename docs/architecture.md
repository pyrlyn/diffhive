# Architecture and functional research

## Product boundary

Diffhive is its own cross-platform, local-first review workbench, not a Shepherd fork. The initial scope is a narrow, genuine reviewer workflow: select a PR, inspect changed files and check status, retain revision-specific viewed state. GitHub first; additional hosts only after provider capability contracts are proven.

[Shepherd (MIT)](https://github.com/schnaq/shepherd) offers a consolidated review inbox, in-app diffs, queued reviews, keyboard navigation, viewed state, local cache and optional automation. Those are useful functional reference points, but no source code, assets, screenshots, visual layout or branding from Shepherd have been reused. Our independent Compose UI starts with a compact queue and a change-evidence work area; automation or AI is explicitly outside the foundation.

## Modules and decisions

- KMP common domain/state: host/account-qualified identity, revision-specific local viewed state; deterministic immutable transition tests.
- JVM Desktop adapter: Compose UI, separate platform I/O boundary. Kotlin/Compose 2.4.21/1.12.2, Java 21 and Gradle 9.7.0 per [KMP compatibility](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) and [Compose compatibility](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html).
- Provider adapter next: pagination, rate limits, account isolation, explicit capability discovery; no credentials in app database. Separate read-only operations from explicit writes; no shell interpolation.
- Diff model next: binary/renamed/truncated file representation, anchors keyed by path, side, line and exact revision. [GitHub review comment contract](https://docs.github.com/en/rest/pulls/comments) identifies commit and diff side/line; do not send stale anchors.
- SQLite later: offline cache, durable local drafts/outbox, remote-authoritative results. Do not send a draft until user confirms. Ambiguous network results require reconciliation, not blind retries.
- Future merge: expected head and current server policies, explicit review/confirmation, no policy bypass. Remote confirmed merge is the only completed state.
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

Each task moves only after independent passing verification. This repo is private; public release and licensing choices remain owner decisions. No feature in the prototype should be mistaken for a working hosted integration.

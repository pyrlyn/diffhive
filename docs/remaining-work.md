---
title: Remaining work
tags:
  - diffhive
  - reference
---

# Remaining work

State as of 2026-12-31: Diffhive is an offline desktop preview that runs on synthetic data. CI is
green on `main`. There is no release and no license yet. The order below follows
[[architecture#Roadmap and verification]]; the full scope is in the issues, and
[#1](https://github.com/pyrlyn/diffhive/issues/1) is the overview.

## P1: needed for a usable app

- [ ] **Read-only GitHub provider (DH02).** Show real pull requests of selected repositories.
  Done when paging and rate limits are tested and the inbox no longer needs the fixture.
  Source: [#3](https://github.com/pyrlyn/diffhive/issues/3).

## P2: planned scope

- [ ] **Diff engine and navigation (DH03).** Done when real diffs are parsed with golden tests and
  comments keep their place across revisions.
  Source: [#4](https://github.com/pyrlyn/diffhive/issues/4).
- [ ] **Local storage and credentials (DH04).** Viewed state is kept in memory only today. Done
  when it survives a restart and credentials are stored safely.
  Source: [#5](https://github.com/pyrlyn/diffhive/issues/5).
- [ ] **Reviews and comments (DH05).** Done when a confirmed review reaches the provider and stale
  heads are handled. Source: [#6](https://github.com/pyrlyn/diffhive/issues/6).
- [ ] **Checks and merge readiness (DH06).** Done when check results are shown and a merge happens
  only on the user's action. Source: [#7](https://github.com/pyrlyn/diffhive/issues/7).
- [ ] **Desktop quality and accessibility (DH07).** Done when Windows, Linux and macOS are checked
  by eye and with accessibility tools, and packages are built.
  Source: [#8](https://github.com/pyrlyn/diffhive/issues/8).
- [ ] **Second provider and release readiness (DH08).** Done when the provider boundary is proven
  and a license and release path are chosen.
  Source: [#9](https://github.com/pyrlyn/diffhive/issues/9).
- [ ] **Sync contract and offline outbox (DH09).** Done when the contract is written and tested
  without a backend. Source: [#12](https://github.com/pyrlyn/diffhive/issues/12).

## P3: polish

- [ ] **Correct outdated statements.** [[architecture]] calls the repository private;
  [[review-reader-contract]] and [[shared-ui-reuse]] say that hosted CI is blocked. Done when the
  three notes match the current state.

## In progress

- The offline foundation (DH01, [#2](https://github.com/pyrlyn/diffhive/issues/2)) is merged; its
  issue is still open.
- [#20](https://github.com/pyrlyn/diffhive/pull/20): adds a Sonar step by hand to a workflow that
  is generated from CUE; needs to be redone there or closed.

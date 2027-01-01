---
title: Overview
tags:
  - diffhive
  - overview
---

# Overview

Diffhive is a local-first, keyboard-driven desktop workspace for reviewing pull requests across
repositories. It is built with Kotlin Multiplatform and Compose for Desktop and targets macOS,
Windows and Linux from one code base. It is meant for reviewers who work through a queue of pull
requests and want to inspect changed files, see check status and keep track of what they have
already viewed.

## Current state

> [!warning] Offline preview
> The application shows three synthetic pull requests built into the code. It uses no network,
> no credentials and no remote writes. Nothing in the preview is a working hosted integration.

What works today:

- A review queue with a text search and an All / Passing / Needs attention filter.
- A collapsible board that groups the filtered queue into lanes by check state: failing, pending,
  unknown and passing.
- A reader with Review, Files, Checks and Discussion tabs, a file outline, a synthetic diff with
  `+` and `−` prefixes and one synthetic note.
- A "viewed" mark per file, scoped to the review revision. It lives in memory only and is lost
  when the application closes.
- Keyboard navigation between reviews and files.
- A Settings screen for the board mode and the requested window appearance. These two
  preferences are saved locally through Java Preferences.
- Platform-specific colours, corner radii, spacing and UI font for macOS, Windows and Linux.

What is not implemented, according to the [README](../README.md) and [[architecture]]:

- GitHub integration in the window. The provider that reads the open pull requests of selected
  repositories exists ([[Modules#GitHubInbox.kt]]), but only the command line uses it
  ([[Usage#Read the GitHub inbox once]]). There is no other provider; [[host-adapters]] says what one needs.
- A persistent cache and persistent review state in the window. The storage for it exists
  ([[local-storage]]).
- A real diff parser and revision-aware line anchors.
- Inline reviews, comments, approval and merge actions. The "Approve", "Request changes",
  "New review" and "Fetch" buttons are shown disabled.
- Native window translucency. The setting is stored, but the window always stays opaque because
  no host capability adapter exists. See [[review-reader-contract#Optional window transparency (Settings)]].

The planned order of work is the roadmap in [[architecture#Roadmap and verification]].

## Related projects

The build depends on no other pyrlyn project. [[shared-ui-reuse]] examines the shared UI
libraries in `pyrlyn/packages` as possible future dependencies; none of them is wired in.
[`renovate.json`](../renovate.json) extends the shared Renovate configuration from
`pyrlyn/.github`.

## License

No license file is present. [[architecture]] states that licensing is an owner decision.

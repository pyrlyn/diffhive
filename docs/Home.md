---
title: Diffhive documentation
tags:
  - diffhive
  - moc
---

# Diffhive documentation

Diffhive is a local-first, keyboard-driven desktop workspace for reviewing pull requests. The
current code is an offline preview that runs on synthetic data. Start with [[Overview]].

## Understand the project

- [[Overview]]: what Diffhive is, what the preview does today and what is planned.
- [[architecture|Architecture and functional research]]: product boundary, module decisions,
  roadmap and platform-adaptive presentation.
- [[remaining-work|Remaining work]]: open tasks by priority, with links to the issues.
- [[Modules]]: the Gradle module, its source sets, the main types and how state flows.

## Contracts and research

- [[review-reader-contract|Shared review workbench contract]]: state, persistence, navigation and
  window-transparency rules that every renderer must keep.
- [[local-storage|Local storage]]: what is kept on the computer, for how long, and how the tables change.
- [[sending-reviews|Sending reviews]]: how a review is confirmed, sent once and found again.
- [[checks-and-merge|Checks and merging]]: what blocks a merge, and when it counts as done.
- [[sync-contract|Sync contract]]: what may move between the user's devices, and by which rules.
- [[host-adapters|Host adapters]]: what a code host has to offer, and how one is added.
- [[accessibility|Accessibility]]: contrast, shortcuts and spoken names, and what is not checked yet.
- [[release-readiness|Release readiness]]: what is missing for a first package, and who decides it.
- [[shared-ui-reuse|Shared UI reuse audit]]: which shared pyrlyn UI packages could be reused, and
  what blocks that today.

## Work with the code

- [[Build]]: toolchain, Gradle tasks and what CI runs.
- [[Usage]]: running the preview, keyboard shortcuts, the screen and local settings.

## Root files

- [README](../README.md): project page and run instructions.
- [Roadmap](https://github.com/pyrlyn/diffhive/issues/1): tracked as a GitHub issue.

---
title: Release readiness
tags:
  - diffhive
  - reference
---

# Release readiness

What stands between the code and a first package, as of 2027-01-01. Nothing here is a release: no
package, tag or download exists, and none may be made without the owner's approval.

## Decisions only the owner can make

| Decision | Why it blocks |
| --- | --- |
| The license of Diffhive | There is no license file, so nobody may use or redistribute the code |
| Who signs for macOS and Windows | Both need a certificate in the owner's name; macOS also asks Apple for a notarization |
| Where packages are offered | The download page, the updates and the checks of a download depend on it |
| The name of the publisher and the id of the app | Both end up in every package, and changing them later breaks updates |
| Which host comes second | [[host-adapters]] says what it has to provide |

## Packaging

[`desktop/build.gradle.kts`](../desktop/build.gradle.kts) names only the main class. Missing:

- the `nativeDistributions` block: formats, package name, version, description and vendor;
- an icon per system. `assets/` has the logo as SVG only;
- a version of the app. The build sets none;
- a list of the Java modules the packaged app needs. A packaged app has only the named ones, and
  `java.sql`, `java.net.http` and `java.prefs` are used outside `java.base`.

Each package is built on its own system, so a release needs the macOS and Windows runners that CI
already has.

## Signing

No signing is set up, and the repository holds no certificate or key. Keep it that way: they belong in
the secrets of the release environment, which a pull request cannot read.

## Licenses of what is shipped

Read from the published metadata of each dependency:

| Dependency | License |
| --- | --- |
| Compose Multiplatform 1.12.2 (runtime, foundation, UI) and Material 3 | Apache 2.0 |
| Kotlin standard library 2.4.21 | Apache 2.0 |
| kotlinx-serialization-json 1.13.0, kotlinx-coroutines-swing 1.10.2 | Apache 2.0 |
| sqlite-jdbc 3.54.1.0 | Apache 2.0, with a second license text for code from an older project |

None of them stands against a closed or an open license, but each wants its text and notices in the
package. Not checked yet:

- the full list with all indirect dependencies, which needs the real Compose build;
- Skia, which Compose brings as a native library, and the Java runtime inside the package. Both have
  terms of their own.

## Before the first package

- [ ] The license is chosen and added, and the third-party notices are generated from the real build.
- [ ] The window uses a real host. Today it shows only synthetic reviews ([[Overview#Current state]]).
- [ ] Credentials are in the secure storage of the system ([[local-storage]]).
- [ ] One package per system installs, starts, updates and is removed on a clean computer.
- [ ] Keyboard, contrast and screen readers are checked on each system
  ([#8](https://github.com/pyrlyn/diffhive/issues/8)).
- [ ] From then on a step in `SCHEMA` is never edited, because files with it exist.

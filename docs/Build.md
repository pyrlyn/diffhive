---
title: Build and test
tags:
  - diffhive
  - guide
---

# Build and test

## Toolchain

| Tool | Version | Source |
| --- | --- | --- |
| JDK | 21 | `jvmToolchain(21)` in [`desktop/build.gradle.kts`](../desktop/build.gradle.kts) |
| Gradle | 9.9.4 | [README](../README.md) and [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) |
| Kotlin Multiplatform plugin | 2.4.21 | `desktop/build.gradle.kts` |
| Compose Multiplatform plugin | 1.12.2 | `desktop/build.gradle.kts` |
| kotlinx-serialization-json | 1.13.0 | `desktop/build.gradle.kts` |
| kotlinx-coroutines-swing | 1.10.2 | `desktop/build.gradle.kts` |
| sqlite-jdbc | 3.54.1.0 | `desktop/build.gradle.kts` |
| Compose UI test (`ui-test-junit4`, tests only) | 1.12.2 | `desktop/build.gradle.kts` |

> [!note] No Gradle wrapper
> The repository has no `gradlew`. Use an installed Gradle 9.9.4.

[`gradle.properties`](../gradle.properties) limits Gradle to 2 GB of heap and two workers.
Plugins and dependencies are resolved from the Gradle Plugin Portal, Maven Central and Google
([`settings.gradle.kts`](../settings.gradle.kts)).

## Commands

Run the application:

```sh
gradle :desktop:run
```

Run the tests (common and JVM tests both run on the JVM target):

```sh
gradle :desktop:jvmTest
```

Compile only:

```sh
gradle :desktop:compileKotlinJvm
```

Open the window, print a marker line and exit:

```sh
gradle :desktop:run --args=--window-smoke
```

Read the configured GitHub inbox once, without a window ([[Usage#Read the GitHub inbox once]]):

```sh
gradle :desktop:run --args=--inbox-smoke
```

CI does not run it, because it needs a token. The tests use a local HTTP server instead.

There is no lint or formatting task configured.

## CI

The workflow `Foundation` in `.github/workflows/ci.yml` runs on pull requests and on pushes to
`main`, on an Ubuntu runner first and, once that passed, on macOS and Windows runners, with
Temurin JDK 21 and Gradle 9.9.4:

1. `gradle :desktop:jvmTest :desktop:compileKotlinJvm --no-daemon` on all three systems.
2. On Linux only, the window smoke run under `xvfb-run` with a 160 second timeout. The step
   passes when the output contains the line `DIFFHIVE_FIXTURE_WINDOW_SHOWING`.

A pull request starts it once, when it is opened or marked ready for review. Drafts and later
pushes start nothing; comment `/ci` on the pull request to run it for the last commit.

Dependency updates are proposed by Renovate ([`renovate.json`](../renovate.json)).

The test files are listed in [[Modules#Tests]]. Running the application is described in
[[Usage]].

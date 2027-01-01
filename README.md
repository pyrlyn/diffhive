> [!WARNING]
> **In development.** This project has no stable release yet.

<h1><picture><source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg"><img src="assets/logo.svg" width="32" height="32" align="absmiddle" alt=""></picture> Diffhive</h1>

Local-first, keyboard-driven desktop workspace for reviewing pull requests across repositories.

The initial offline preview uses synthetic data only. The window has no GitHub integration, persistent cache, real diff parsing, inline reviews or merge actions: they are **not implemented**. It uses no network, credentials, AI services or remote writes. The read-only GitHub inbox behind it exists and can be tried [from the command line](docs/Usage.md#read-the-github-inbox-once); the window does not show it yet.

## Run the preview

JDK 21 and Gradle 9.9.4:

```sh
gradle :desktop:run
gradle :desktop:jvmTest
```

Use Ctrl/Command+J and K to move through the filtered review queue,
Ctrl/Command+Left and Right to navigate files, and Ctrl/Command+I to toggle the board.
While the search field is focused, the key combinations that edit text stay with the field.
Select a fixture file and mark it viewed locally. The same Kanban/Review Reader
structure adapts across desktop themes; fixture discussion is explicitly synthetic
and approval/fetch actions are disabled until a real provider exists.

Settings saves board mode and requested appearance locally in an app-specific
Java Preferences record. Native translucency is not yet connected, so the
preview remains opaque even when Translucent is requested. No OS settings are
modified. The window smoke mode does not touch local preferences.

[Shared reader contract](docs/review-reader-contract.md) · [Shared UI reuse research](docs/shared-ui-reuse.md)

[Roadmap](https://github.com/pyrlyn/diffhive/issues/1) · [Research and architecture](docs/architecture.md)

[Documentation home](docs/Home.md)

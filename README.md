# Diffhive

Local-first, keyboard-driven desktop workspace for reviewing pull requests across repositories.

The initial offline preview uses synthetic data only. GitHub integration, persistent cache, real diff parsing, inline reviews and merge actions are **not implemented**. No network, credentials, AI services or remote writes are used by this preview.

## Run the preview

JDK 21 and Gradle 9.7.0:

```sh
gradle :desktop:run
gradle :desktop:jvmTest
```

Use Ctrl/Command+J and K to move through the filtered inbox. Select a file and mark it viewed locally.

[Roadmap](https://github.com/pyrlyn/diffhive/issues/1) · [Research and architecture](docs/architecture.md)

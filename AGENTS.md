# AGENTS.md

If an AGENTS.md or CLAUDE.md exists higher in the tree, follow it too; on conflict, ask the creator.

## Organization rules

Follow the [pyrlyn organization rules](https://github.com/pyrlyn/.github/blob/main/docs/Home.md),
including the [Kotlin and Gradle engineering profile](https://github.com/pyrlyn/.github/blob/main/docs/profiles/kotlin.md)
and [CUE-generated CI profile](https://github.com/pyrlyn/.github/blob/main/docs/profiles/ci-cue.md).
Keep the repository-specific rules below; ask the creator about conflicts rather than overriding
mandatory organization rules.

## What this repo is

Diffhive is a local-first, keyboard-driven desktop workspace for reviewing pull requests, built
with Kotlin Multiplatform and Compose for Desktop. The window is an offline preview on synthetic
data. A read-only GitHub inbox provider exists behind it and is reachable only with
`--inbox-smoke`; no stored credentials exist. Local storage, sending of reviews and merging exist
too, but nothing in the window calls them. Test a remote write only against `FakeGitHub`, never a
real host. The build has one Gradle module, `:desktop`.

| Path | Role |
| --- | --- |
| `desktop/src/commonMain/` | Platform-independent state, navigation and appearance rules |
| `desktop/src/jvmMain/` | Compose desktop UI, shared controls, local preferences |
| `desktop/src/commonTest/`, `desktop/src/jvmTest/` | Tests |
| `docs/` | Documentation vault, starts at `docs/Home.md` |

## Documentation

Docs and specs are kept in Obsidian format. The repository root is the vault (`.obsidian/`);
notes live in `docs/` and start from `docs/Home.md`.

- Follow the [organization Markdown and Obsidian rules](https://github.com/pyrlyn/.github/blob/main/docs/markdown-vault.md).
- Link notes with wiki-links (`[[Note]]`, `[[Note#Heading]]`, `[[Note|text]]`) and embed with
  `![[file]]`. Use Markdown links only for URLs and for source files and folders.

## CI workflows

Use the repository's CUE package in `ci/cue` with shared rules from [pyrlyn/ci](https://github.com/pyrlyn/ci).
The generated outputs are `.github/workflows/*.yml`. The local commands are:

```bash
bash ci/cue/gen.sh         # write the workflows
bash ci/cue/gen.sh check   # fail when they differ
bash ci/cue/gen.sh update  # take the newest pyrlyn/ci, then write them
```

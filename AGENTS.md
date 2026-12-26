# AGENTS.md

If an AGENTS.md or CLAUDE.md exists higher in the tree, follow it too; on conflict, ask the creator.

## What this repo is

Diffhive is a local-first, keyboard-driven desktop workspace for reviewing pull requests, built
with Kotlin Multiplatform and Compose for Desktop. The current code is an offline preview on
synthetic data: no provider, network access, credentials or remote writes exist yet. The build
has one Gradle module, `:desktop`.

| Path | Role |
| --- | --- |
| `desktop/src/commonMain/` | Platform-independent state, navigation and appearance rules |
| `desktop/src/jvmMain/` | Compose desktop UI, shared controls, local preferences |
| `desktop/src/commonTest/`, `desktop/src/jvmTest/` | Tests |
| `docs/` | Documentation vault, starts at `docs/Home.md` |

## Documentation

Docs and specs are kept in Obsidian format. The repository root is the vault (`.obsidian/`);
notes live in `docs/` and start from `docs/Home.md`.

- Every note starts with YAML frontmatter: `title` and `tags` (the repository name plus the note
  type: `moc`, `overview`, `architecture`, `module`, `guide`, `reference`, `spec`, `research` or
  `adr`).
- Link notes with wiki-links (`[[Note]]`, `[[Note#Heading]]`, `[[Note|text]]`) and embed with
  `![[file]]`. Use Markdown links only for URLs and for source files and folders.
- Every new note is linked from `docs/Home.md` or from a note it links to. No orphan notes and no
  broken wiki-links.
- `README.md`, `AGENTS.md`, `CONTRIBUTING.md`, the changelog and the plan files stay plain GitHub
  Markdown.
- A change that alters behavior a note describes updates that note in the same pull request.

## CI workflows

`.github/workflows/*.yml` are generated from the CUE package in `ci/cue`, which takes the shared
rules from [pyrlyn/ci](https://github.com/pyrlyn/ci). Edit the CUE, never the YAML:

```bash
bash ci/cue/gen.sh         # write the workflows
bash ci/cue/gen.sh check   # fail when they differ
bash ci/cue/gen.sh update  # take the newest pyrlyn/ci, then write them
```

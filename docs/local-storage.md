---
title: Local storage
tags:
  - diffhive
  - spec
---

# Local storage

What Diffhive keeps on the computer about reviews, and the rules for it. The code exists and is
tested; the window does not open it yet, so the preview still forgets its state.

## Parts

| Part | Role |
| --- | --- |
| `SqlDatabase` (common) | One connection: statement, query, transaction. The only part that differs between platforms. |
| `migrate` and `SCHEMA` (common) | The tables and the steps between their versions |
| `WorkspaceStore` (common) | All reads and writes of the app |
| `SyncStore` (common) | What waits for the sync server ([[sync-contract]]); no other code has SQL |
| `JdbcDatabase`, `LocalStorage` (JVM) | SQLite through `sqlite-jdbc`, the place of the file, opening it |

> [!note] Why not Room
> Issue #5 prefers Room Multiplatform. Room is published only in Google's Maven repository, and the
> machine where this was written cannot reach it, so Room with Kotlin 2.4.21 was not tested. The
> rest of the app sees only `WorkspaceStore`, so Room can take the place of what is below it.

## What is stored

Every table hangs on an account (host and login), so nothing of one account is read for another.

- Repositories: when each was last read in full, and whether the host had more.
- Reviews: the fields of `ReviewItem` with the last known check state. A review that left the
  inbox stays, unlisted, because a mark or a draft may belong to it.
- Viewed marks, by revision and path.
- Diffs, by revision: the names and the rows as the host sent them, parsed again when read.
- Comments the host has, replaced as a whole by every read.
- Drafts of the user, by revision. Saving one sends nothing.
- Sync, when the user allowed it: the newest state of each record on the server and the changes it
  does not have yet.
- Submissions: what was confirmed and sent, and whether the host has it ([[sending-reviews]]).

There is no column for a token or a password. Credentials belong in the secure storage of the
system, which is not built yet.

## Rules

- A change is one transaction. A read of the inbox is saved whole or not at all.
- Saving a read and `Workspace.refreshed` give the same inbox. A repository that could not be read
  keeps what it had, so without a network the last inbox is still there, read-only.
- A mark or a draft of another revision is never shown as one of the current revision.
- A row that makes no sense is left out and counted. An unknown check state reads as unknown, and a
  diff with one unreadable file reads as not cached.
- `cleanUp` removes reviews that left the inbox more than 90 days ago, but none with a draft or a
  submission without a result. All diffs together stay under
  256 MB; the ones used longest ago go first. Only the user deletes a draft, by itself or with the
  account.
- `deleteAccount` removes everything below the account and overwrites it in the file.

## The file

`workspace.db` in the folder the system has for it, which only the user may enter:

| System | Folder |
| --- | --- |
| macOS | `~/Library/Application Support/Diffhive` |
| Windows | `%LOCALAPPDATA%\Diffhive` |
| Linux and other | `$XDG_DATA_HOME/diffhive`, or `~/.local/share/diffhive` |

The file is not encrypted. A damaged file, one of another program and one of a newer version are
left as they are; the app then works without local storage.

## Changing the tables

Add a `Migration` with the next version to `SCHEMA` and never edit a released one. All steps run in
one transaction, so a step that fails leaves the old version with its data. A step keeps the rows
that are there.

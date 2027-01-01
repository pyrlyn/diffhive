---
title: Sync contract
tags:
  - diffhive
  - spec
---

# Sync contract

How the user's own data would move between the user's devices. There is no server for it, no client
is wired in and nothing in the window turns it on. What exists is the contract, the local side of it
(`SyncStore`) and tests against a server in memory.

## What is synced

| Kind | What it is | When two devices disagree |
| --- | --- | --- |
| `viewed` | A mark on one file at one revision | The newest change holds |
| `draft` | Text the user wrote and has not sent to the host | Both texts are kept, see below |
| `preferences` | How the user likes the window | The newest change holds |

Everything the host sent stays out: titles, descriptions, diffs, comments and check results. Each
device reads them from the host with its own credential. Credentials are never synced.

> [!warning] What leaves the computer
> A mark names the host, the account, the repository, the pull request, the revision and the path of
> the file, also for a private repository. A draft has its text besides, which may quote code. The
> server could read both, because the payload is not encrypted. So every kind is off until the user
> allows that kind, and the question has to say this.

Syncing a draft never sends it to the host. That still needs its own confirmation
([[sending-reviews]]).

## The shared protocol

pyrlyn already has a sync protocol with typed Kotlin clients: `pyrlyn.sync.v1` in
[pyrlyn-sync](https://github.com/pyrlyn/packages/tree/main/pyrlyn-sync). Diffhive uses it instead of
a second one. It brings what issue #12 asks of the transport: gRPC, a cursor, versions, tombstones,
repeatable changes, retry with backoff, deadlines and bearer tokens.

Only the payloads are Diffhive's own:
[`proto/pyrlyn/diffhive/v1/review.proto`](../proto/pyrlyn/diffhive/v1/review.proto). Fields are only
added; a field number is never used again.

`SyncStore` has the methods that client asks of an app (`LocalStore`), with Diffhive's types:

| `LocalStore` | `SyncStore` |
| --- | --- |
| `limits`, `setLimits` | `allow`, `disallow`, `status` |
| `cursor` | `cursor` |
| `savePage` | `savePage` |
| `finishResync` | `finishFullReading` |
| `pending` | `pending` |
| `savePush` | `savePush` |
| `reject` | `refuse` |

> [!note] Not connected yet
> The shared client is built for Kotlin/Native only, and Diffhive runs on the JVM. It needs a JVM
> target first. Then a small adapter turns the generated messages into `SyncRecord` and
> `SyncMutation`.

## Rules of the local side

1. **One transaction.** A mark or a draft and its entry in the outbox are saved together or not at
   all.
2. **Nothing twice.** Each change has an id of its own, and a repeated one has the same id and
   content. A change made while an earlier one has no answer follows it, and does not replace it.
3. **Only the last state.** A change that was never handed out is replaced by the next one. A draft
   that was written and deleted without a network never leaves the computer.
4. **Order does not matter.** Each record has a version that only grows, and an older state is
   ignored, also one that arrives after the deletion.
5. **The server decides.** A record from the server waits while a change from here has no answer.
6. **Accounts stay apart.** A record belongs to one account on one host. No content is stored for an
   account that is not connected on this device; when it is connected, everything is read again.
   Another sync account starts from nothing.
7. **Nothing from a newer app is touched.** A record that cannot be read is left out. A version that
   adds a kind clears the cursor in its migration, so that it reads those records then.

### Drafts

Text the user wrote is never dropped by sync:

- Changed on two devices: both texts are kept. The draft the user is writing in stays as it is and
  becomes a new record; the other text appears beside it.
- Changed here and deleted there, or the other way round: the text stays.
- Sent to the host: the draft is deleted on all devices, unless it was changed meanwhile.

### When the server refuses the cursor

A server forgets deletions after a while. The device then reads everything again. What the server no
longer has is deleted here as well, except a change that waits. The text of a draft stays on this
device alone until it is changed.

## State to show

`SyncStatus` has the allowed kinds, how many records wait, how many changes the server will never
take, when the last round finished, and why the last one did not: offline, sign in again, no space
left, or app too old.

## Limits

- `SyncNames.digest` and the record ids follow the other products: the SHA-256 of the identity. It
  keeps names out of the ids, but the payload has them.
- A review that [[local-storage]] removed after 90 days loses its marks here. They stay on the
  server and do not come back by themselves.

## Open decisions

- Whether viewed marks of private repositories may be synced without encryption by the user's own
  key.
- Which limits and which price the sync of Diffhive has.
- When the shared client gets a JVM target.

No live server or hosting is part of issue #12 until the architecture is reviewed.

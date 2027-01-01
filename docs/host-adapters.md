---
title: Host adapters
tags:
  - diffhive
  - spec
---

# Host adapters

What a code host has to offer before Diffhive can use it. GitHub is the only host with an adapter.
The window does not use `HostConnection` yet.

## The contract

A `HostConnection` is one account on one host. An adapter builds it from the parts its host has:

| Part | Needed | What it does |
| --- | --- | --- |
| `InboxProvider` | yes | Reads the open reviews of the selected repositories |
| `CommentReader` | no | Reads the line comments of a review |
| `ReviewPart` | no | Sends confirmed reviews and replies ([[sending-reviews]]) |
| `MergePart` | no | Reads the merge evidence, and merges when there is a `Merger` ([[checks-and-merge]]) |

`HostConnection.capabilities` follows from these parts, so an adapter cannot claim a thing it did not
give. The window offers only what is in there. A missing part is refused with
`InboxFailure.Unsupported` before anything is sent.

| Capability | GitHub | Without it |
| --- | --- | --- |
| `nestedOwners` | no | A repository below several groups, such as `group/team/app`, is refused |
| `comments` | yes, with local storage | No comments are shown |
| `verdicts` | comment, approve, request changes | Only the listed verdicts are offered |
| `lineComments` | yes | A review has only its text |
| `replies` | yes | Threads are read-only |
| `mergeEvidence` | yes | No checks and no merge rules |
| `merge` | yes | The evidence is shown without a button |

On GitHub, sending also needs local storage and a connection that may write; merging needs the latter.

`lineComments` means that the host takes a review with all its line comments or none of it. A host that
takes them one by one does not have it: a lost answer in the middle would leave half a review.

## Rules for every adapter

1. The account of the credential is confirmed before every read and every write. Another account reads
   nothing and sends nothing.
2. Answers carry the host's own spelling of account, owner and name. `HostConnection` refuses an answer
   from another host or account, a review of another repository and a comment of another review.
3. A failed or partial read is a failure, never a shorter list.
4. New commits since the user looked stop a review and a merge.
5. A write is sent once. When the answer is unclear, the result is `Uncertain` and only a read settles it.
6. Errors carry no credential and no text of the host.

`HostContractTest` checks the rules that hold for any host. It runs against GitHub on the loopback
address and against a made-up host with nested groups, two verdicts, no line comments and no merging.

## Adding a host

1. Write the adapter in files of its own, and give only the parts that pass.
2. Add a subclass of `HostContractTest` with a fake of that host on the loopback address.
3. Add tests for what is special about the host: pages, rate limits, lost answers.
4. Fill in a column above.

Which host comes second is the owner's decision. What to settle for GitLab before the code:

- Its review threads have text ids, while `RemoteComment.id` is a number. The number of the first note
  can stand for the thread, and the adapter finds the thread again.
- The position of a line comment there needs the base, the start and the head commit, so the adapter has
  to read them with the review.

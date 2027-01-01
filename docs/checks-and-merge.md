---
title: Checks and merging
tags:
  - diffhive
  - spec
---

# Checks and merging

When Diffhive calls a pull request ready, and how it merges one. The model and the GitHub side exist
and are tested against a local server; the window has no button for them yet.

## Checks

`GitHubMerge.checks` reads the check runs and the older commit statuses of one exact commit.

| Result on GitHub | State |
| --- | --- |
| success | passing |
| failure, error, timed out, cancelled, action required, startup failure | failing |
| queued, in progress, waiting, requested, pending | pending |
| neutral, skipped, stale and any word that is not known | unknown |

One failing check makes the whole failing, then one pending check makes it pending. It is passing
only when at least one check passed and the list is complete. Unknown never reads as passing.

## What blocks a merge

`MergeEvidence.blockers` gives every reason at once, and there is no way around one:

- merged or closed already, or a draft;
- a head other than the revision the user looked at;
- conflicts;
- a rule of the repository that is not met, or a branch that is behind and has to be updated;
- a failing or a pending check, also when GitHub does not require it;
- no merge method that the repository allows;
- anything GitHub has not worked out yet.

An administrator may be able to merge against the rules on GitHub. Diffhive stops at the same rules
for everyone and never asks for an exception.

A repository without any check is not blocked. `MergePreview.unproven` is true then, and the
confirmation has to say that no check vouches for the revision.

## Merging

1. The user confirms a preview with the pull request, the revision and the method. One confirmation is
   for one pull request.
2. The evidence is read again. Anything that changed for the worse stops it, and nothing is sent.
3. One request goes out with the exact revision. GitHub refuses it when the head moved.
4. The pull request is read again. Only its own word makes it merged, not the answer to the request.

An unclear answer gives `Uncertain`. Confirming again is safe, because GitHub merges a pull request
once. If somebody else merged another revision meanwhile, the result says so.

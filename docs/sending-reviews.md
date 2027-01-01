---
title: Sending reviews
tags:
  - diffhive
  - spec
---

# Sending reviews

How a review or a reply leaves the computer. The model and the GitHub side exist and are tested
against a local server; the window has no button for them yet.

## Rules

1. **Drafts are local.** A pending review is a set of drafts in [[local-storage]]. Nothing is saved as
   a pending review on GitHub.
2. **One confirmation, one submission.** `prepareReview` and `prepareReply` give a preview with
   everything that will be sent: host, account, revision, verdict, text and line comments. Only
   `confirm()` on that preview makes something that can be sent.
3. **Only what the user saw.** All drafts must be of the shown revision. Right before sending, the
   account of the token and the head of the pull request are read again. Another account or new
   commits stop it. GitHub also gets the exact commit, so a commit that arrives in that moment does
   not take the review.
4. **Written down before it is sent.** One submission per review can be open, in all windows together. One
   that another window started while this one asked the host makes this press `Busy` too.
   A second press finds it open and sends nothing.
5. **Never repeated by itself.** When the answer is lost, the submission stays open and is looked up.

## After sending

| Answer | Result |
| --- | --- |
| Accepted | `Sent`. The drafts are removed, except one that was changed in the meantime. |
| Refused (3xx, 4xx) | `NotSent`. The drafts stay. |
| None, 408, 5xx or unreadable | Looked up at once, then `Sent` or `Uncertain` |

`check` looks for the open submission and only reads. It also settles one that was left open by a
stop of the app, so call it at the start and when the user asks.

GitHub has no key that makes a repeated request harmless. A submission is found by its content:
account, commit, verdict, text and line comments, or thread and text for a reply. Equal ones that
were there before are written down first and not mistaken for it. Nothing is added to the user's text.

It counts as not sent only when it is still missing two minutes after it was sent. The user may then
confirm it again.

## Limits

- GitHub asks for a text with "comment" and "request changes", so line comments alone are refused
  here before they are sent.
- A verdict on one's own pull request is refused here, as GitHub does.
- With more than 1,000 reviews or comments on one pull request, nothing is sent, since a lost answer
  could not be settled.
- The answer of GitHub to a refused review is not shown in detail yet, only its status.
- Resolving a thread needs the GraphQL API and is not built.

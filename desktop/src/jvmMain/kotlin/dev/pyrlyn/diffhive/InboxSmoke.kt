package dev.pyrlyn.diffhive

import kotlinx.coroutines.runBlocking

/**
 * Reads the configured inbox once without opening a window. It prints counts and failure kinds only:
 * no account, title, author or token. Returns the exit code of the process.
 */
internal fun runInboxSmoke(settings: GitHubSettings, print: (String) -> Unit): Int {
    val connection = when (settings) {
        GitHubSettings.Off -> {
            print("DIFFHIVE_INBOX_SMOKE not configured: set ${GitHubSettings.TOKEN} and ${GitHubSettings.REPOSITORIES}")
            return 2
        }
        is GitHubSettings.Invalid -> {
            print("DIFFHIVE_INBOX_SMOKE not configured: ${settings.reason}")
            return 2
        }
        is GitHubSettings.Ready -> settings.connect()
    }
    return when (val result = runBlocking { connection.provider.load(connection.repositories) }) {
        is InboxResult.Failed -> {
            print("DIFFHIVE_INBOX_SMOKE failed: ${kind(result.failure)}")
            1
        }
        is InboxResult.Loaded -> {
            val loaded = result.repositories.filterIsInstance<RepositoryInbox.Loaded>()
            val failed = result.repositories.filterIsInstance<RepositoryInbox.Failed>()
            failed.forEach { print("${it.repository.display}: ${kind(it.failure)}") }
            print(
                "DIFFHIVE_INBOX_SMOKE repositories=${loaded.size} reviews=${loaded.sumOf { it.items.size }} " +
                    "truncated=${loaded.count { it.truncated }} failed=${failed.size}",
            )
            if (failed.isEmpty()) 0 else 1
        }
    }
}

private fun kind(failure: InboxFailure): String = when (failure) {
    InboxFailure.Unauthorized -> "the token was refused"
    InboxFailure.Forbidden -> "the token has no access"
    InboxFailure.NotFound -> "not found, or not visible to the token"
    InboxFailure.Moved -> "renamed or moved"
    InboxFailure.Unreachable -> "the host did not answer"
    InboxFailure.Unsupported -> "not possible on this host"
    is InboxFailure.RateLimited -> "rate limited"
    is InboxFailure.WrongAccount -> "the token belongs to another account"
    is InboxFailure.InvalidResponse -> "unexpected answer: ${failure.reason}"
}

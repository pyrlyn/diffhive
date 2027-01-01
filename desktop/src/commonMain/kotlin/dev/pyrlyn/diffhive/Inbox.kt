package dev.pyrlyn.diffhive

/** One repository the user selected. Nothing outside the selection is ever requested. */
data class RepositoryRef(val owner: String, val name: String) {
    init {
        require(owner.isRepositoryPart() && name.isRepositoryPart()) { "Not a repository: expected owner/name" }
    }

    val display: String get() = "$owner/$name"

    /** Hosts treat owner and repository names as case-insensitive. */
    fun isSame(otherOwner: String, otherName: String): Boolean =
        owner.equals(otherOwner, ignoreCase = true) && name.equals(otherName, ignoreCase = true)

    companion object {
        /** Reads `owner/name`; anything else, including path tricks such as `..`, is null. */
        fun parse(text: String): RepositoryRef? {
            val parts = text.trim().split('/')
            return if (parts.size == 2 && parts.all { it.isRepositoryPart() }) RepositoryRef(parts[0], parts[1]) else null
        }
    }
}

private fun String.isRepositoryPart(): Boolean =
    isNotEmpty() && this != "." && this != ".." &&
        all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' }

/** Why reviews could not be read. No case carries a token or a response body. */
sealed interface InboxFailure {
    data object Unauthorized : InboxFailure
    data object Forbidden : InboxFailure
    data object NotFound : InboxFailure
    data object Moved : InboxFailure
    data object Unreachable : InboxFailure
    data class RateLimited(val retryAtEpochSeconds: Long) : InboxFailure
    data class WrongAccount(val expected: String, val actual: String) : InboxFailure
    data class InvalidResponse(val reason: String) : InboxFailure
}

/** What one repository answered. [Loaded.truncated] means that the host has more than was read. */
sealed interface RepositoryInbox {
    val repository: RepositoryRef

    data class Loaded(
        override val repository: RepositoryRef,
        val items: List<ReviewItem>,
        val truncated: Boolean = false,
    ) : RepositoryInbox

    data class Failed(override val repository: RepositoryRef, val failure: InboxFailure) : RepositoryInbox
}

sealed interface InboxResult {
    /** The connected identity, and one answer per selected repository in selection order. */
    data class Loaded(val host: String, val account: String, val repositories: List<RepositoryInbox>) : InboxResult

    /** The identity is not confirmed, so no repository was read. */
    data class Failed(val failure: InboxFailure) : InboxResult
}

/** Reads open reviews. A provider has no operation that writes to its host. */
interface InboxProvider {
    suspend fun load(repositories: List<RepositoryRef>): InboxResult
}

/**
 * Takes over a finished read. A repository that failed keeps the reviews of the same host and
 * account it showed before; reviews of any other identity or unselected repository are dropped.
 * The selection stays when it is still visible, and the file position when its revision is unchanged.
 */
fun Workspace.refreshed(result: InboxResult.Loaded): Workspace {
    val next = result.repositories.flatMap { answer ->
        when (answer) {
            is RepositoryInbox.Loaded -> answer.items
            is RepositoryInbox.Failed -> items.filter {
                it.key.host == result.host && it.key.account == result.account &&
                    answer.repository.isSame(it.key.owner, it.key.repo)
            }
        }
    }
    val before = active
    val updated = copy(items = next)
    val after = updated.active
    return when {
        after == null -> updated.copy(selected = updated.visible.firstOrNull()?.key, fileIndex = 0)
        after.revision != before?.revision || fileIndex !in after.files.indices -> updated.copy(fileIndex = 0)
        else -> updated
    }
}

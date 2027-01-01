package dev.pyrlyn.diffhive

/**
 * Connects to GitHub as the account the token belongs to. Without a [store] nothing can be sent, because a review is
 * written down before it leaves. A failure when the host does not confirm the account.
 */
suspend fun connectGitHub(
    api: GitHubApi,
    store: WorkspaceStore? = null,
    now: () -> Long,
    expectedAccount: String? = null,
): HostRead<HostConnection> {
    val account = when (val answer = api.account(expectedAccount)) {
        is GitHubApi.Read.Failed -> return HostRead.Failed(answer.failure)
        is GitHubApi.Read.Found -> answer.value
    }
    val reviews = store?.let { GitHubReviews(api, it, now) }
    val merge = GitHubMerge(api)
    return HostRead.Found(
        HostConnection(
            host = api.host.name,
            account = account,
            inbox = GitHubInboxProvider(api, account),
            comments = reviews?.let { reader -> CommentReader { reader.comments(it).forAnyHost() } },
            reviews = reviews?.takeIf { api.canWrite }
                ?.let { ReviewPart(it, Verdict.entries.toSet(), lineComments = true, replies = true) },
            merges = MergePart({ merge.evidence(it).forAnyHost() }, merge.takeIf { api.canWrite }),
        ),
    )
}

private fun <T> GitHubApi.Read<T>.forAnyHost(): HostRead<T> = when (this) {
    is GitHubApi.Read.Found -> HostRead.Found(value)
    is GitHubApi.Read.Failed -> HostRead.Failed(failure)
}

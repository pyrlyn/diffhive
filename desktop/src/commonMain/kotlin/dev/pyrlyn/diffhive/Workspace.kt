package dev.pyrlyn.diffhive

/** Account is part of a key so review state cannot leak across connected identities. */
data class ReviewKey(val host: String, val account: String, val owner: String, val repo: String, val number: Int) {
    init {
        require(listOf(host, account, owner, repo).all { it.isNotBlank() })
        require(number > 0)
    }
    val display: String get() = "$owner/$repo #$number"
}

enum class CheckState { PASSING, PENDING, FAILING, UNKNOWN }
enum class DiffKind { CONTEXT, ADDED, REMOVED }

data class DiffLine(val kind: DiffKind, val text: String)
data class ReviewFile(val path: String, val lines: List<DiffLine>)
data class ReviewItem(
    val key: ReviewKey,
    val revision: String,
    val title: String,
    val author: String,
    val summary: String,
    val checks: CheckState,
    val files: List<ReviewFile>,
)

data class RevisionKey(val key: ReviewKey, val revision: String, val path: String)
enum class InboxFilter { ALL, PASSING, ATTENTION }
enum class Direction { PREVIOUS, NEXT }

data class Workspace(
    val items: List<ReviewItem>,
    val filter: InboxFilter = InboxFilter.ALL,
    val selected: ReviewKey? = items.firstOrNull()?.key,
    val fileIndex: Int = 0,
    val viewed: Set<RevisionKey> = emptySet(),
    val viewPreferences: ReviewViewPreferences = ReviewViewPreferences(),
) {
    val visible: List<ReviewItem>
        get() = items.filter {
            when (filter) {
                InboxFilter.ALL -> true
                InboxFilter.PASSING -> it.checks == CheckState.PASSING
                InboxFilter.ATTENTION -> it.checks != CheckState.PASSING
            }
        }
    /** Board and reader share a single filtered queue; grouping is presentation only. */
    val boardLanes: List<ReviewLane>
        get() {
            val filtered = visible.groupBy { it.checks }
            return CheckLane.entries.map { lane -> ReviewLane(lane, filtered[lane.evidence].orEmpty()) }
        }

    val boardVisible: Boolean get() = viewPreferences.mode == ReviewViewMode.BOARD_AND_READER
    val active: ReviewItem? get() = visible.firstOrNull { it.key == selected }
    val activeFile: ReviewFile? get() = active?.files?.getOrNull(fileIndex)
    val isViewed: Boolean get() = activeRevisionKey()?.let { it in viewed } ?: false

    private fun activeRevisionKey(): RevisionKey? =
        active?.let { item -> activeFile?.let { RevisionKey(item.key, item.revision, it.path) } }

    fun select(key: ReviewKey): Workspace =
        if (visible.none { it.key == key } || key == selected) this else copy(selected = key, fileIndex = 0)

    fun changeFilter(next: InboxFilter): Workspace {
        val filtered = copy(filter = next)
        return if (filtered.active != null) filtered else filtered.copy(selected = filtered.visible.firstOrNull()?.key, fileIndex = 0)
    }

    fun step(direction: Direction): Workspace {
        val options = visible
        if (options.isEmpty()) return this
        val index = options.indexOfFirst { it.key == selected }
        val step = if (direction == Direction.NEXT) 1 else -1
        return select(options[(if (index < 0) 0 else index + step).coerceIn(0, options.lastIndex)].key)
    }

    fun selectFile(index: Int): Workspace =
        if (active?.files?.indices?.contains(index) == true) copy(fileIndex = index) else this

    fun toggleBoard(): Workspace = copy(viewPreferences = viewPreferences.toggled())

    fun changeWindowMaterial(preference: WindowMaterialPreference): Workspace =
        copy(viewPreferences = viewPreferences.copy(windowMaterial = preference))

    fun restoreViewPreferences(preferences: ReviewViewPreferences): Workspace =
        copy(viewPreferences = preferences)

    /** Reader navigation does not move the board, change filters, wrap or mark files viewed. */
    fun moveReader(move: ReaderMove): Workspace = when (move) {
        ReaderMove.PREVIOUS_REVIEW -> step(Direction.PREVIOUS)
        ReaderMove.NEXT_REVIEW -> step(Direction.NEXT)
        ReaderMove.PREVIOUS_FILE -> stepFile(Direction.PREVIOUS)
        ReaderMove.NEXT_FILE -> stepFile(Direction.NEXT)
    }

    private fun stepFile(direction: Direction): Workspace {
        val files = active?.files.orEmpty()
        if (files.isEmpty() || fileIndex !in files.indices) return this
        val delta = if (direction == Direction.NEXT) 1 else -1
        return selectFile((fileIndex + delta).coerceIn(files.indices))
    }

    fun toggleViewed(): Workspace {
        val entry = activeRevisionKey() ?: return this
        return copy(viewed = if (entry in viewed) viewed - entry else viewed + entry)
    }
}

/** Entirely synthetic fixtures; no client, credentials, or network. */
fun demoWorkspace() = Workspace(listOf(
    ReviewItem(
        ReviewKey("github.com", "demo", "example", "atlas", 42), "fixture-revision-1",
        "Keep workspace selection stable after refresh", "alex", "Preserve an existing selection instead of unexpectedly jumping to the first item.",
        CheckState.PASSING,
        listOf(
            ReviewFile("src/Workspace.kt", listOf(
                DiffLine(DiffKind.CONTEXT, "fun refresh(items: List<Item>) {"),
                DiffLine(DiffKind.REMOVED, "    selected = items.firstOrNull()"),
                DiffLine(DiffKind.ADDED, "    selected = items.find { it.id == selected?.id }"),
                DiffLine(DiffKind.ADDED, "        ?: items.firstOrNull()"),
                DiffLine(DiffKind.CONTEXT, "}"),
            )),
            ReviewFile("test/WorkspaceTest.kt", listOf(
                DiffLine(DiffKind.ADDED, "@Test fun retainsSelectionAfterRefresh() {"),
                DiffLine(DiffKind.ADDED, "    assertEquals(previous, refreshed.selected)"),
                DiffLine(DiffKind.ADDED, "}"),
            )),
        ),
    ),
    ReviewItem(
        ReviewKey("github.com", "demo", "example", "fern", 18), "fixture-revision-2",
        "Simplify build status loading", "sam", "Review the loading and failure states before accepting.",
        CheckState.FAILING,
        listOf(ReviewFile("src/Status.kt", listOf(
            DiffLine(DiffKind.REMOVED, "return loadStatus()"),
            DiffLine(DiffKind.ADDED, "return statusProvider.load()"),
        ))),
    ),
    ReviewItem(
        ReviewKey("github.com", "demo", "example", "atlas", 45), "fixture-revision-3",
        "Clarify setup documentation", "lee", "Documentation-only change. Checks are still pending.",
        CheckState.PENDING,
        listOf(ReviewFile("README.md", listOf(DiffLine(DiffKind.ADDED, "Run the local setup before opening the app.")))),
    ),
))

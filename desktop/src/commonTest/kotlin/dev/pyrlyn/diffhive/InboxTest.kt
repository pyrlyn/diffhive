package dev.pyrlyn.diffhive

import kotlin.test.*

class InboxTest {
    private val atlas = RepositoryRef("example", "atlas")
    private val fern = RepositoryRef("example", "fern")

    private fun review(repository: RepositoryRef, number: Int, revision: String = "r$number", account: String = "octo") =
        demoWorkspace().items.first().copy(
            key = ReviewKey("github.com", account, repository.owner, repository.name, number),
            revision = revision,
        )

    private fun loaded(vararg answers: RepositoryInbox) = InboxResult.Loaded("github.com", "octo", answers.toList())

    @Test fun repositoryNamesAreParsedStrictly() {
        assertEquals(atlas, RepositoryRef.parse(" example/atlas "))
        for (bad in listOf("", "atlas", "/atlas", "example/", "example/atlas/pulls", "../atlas", "example/..",
            "example/at las", "example/atlas?state=all", "https://github.com/example/atlas")) {
            assertNull(RepositoryRef.parse(bad), bad)
        }
    }

    @Test fun refreshReplacesFixturesAndSelectsTheFirstReview() {
        val state = demoWorkspace().refreshed(loaded(RepositoryInbox.Loaded(atlas, listOf(review(atlas, 7), review(atlas, 6)))))
        assertEquals(listOf(7, 6), state.items.map { it.key.number })
        assertEquals(7, state.active?.key?.number)
    }

    @Test fun refreshKeepsSelectionFileAndViewedStateOfAnUnchangedRevision() {
        val before = Workspace(listOf(review(atlas, 7), review(atlas, 6))).step(Direction.NEXT).selectFile(1).toggleViewed()
        val same = before.refreshed(loaded(RepositoryInbox.Loaded(atlas, listOf(review(atlas, 8), review(atlas, 6)))))
        assertEquals(6, same.active?.key?.number)
        assertEquals(1, same.fileIndex)
        assertTrue(same.isViewed)
        val pushed = before.refreshed(loaded(RepositoryInbox.Loaded(atlas, listOf(review(atlas, 6, revision = "new")))))
        assertEquals(6, pushed.active?.key?.number)
        assertEquals(0, pushed.fileIndex)
        assertFalse(pushed.selectFile(1).isViewed)
    }

    @Test fun failedRepositoryKeepsOnlyItsOwnReviewsOfTheSameAccount() {
        val before = Workspace(
            listOf(review(atlas, 7), review(fern, 3), review(atlas, 9, account = "someone-else")),
        )
        val state = before.refreshed(
            loaded(
                RepositoryInbox.Failed(RepositoryRef("Example", "Atlas"), InboxFailure.Unreachable),
                RepositoryInbox.Loaded(fern, listOf(review(fern, 4))),
            ),
        )
        assertEquals(listOf(7, 4), state.items.map { it.key.number })
        assertEquals(listOf("octo"), state.items.map { it.key.account }.distinct())
    }

    @Test fun repositoryThatIsNoLongerSelectedDisappears() {
        val before = Workspace(listOf(review(atlas, 7), review(fern, 3)))
        val state = before.refreshed(loaded(RepositoryInbox.Loaded(fern, listOf(review(fern, 3)))))
        assertEquals(listOf(3), state.items.map { it.key.number })
        assertEquals(3, state.active?.key?.number)
        assertNull(before.refreshed(loaded()).active)
    }
}

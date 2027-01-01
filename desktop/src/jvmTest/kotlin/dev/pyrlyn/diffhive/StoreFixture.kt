package dev.pyrlyn.diffhive

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A store in a folder of its own. [restart] closes the file and opens it again, as a new start of the app does. */
abstract class StoreFixture {
    protected val folder: Path = Files.createTempDirectory("diffhive-store")
    protected var clock = 1_000L
    private val opened = mutableListOf<SqlDatabase>()

    protected val atlas = RepositoryRef("example", "atlas")
    protected val fern = RepositoryRef("example", "fern")

    protected fun open(): SqlDatabase = assertIs<LocalStorage.Open>(LocalStorage.open(folder)).database.also { opened += it }

    protected fun store(db: SqlDatabase = open(), limits: StoreLimits = StoreLimits()) = WorkspaceStore(db, { clock }, limits)

    protected fun restart(): WorkspaceStore {
        closeAll()
        return store()
    }

    protected fun closeAll() {
        opened.forEach { it.close() }
        opened.clear()
    }

    @AfterTest fun removeFolder() {
        closeAll()
        assertTrue(folder.toFile().deleteRecursively())
    }

    protected fun key(repository: RepositoryRef, number: Int, account: String = "octo") =
        ReviewKey("github.com", account, repository.owner, repository.name, number)

    protected fun review(repository: RepositoryRef, number: Int, revision: String = "r$number", account: String = "octo") =
        ReviewItem(key(repository, number, account), revision, "Change $number", "alex", "Why", CheckState.PENDING, emptyList())

    protected fun read(vararg answers: RepositoryInbox, account: String = "octo") =
        InboxResult.Loaded("github.com", account, answers.toList())

    protected fun loaded(repository: RepositoryRef, vararg items: ReviewItem) = RepositoryInbox.Loaded(repository, items.toList())

    /** Everything on the disk, with the write-ahead log, as the text it holds. */
    protected fun bytes(): String = Files.list(folder).use { files ->
        files.toList().joinToString("") { String(Files.readAllBytes(it), Charsets.ISO_8859_1) }
    }
}

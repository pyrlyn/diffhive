package dev.pyrlyn.diffhive

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class LocalStorageTest : StoreFixture() {
    private val file get() = folder.resolve("workspace.db")
    private val next = Migration(SCHEMA.size + 1, listOf("ALTER TABLE review ADD COLUMN labels TEXT NOT NULL DEFAULT ''"))

    private fun seeded() = open().also { store(it).save(read(loaded(atlas, review(atlas, 7)))) }

    @Test fun aNewVersionKeepsTheRows() {
        val db = seeded()
        assertEquals(DatabaseState.Ready, db.migrate(SCHEMA + next))
        assertEquals(SCHEMA.size + 1L, db.number("PRAGMA user_version"))
        assertEquals(listOf("Change 7" to ""), db.query("SELECT title, labels FROM review") { it.text(0) to it.text(1) })
        assertEquals(DatabaseState.Ready, db.migrate(SCHEMA + next), "a second start changes nothing")
    }

    @Test fun aMigrationThatFailsChangesNothing() {
        val db = seeded()
        val broken = Migration(next.to, next.statements + "ALTER TABLE missing ADD COLUMN x TEXT")
        assertFails { db.migrate(SCHEMA + broken) }
        assertEquals(SCHEMA.size.toLong(), db.number("PRAGMA user_version"))
        assertEquals(0, db.query("SELECT 1 FROM pragma_table_info('review') WHERE name = 'labels'") { }.size)
        assertEquals(listOf(7), restart().inbox("github.com", "octo").items.map { it.key.number })
    }

    @Test fun aFileOfANewerVersionIsLeftAlone() {
        assertEquals(DatabaseState.Ready, seeded().migrate(SCHEMA + next))
        closeAll()
        val before = Files.readAllBytes(file)
        val answer = assertIs<LocalStorage.Unavailable>(LocalStorage.open(folder))
        assertContains(answer.reason, "newer version")
        assertContentEquals(before, Files.readAllBytes(file))
    }

    @Test fun aFileOfAnotherProgramOrADamagedOneIsLeftAlone() {
        open().run {
            execute("PRAGMA application_id = 1")
            execute("PRAGMA user_version = 0")
        }
        closeAll()
        val foreign = Files.readAllBytes(file)
        assertContains(assertIs<LocalStorage.Unavailable>(LocalStorage.open(folder)).reason, "not Diffhive's")
        assertContentEquals(foreign, Files.readAllBytes(file))

        val damaged = ByteArray(4096) { 'x'.code.toByte() }
        Files.write(file, damaged)
        assertContains(assertIs<LocalStorage.Unavailable>(LocalStorage.open(folder)).reason, "damaged")
        assertContentEquals(damaged, Files.readAllBytes(file))
    }

    @Test fun aFolderThatCannotBeMadeIsReported() {
        val blocked = Files.writeString(folder.resolve("file"), "")
        assertIs<LocalStorage.Unavailable>(LocalStorage.open(blocked.resolve("below")))
    }

    @Test fun onlyTheUserMayEnterTheFolder() {
        if ("posix" !in folder.fileSystem.supportedFileAttributeViews()) return
        val inner = folder.resolve("share/diffhive")
        assertIs<LocalStorage.Open>(LocalStorage.open(inner)).database.close()
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(inner)))
    }

    @Test fun theFolderFollowsTheSystem() {
        fun at(host: DesktopHost, vararg environment: Pair<String, String>) =
            LocalStorage.directory(host, mapOf(*environment), "/home/me")
        assertEquals(Path.of("/home/me/Library/Application Support/Diffhive"), at(DesktopHost.MACOS))
        assertEquals(Path.of("/home/me/.local/share/diffhive"), at(DesktopHost.LINUX))
        assertEquals(Path.of("/data/diffhive"), at(DesktopHost.LINUX, "XDG_DATA_HOME" to "/data"))
        assertEquals(Path.of("/home/me/.local/share/diffhive"), at(DesktopHost.LINUX, "XDG_DATA_HOME" to "data"))
        assertEquals(Path.of("/local", "Diffhive"), at(DesktopHost.WINDOWS, "LOCALAPPDATA" to "/local"))
        assertNull(at(DesktopHost.WINDOWS))
    }

    /** Two windows, or two starts at once, share the file. */
    @Test fun twoConnectionsWriteWithoutLosingAnything() {
        val stores = List(2) { store() }
        stores[0].save(read(loaded(atlas, review(atlas, 7))))
        val start = CountDownLatch(1)
        val failures = mutableListOf<Throwable>()
        stores.mapIndexed { index, store ->
            thread {
                start.await()
                try {
                    repeat(50) { store.saveDraft(Draft(key(atlas, 7), "r7", "$index-$it")) }
                } catch (failure: Throwable) {
                    synchronized(failures) { failures += failure }
                }
            }
        }.also { start.countDown() }.forEach { it.join() }
        assertEquals(emptyList(), failures)
        assertEquals(100, stores[0].drafts(key(atlas, 7)).map { it.body }.toSet().size)
    }

    /** The whole way from the provider to the file, as the window will use it: the token must not take it. */
    @Test fun theTokenIsNotWrittenAndAFailedReadKeepsTheLastInbox() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = when (exchange.requestURI.path) {
                "/user" -> """{"login":"octo"}"""
                else -> """[{"number":7,"title":"Change 7","user":{"login":"alex"},"body":"Why","head":{"sha":"r7"},
                    "base":{"repo":{"name":"atlas","owner":{"login":"example"}}}}]"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val host = GitHubHost("github.com", "http://127.0.0.1:${server.address.port}")
        val provider = GitHubInboxProvider(GitHubApi(host, AccessToken("secret-token"), JdkHttpTransport(), { clock }))
        try {
            store().save(assertIs<InboxResult.Loaded>(runBlocking { provider.load(listOf(atlas)) }))
        } finally {
            server.stop(0)
        }
        assertIs<InboxResult.Failed>(runBlocking { provider.load(listOf(atlas)) }, "offline now")
        assertEquals(listOf("Change 7"), restart().inbox("github.com", "octo").items.map { it.title })
        assertContains(bytes(), "Change 7")
        assertFalse("secret" in bytes())
    }
}

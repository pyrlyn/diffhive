package dev.pyrlyn.diffhive

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.util.Properties
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** SQLite through JDBC. One lock for the connection, so a transaction of one thread is never mixed with another's. */
internal class JdbcDatabase(private val connection: Connection) : SqlDatabase {
    private val lock = ReentrantLock()

    init {
        connection.createStatement().use { statement ->
            // Another window of the app may be writing.
            statement.execute("PRAGMA busy_timeout = 5000")
            statement.execute("PRAGMA foreign_keys = ON")
            // Deleted text is overwritten, not only unlinked.
            statement.execute("PRAGMA secure_delete = ON")
        }
    }

    override fun execute(sql: String, vararg arguments: Any?): Int = lock.withLock {
        prepare(sql, arguments).use { it.executeUpdate() }
    }

    override fun <T> query(sql: String, vararg arguments: Any?, read: (SqlRow) -> T): List<T> = lock.withLock {
        prepare(sql, arguments).use { statement ->
            statement.executeQuery().use { rows ->
                val row = JdbcRow(rows)
                buildList { while (rows.next()) add(read(row)) }
            }
        }
    }

    override fun <T> transaction(block: () -> T): T = lock.withLock {
        if (!connection.autoCommit) return block()
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            result
        } catch (failure: Throwable) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = true
        }
    }

    override fun close() = lock.withLock { connection.close() }

    private fun prepare(sql: String, arguments: Array<out Any?>): PreparedStatement {
        val statement = connection.prepareStatement(sql)
        arguments.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
        return statement
    }

    private class JdbcRow(private val rows: ResultSet) : SqlRow {
        override fun text(column: Int): String? = rows.getString(column + 1)
        override fun long(column: Int): Long? = rows.getLong(column + 1).takeUnless { rows.wasNull() }
    }
}

internal sealed interface LocalStorage {
    class Open(val database: SqlDatabase) : LocalStorage

    /** The app works without local storage then. The file is never replaced or repaired by itself. */
    data class Unavailable(val reason: String) : LocalStorage

    companion object {
        private const val FILE = "workspace.db"

        /** Opens or creates the file in [directory], which only the user may enter. */
        fun open(directory: Path): LocalStorage {
            val connection = try {
                createPrivate(directory)
                // A transaction takes the write lock at its start: one that began as a read could not become a write.
                val options = Properties().apply { setProperty("transaction_mode", "IMMEDIATE") }
                DriverManager.getConnection("jdbc:sqlite:${directory.resolve(FILE)}", options)
            } catch (_: IOException) {
                return Unavailable("the folder for local data cannot be used")
            } catch (_: SQLException) {
                return Unavailable("the local data cannot be opened")
            }
            val database = JdbcDatabase(connection)
            val problem = try {
                when (val state = database.migrate()) {
                    DatabaseState.Ready -> null
                    DatabaseState.Foreign -> "the file is not Diffhive's"
                    is DatabaseState.TooNew -> "the local data is from a newer version"
                }.also {
                    // After the check: this is stored in the file. Readers do not wait for a writer then.
                    if (it == null) database.query("PRAGMA journal_mode = WAL") { }
                }
            } catch (_: SQLException) {
                "the local data is damaged or in use"
            }
            if (problem == null) return Open(database)
            database.close()
            return Unavailable(problem)
        }

        private fun createPrivate(directory: Path) {
            if (Files.isDirectory(directory)) return
            Files.createDirectories(directory)
            // Windows gives a folder in the user's profile to that user alone.
            if ("posix" in directory.fileSystem.supportedFileAttributeViews()) {
                Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
            }
        }

        /** Where the system wants the data of an app. Null when the system does not say. */
        fun directory(host: DesktopHost, environment: Map<String, String>, home: String): Path? = when (host) {
            DesktopHost.MACOS -> Path.of(home, "Library", "Application Support", "Diffhive")
            DesktopHost.WINDOWS -> environment["LOCALAPPDATA"]?.takeIf { it.isNotBlank() }?.let { Path.of(it, "Diffhive") }
            // The XDG specification says that a relative path is invalid and to be ignored.
            DesktopHost.LINUX, DesktopHost.OTHER -> environment["XDG_DATA_HOME"]?.takeIf { it.startsWith("/") }
                ?.let { Path.of(it, "diffhive") } ?: Path.of(home, ".local", "share", "diffhive")
        }
    }
}

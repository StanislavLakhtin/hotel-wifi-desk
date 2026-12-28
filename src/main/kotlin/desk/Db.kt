package desk

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.io.path.notExists

/** One SQLite file, one connection, one writer at a time: a transaction can never see half of another. */
class Db(file: Path) : AutoCloseable {
    private val lock = ReentrantLock()
    private val connection: Connection

    init {
        // The file holds passwords of keys that are still to be printed.
        if (file.notExists()) Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        connection = DriverManager.getConnection("jdbc:sqlite:$file")
        connection.createStatement().use {
            it.execute("PRAGMA journal_mode = WAL")
            it.execute("PRAGMA synchronous = FULL") // the hotel loses power often
            it.execute("PRAGMA foreign_keys = ON")
        }
        migrate()
    }

    fun <T> tx(block: Tx.() -> T): T = lock.withLock {
        connection.autoCommit = false
        try {
            Tx(connection).block().also { connection.commit() }
        } catch (e: Throwable) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    private fun migrate() = tx {
        val done = rows("PRAGMA user_version") { int("user_version") }.single()
        migrations.drop(done).forEach { step -> step.split(";").filter(String::isNotBlank).forEach { run(it) } }
        run("PRAGMA user_version = ${migrations.size}")
    }

    override fun close() = connection.close()
}

class Tx(private val connection: Connection) {
    fun <T> rows(sql: String, vararg args: Any?, map: Row.() -> T): List<T> =
        connection.prepareStatement(sql).use { st ->
            st.bind(args)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(Row(rs).map()) } }
        }

    fun run(sql: String, vararg args: Any?): Int =
        connection.prepareStatement(sql).use { st -> st.bind(args); st.executeUpdate() }

    /** Runs an INSERT and returns the new row's id. */
    fun insert(sql: String, vararg args: Any?): Long =
        rows("$sql RETURNING id", *args) { long("id") }.single()

    private fun PreparedStatement.bind(args: Array<out Any?>) = args.forEachIndexed { i, arg ->
        when (arg) {
            is Instant -> setLong(i + 1, arg.epochSecond)
            is Enum<*> -> setString(i + 1, arg.name)
            is Boolean -> setInt(i + 1, if (arg) 1 else 0)
            else -> setObject(i + 1, arg)
        }
    }
}

class Row(private val rs: ResultSet) {
    fun int(name: String) = rs.getInt(name)
    fun long(name: String) = rs.getLong(name)
    fun bool(name: String) = rs.getInt(name) != 0
    fun text(name: String): String = rs.getString(name)
    fun textOrNull(name: String): String? = rs.getString(name)
    fun time(name: String): Instant = Instant.ofEpochSecond(rs.getLong(name))
    fun timeOrNull(name: String): Instant? = rs.getLong(name).takeUnless { rs.wasNull() }?.let(Instant::ofEpochSecond)
}

private val migrations = listOf(
    """
    CREATE TABLE staff (
        id INTEGER PRIMARY KEY, login TEXT NOT NULL UNIQUE, name TEXT NOT NULL, password TEXT NOT NULL,
        admin INTEGER NOT NULL, active INTEGER NOT NULL DEFAULT 1, lang TEXT NOT NULL
    );
    CREATE TABLE session (
        token_hash TEXT PRIMARY KEY, staff_id INTEGER NOT NULL REFERENCES staff(id), expires_at INTEGER NOT NULL
    );
    CREATE TABLE batch (
        id INTEGER PRIMARY KEY, plan TEXT NOT NULL, created_at INTEGER NOT NULL, created_by INTEGER REFERENCES staff(id)
    );
    CREATE TABLE voucher (
        id INTEGER PRIMARY KEY, batch_id INTEGER NOT NULL REFERENCES batch(id),
        username TEXT NOT NULL UNIQUE, password TEXT,
        on_router_at INTEGER, issued_at INTEGER, issued_by INTEGER REFERENCES staff(id), room TEXT,
        started INTEGER NOT NULL DEFAULT 0, ends_at INTEGER, ended INTEGER NOT NULL DEFAULT 0
    );
    CREATE INDEX voucher_batch ON voucher(batch_id);
    CREATE INDEX voucher_issued ON voucher(issued_at);
    CREATE TABLE stock_minimum (plan TEXT PRIMARY KEY, minimum INTEGER NOT NULL);
    CREATE TABLE point (identity TEXT PRIMARY KEY, label TEXT NOT NULL, seen_at INTEGER NOT NULL);
    CREATE TABLE uplink_span (id INTEGER PRIMARY KEY, online INTEGER NOT NULL, from_at INTEGER NOT NULL, until_at INTEGER NOT NULL)
    """,
    """
    CREATE TABLE guest_key (id INTEGER PRIMARY KEY, username TEXT NOT NULL UNIQUE);
    CREATE TABLE visit (
        router_id TEXT NOT NULL, from_at INTEGER NOT NULL, key_id INTEGER NOT NULL REFERENCES guest_key(id),
        last_at INTEGER NOT NULL, down INTEGER NOT NULL, up INTEGER NOT NULL, PRIMARY KEY (router_id, from_at)
    ) WITHOUT ROWID;
    CREATE INDEX visit_key ON visit(key_id, from_at);
    CREATE TABLE key_day (
        day INTEGER NOT NULL, key_id INTEGER NOT NULL REFERENCES guest_key(id), down INTEGER NOT NULL, up INTEGER NOT NULL, PRIMARY KEY (day, key_id)
    ) WITHOUT ROWID;
    CREATE TABLE line_day (day INTEGER PRIMARY KEY, down INTEGER NOT NULL, up INTEGER NOT NULL);
    CREATE TABLE line_counter (name TEXT PRIMARY KEY, read_at INTEGER NOT NULL, down INTEGER NOT NULL, up INTEGER NOT NULL);
    CREATE TABLE usage_read (one INTEGER PRIMARY KEY, until_at INTEGER NOT NULL)
    """,
    // The keys made before the number was kept: 20 devices for PRIORITY, 5 for the others.
    """
    ALTER TABLE batch ADD COLUMN devices INTEGER NOT NULL DEFAULT 5;
    UPDATE batch SET devices = 20 WHERE plan = 'PRIORITY'
    """,
)

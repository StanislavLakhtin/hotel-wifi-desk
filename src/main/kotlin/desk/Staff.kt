package desk

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class Staff(val id: Long, val login: String, val name: String, val admin: Boolean, val active: Boolean, val lang: Lang)

sealed interface SignIn {
    data class Welcome(val token: String) : SignIn
    data object Wrong : SignIn
    data class TooOften(val wait: Duration) : SignIn
}

class StaffRoom(private val db: Db, private val clock: Clock) {
    private val throttle = Throttle(clock)

    fun signIn(login: String, password: Secret): SignIn {
        val key = login.trim().lowercase()
        throttle.wait(key)?.let { return SignIn.TooOften(it) }
        val found = db.tx { rows("SELECT id, password FROM staff WHERE login = ? AND active = 1", key) { long("id") to text("password") } }.singleOrNull()
        // An unknown login costs the same time as a wrong password, so the answer does not tell them apart.
        val right = Passwords.matches(password, found?.second ?: Passwords.nobody)
        if (found == null || !right) {
            throttle.failed(key)
            return SignIn.Wrong
        }
        throttle.succeeded(key)
        val token = randomToken()
        db.tx {
            run("DELETE FROM session WHERE expires_at <= ?", clock.instant())
            run("INSERT INTO session(token_hash, staff_id, expires_at) VALUES (?, ?, ?)", hash(token), found.first, clock.instant() + SHIFT)
        }
        return SignIn.Welcome(token)
    }

    fun bySession(token: String): Staff? = db.tx {
        rows("SELECT s.* FROM session t JOIN staff s ON s.id = t.staff_id WHERE t.token_hash = ? AND t.expires_at > ? AND s.active = 1", hash(token), clock.instant()) { staff() }
    }.singleOrNull()

    fun signOut(token: String) = db.tx { run("DELETE FROM session WHERE token_hash = ?", hash(token)) }

    fun all(): List<Staff> = db.tx { rows("SELECT * FROM staff ORDER BY active DESC, name") { staff() } }

    /** Returns false when the login is taken. */
    fun hire(login: String, name: String, password: Secret, admin: Boolean, lang: Lang): Boolean {
        val stored = Passwords.store(password)
        return db.tx {
            run("INSERT INTO staff(login, name, password, admin, lang) VALUES (?, ?, ?, ?, ?) ON CONFLICT(login) DO NOTHING", login.trim().lowercase(), name.trim(), stored, admin, lang) == 1
        }
    }

    /** Makes the login an administrator with this password, whether it is new, forgotten or switched off. */
    fun appoint(login: String, name: String, password: Secret) {
        val stored = Passwords.store(password)
        val key = login.trim().lowercase()
        db.tx {
            run(
                "INSERT INTO staff(login, name, password, admin, lang) VALUES (?, ?, ?, 1, ?) ON CONFLICT(login) DO UPDATE SET password = excluded.password, admin = 1, active = 1",
                key, name.trim(), stored, Lang.EN,
            )
            run("DELETE FROM session WHERE staff_id = (SELECT id FROM staff WHERE login = ?)", key)
        }
    }

    fun setActive(id: Long, active: Boolean) = db.tx {
        run("UPDATE staff SET active = ? WHERE id = ?", active, id)
        run("DELETE FROM session WHERE staff_id = ?", id)
    }

    /** A new password closes every open session of its owner. */
    fun setPassword(id: Long, password: Secret) {
        val stored = Passwords.store(password)
        db.tx {
            run("UPDATE staff SET password = ? WHERE id = ?", stored, id)
            run("DELETE FROM session WHERE staff_id = ?", id)
        }
    }

    fun setLang(id: Long, lang: Lang) = db.tx { run("UPDATE staff SET lang = ? WHERE id = ?", lang, id) }

    private fun Row.staff() = Staff(long("id"), text("login"), text("name"), bool("admin"), bool("active"), Lang.valueOf(text("lang")))

    companion object {
        const val SHORTEST_PASSWORD = 10
        val SHIFT: Duration = Duration.ofHours(12)
        private val random = SecureRandom()
        private fun randomToken() = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

        /** Only the hash is stored: a stolen database opens no session. */
        private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).toHexString()
    }
}

internal object Passwords {
    private const val ROUNDS = 600_000
    private val random = SecureRandom()

    fun store(password: Secret): String {
        val salt = ByteArray(16).also(random::nextBytes)
        return "$ROUNDS:${salt.toHexString()}:${derive(password, salt, ROUNDS).toHexString()}"
    }

    fun matches(password: Secret, stored: String): Boolean {
        val (rounds, salt, expected) = stored.split(":")
        return MessageDigest.isEqual(derive(password, salt.hexToByteArray(), rounds.toInt()), expected.hexToByteArray())
    }

    /** Matches no password. */
    val nobody: String by lazy { store(Secret(ByteArray(32).also(random::nextBytes).toHexString())) }

    private fun derive(password: Secret, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.reveal().toCharArray(), salt, rounds, 256)).encoded
}

/**
 * Slows guessing down per login. Not per address: the router hides everyone on the guest network behind one.
 * The wait never exceeds a minute, so a guest cannot lock a colleague out for long.
 */
internal class Throttle(private val clock: Clock) {
    private data class Failures(val count: Int, val until: Instant)
    private val failures = ConcurrentHashMap<String, Failures>()

    fun wait(key: String): Duration? = failures[key]?.let { Duration.between(clock.instant(), it.until) }?.takeIf { it.isPositive }

    fun failed(key: String) {
        val now = clock.instant()
        if (failures.size > 10_000) failures.values.removeIf { it.until < now }
        failures.compute(key) { _, old ->
            val count = (old?.count ?: 0) + 1
            val seconds = if (count < 5) 0L else minOf(60L, 1L shl minOf(count - 4, 6))
            Failures(count, now.plusSeconds(seconds))
        }
    }

    fun succeeded(key: String) { failures.remove(key) }
}

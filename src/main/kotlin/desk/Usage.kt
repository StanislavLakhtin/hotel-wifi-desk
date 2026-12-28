package desk

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Bytes as the guest sees them: down is what he received. */
data class Traffic(val down: Long, val up: Long) {
    val total get() = down + up
    operator fun plus(other: Traffic) = Traffic(down + other.down, up + other.up)
    operator fun minus(other: Traffic) = Traffic(down - other.down, up - other.up)

    companion object { val NONE = Traffic(0, 0) }
}

/** One stay of a key in the network. The router keeps counting it until it ends, so the same visit is read again and again. */
data class Visit(val id: String, val username: String, val from: Instant, val last: Instant, val traffic: Traffic)

/** The counter of the interface that leads to the internet. It starts again from zero with the router. */
data class LineCounter(val name: String, val traffic: Traffic)

data class UsedDay(val day: LocalDate, val guests: Traffic, val keys: Int, val line: Traffic?)
data class UsedMonth(val month: YearMonth, val guests: Traffic, val keys: Int, val line: Traffic?)
data class UsedKey(val id: Long, val username: String, val traffic: Traffic)

/**
 * A copy of what the router counted. The router writes, the application only asks "what changed since I last looked":
 * the same question brings the years before the application, the hours when the server had no power and the last hour.
 */
class Usage(private val db: Db, private val zone: ZoneId) {

    /** Everything the router knew at this moment is here. */
    fun readUntil(): Instant? = db.tx { rows("SELECT until_at FROM usage_read") { time("until_at") }.singleOrNull() }

    /** Safe to repeat: only the growth of a visit is added to the days. */
    fun learn(visits: List<Visit>, until: Instant) {
        for (part in visits.chunked(500)) db.tx { part.forEach { learn(it) } }
        db.tx { run("INSERT INTO usage_read(one, until_at) VALUES (1, ?) ON CONFLICT(one) DO UPDATE SET until_at = excluded.until_at", until) }
    }

    private fun Tx.learn(visit: Visit) {
        run("INSERT INTO guest_key(username) VALUES (?) ON CONFLICT(username) DO NOTHING", visit.username)
        val key = rows("SELECT id FROM guest_key WHERE username = ?", visit.username) { long("id") }.single()
        val known = rows("SELECT last_at, down, up FROM visit WHERE router_id = ? AND from_at = ?", visit.id, visit.from) { time("last_at") to traffic() }.singleOrNull()
        val grown = visit.traffic - (known?.second ?: Traffic.NONE)
        for ((day, part) in spread(grown, known?.first ?: visit.from, visit.last, zone)) run(
            "INSERT INTO key_day(day, key_id, down, up) VALUES (?, ?, ?, ?) ON CONFLICT(day, key_id) DO UPDATE SET down = down + excluded.down, up = up + excluded.up",
            day.toEpochDay(), key, part.down, part.up,
        )
        run(
            "INSERT INTO visit(router_id, from_at, key_id, last_at, down, up) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(router_id, from_at) DO UPDATE SET last_at = excluded.last_at, down = excluded.down, up = excluded.up",
            visit.id, visit.from, key, visit.last, visit.traffic.down, visit.traffic.up,
        )
    }

    /** What the whole hotel used, with or without keys. Counted from the first look on. */
    fun line(now: LineCounter, at: Instant) = db.tx {
        val before = rows("SELECT read_at, down, up FROM line_counter WHERE name = ?", now.name) { time("read_at") to traffic() }.singleOrNull()
        if (before != null) {
            val restarted = now.traffic.down < before.second.down || now.traffic.up < before.second.up
            val grown = if (restarted) now.traffic else now.traffic - before.second
            for ((day, part) in spread(grown, before.first, at, zone)) run(
                "INSERT INTO line_day(day, down, up) VALUES (?, ?, ?) ON CONFLICT(day) DO UPDATE SET down = down + excluded.down, up = up + excluded.up",
                day.toEpochDay(), part.down, part.up,
            )
        }
        run(
            "INSERT INTO line_counter(name, read_at, down, up) VALUES (?, ?, ?, ?) ON CONFLICT(name) DO UPDATE SET read_at = excluded.read_at, down = excluded.down, up = excluded.up",
            now.name, at, now.traffic.down, now.traffic.up,
        )
    }

    /** Every day of the range, the empty ones too. */
    fun days(from: LocalDate, until: LocalDate): List<UsedDay> = db.tx {
        val range = arrayOf<Any?>(from.toEpochDay(), until.toEpochDay())
        val guests = rows("SELECT day, count(*) AS n, sum(down) AS down, sum(up) AS up FROM key_day WHERE day BETWEEN ? AND ? GROUP BY day", *range) { long("day") to (traffic() to int("n")) }.toMap()
        val line = rows("SELECT * FROM line_day WHERE day BETWEEN ? AND ?", *range) { long("day") to traffic() }.toMap()
        (from.toEpochDay()..until.toEpochDay()).map { day ->
            val (traffic, keys) = guests[day] ?: (Traffic.NONE to 0)
            UsedDay(LocalDate.ofEpochDay(day), traffic, keys, line[day])
        }
    }

    /** Newest first. */
    fun months(): List<UsedMonth> = db.tx {
        val line = rows("SELECT $MONTH AS month, sum(down) AS down, sum(up) AS up FROM line_day GROUP BY month") { text("month") to traffic() }.toMap()
        rows("SELECT $MONTH AS month, count(DISTINCT key_id) AS n, sum(down) AS down, sum(up) AS up FROM key_day GROUP BY month ORDER BY month DESC") {
            UsedMonth(YearMonth.parse(text("month")), traffic(), int("n"), line[text("month")])
        }
    }

    fun keysUsed(from: LocalDate): Int = db.tx { rows("SELECT count(DISTINCT key_id) AS n FROM key_day WHERE day >= ?", from.toEpochDay()) { int("n") }.single() }

    fun most(from: LocalDate, limit: Int): List<UsedKey> = db.tx {
        rows("SELECT k.id, k.username, sum(d.down) AS down, sum(d.up) AS up FROM key_day d JOIN guest_key k ON k.id = d.key_id WHERE d.day >= ? GROUP BY k.id ORDER BY sum(d.down + d.up) DESC LIMIT ?", from.toEpochDay(), limit) { usedKey() }
    }

    fun key(id: Long): UsedKey? = db.tx {
        rows("SELECT k.id, k.username, sum(v.down) AS down, sum(v.up) AS up FROM guest_key k JOIN visit v ON v.key_id = k.id WHERE k.id = ? GROUP BY k.id", id) { usedKey() }.singleOrNull()
    }

    /** Newest first. */
    fun visits(key: Long, limit: Int): List<Visit> = db.tx {
        rows("SELECT v.*, k.username FROM visit v JOIN guest_key k ON k.id = v.key_id WHERE k.id = ? ORDER BY v.from_at DESC LIMIT ?", key, limit) {
            Visit(text("router_id"), text("username"), time("from_at"), time("last_at"), traffic())
        }
    }

    /** Numbers of those keys that have a history. */
    fun numbers(usernames: Collection<String>): Map<String, Long> = db.tx {
        usernames.mapNotNull { name -> rows("SELECT id FROM guest_key WHERE username = ?", name) { long("id") }.singleOrNull()?.let { name to it } }.toMap()
    }

    private fun Row.traffic() = Traffic(long("down"), long("up"))
    private fun Row.usedKey() = UsedKey(long("id"), text("username"), traffic())

    private companion object { const val MONTH = "strftime('%Y-%m', day * 86400, 'unixepoch')" }
}

/** Divides an amount over the days it was counted in, evenly in time; nothing is lost in rounding. */
internal fun spread(amount: Traffic, from: Instant, until: Instant, zone: ZoneId): Map<LocalDate, Traffic> {
    val first = from.atZone(zone).toLocalDate()
    val last = maxOf(until, from).atZone(zone).toLocalDate()
    val whole = Duration.between(from, until).toSeconds().coerceAtLeast(1)
    fun by(day: LocalDate): Traffic {
        if (day == last) return amount
        val passed = Duration.between(from, day.plusDays(1).atStartOfDay(zone)).toSeconds().toDouble() / whole
        return Traffic((amount.down * passed).toLong(), (amount.up * passed).toLong())
    }
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }
        .associateWith { day -> if (day == first) by(day) else by(day) - by(day.minusDays(1)) }
}

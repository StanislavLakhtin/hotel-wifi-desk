package desk

import java.security.SecureRandom
import java.time.Clock
import java.time.Instant

/** What a guest can get. [profile] and [group] repeat the newest batches made by hand on the router. */
enum class Plan(val profile: String, val group: String, val days: Int, val mbps: Int) {
    GUEST("guest", "default", 14, 5),
    PRIORITY("priority", "priority", 14, 20),
    ONE_DAY("1day_priority", "priority", 1, 50),
}

/** Where a key is on its only road: planned, ready, issued, in use, ended. */
sealed interface Stage {
    data object Planned : Stage
    data object Ready : Stage
    data object Issued : Stage
    data class InUse(val until: Instant?) : Stage
    data object Ended : Stage
}

/** The stage is not stored: it follows from the facts, so the two can never disagree. */
data class Voucher(
    val id: Long,
    val plan: Plan,
    /** How many can be signed in with it at the same time. */
    val devices: Int,
    val username: String,
    /** Forgotten once the key has ended. */
    val password: Secret?,
    val onRouterAt: Instant?,
    val issuedAt: Instant?,
    val issuedBy: String?,
    /** An issued key without a room is a paper reserve card. */
    val room: String?,
    val started: Boolean,
    val endsAt: Instant?,
    val ended: Boolean,
) {
    fun stage(now: Instant): Stage = when {
        ended || endsAt != null && endsAt <= now -> Stage.Ended
        started -> Stage.InUse(endsAt)
        issuedAt != null -> Stage.Issued
        onRouterAt != null -> Stage.Ready
        else -> Stage.Planned
    }
}

data class Batch(
    val id: Long, val plan: Plan, val createdAt: Instant, val createdBy: String?,
    val size: Int, val onRouter: Int, val ready: Int, val issued: Int, val inUse: Int, val ended: Int,
) {
    val finished get() = onRouter == size
}

data class Stock(val plan: Plan, val ready: Int, val minimum: Int)

class NotEnoughKeys(val plan: Plan) : Exception("not enough ready keys of plan $plan")

class Vouchers(private val db: Db, private val clock: Clock) {

    /** A batch is its own task: the maker works while any key of any batch is missing on the router. */
    fun plan(plan: Plan, count: Int, by: Staff?): Long {
        require(count in 1..MAX_BATCH)
        return db.tx { addBatch(plan, count, by) }
    }

    /** Starts a batch for every plan whose ready and planned keys together are below the minimum. Until somebody sets one it is 0, so a new installation writes nothing to the router. */
    fun topUp() = db.tx {
        for (plan in Plan.entries) {
            val minimum = minimum(plan)
            val coming = coming(plan)
            if (coming < minimum) addBatch(plan, 2 * minimum - coming, null)
        }
    }

    /** Somebody at the desk needs this many keys and too few are ready: plans only those that are not on their way yet, so asking again adds nothing. */
    fun makeUp(plan: Plan, count: Int, by: Staff) = db.tx {
        val missing = count - coming(plan)
        if (missing > 0) addBatch(plan, missing, by)
    }

    fun issue(plan: Plan, count: Int, room: String?, by: Staff): List<Long> = db.tx {
        val ids = rows(
            """SELECT v.id FROM voucher v JOIN batch b ON b.id = v.batch_id
               WHERE b.plan = ? AND $READY ORDER BY v.id LIMIT ?""", plan, count,
        ) { long("id") }
        if (ids.size < count) throw NotEnoughKeys(plan)
        ids.onEach { run("UPDATE voucher SET issued_at = ?, issued_by = ?, room = ? WHERE id = ?", clock.instant(), by.id, room, it) }
    }

    /** Gives a room to a reserve card; a room once written stays. */
    fun assignRoom(id: Long, room: String) =
        db.tx { run("UPDATE voucher SET room = ? WHERE id = ? AND issued_at IS NOT NULL AND room IS NULL", room, id) }

    fun issued(room: String?, limit: Int = 50): List<Voucher> = db.tx {
        rows("$SELECT WHERE v.issued_at IS NOT NULL AND (? IS NULL OR v.room = ?) ORDER BY v.issued_at DESC, v.id DESC LIMIT ?", room, room, limit) { voucher() }
    }

    /** Keys that may be printed: issued and not ended. */
    fun printable(ids: Collection<Long>): List<Voucher> = db.tx {
        ids.mapNotNull { id -> rows("$SELECT WHERE v.id = ? AND v.issued_at IS NOT NULL AND v.password IS NOT NULL", id) { voucher() }.singleOrNull() }
    }.filter { it.stage(clock.instant()) != Stage.Ended }

    fun issuedAs(username: String): Voucher? =
        db.tx { rows("$SELECT WHERE v.username = ? AND v.issued_at IS NOT NULL", username) { voucher() }.singleOrNull() }

    fun roomsByUsername(): Map<String, String?> = db.tx {
        rows("SELECT username, room FROM voucher WHERE issued_at IS NOT NULL") { text("username") to textOrNull("room") }.toMap()
    }

    fun nextPlanned(): Voucher? = db.tx { rows("$SELECT WHERE v.on_router_at IS NULL ORDER BY v.id LIMIT 1") { voucher() }.singleOrNull() }

    fun markOnRouter(id: Long) = db.tx { run("UPDATE voucher SET on_router_at = ? WHERE id = ?", clock.instant(), id) }

    fun rename(id: Long) = db.tx { run("UPDATE voucher SET username = ? WHERE id = ? AND on_router_at IS NULL", freshUsername(), id) }

    /** Takes over what the router knows; returns how many unused keys there are that this application did not make. */
    fun learn(states: Map<String, KeyState>): Int = db.tx {
        val known = rows("SELECT id, username, started, ends_at, ended FROM voucher WHERE on_router_at IS NOT NULL AND ended = 0") {
            text("username") to (long("id") to (bool("started") to timeOrNull("ends_at")))
        }.toMap()
        for ((username, row) in known) {
            val (id, facts) = row
            when (val state = states[username]) {
                is KeyState.Running -> if (facts != true to state.until) run("UPDATE voucher SET started = 1, ends_at = ? WHERE id = ?", state.until, id)
                KeyState.Ended -> run("UPDATE voucher SET ended = 1, started = 1, password = NULL WHERE id = ?", id)
                KeyState.Waiting, null -> Unit
            }
        }
        val ours = rows("SELECT username FROM voucher") { text("username") }.toSet()
        states.count { (username, state) -> state == KeyState.Waiting && username !in ours }
    }

    fun stock(): List<Stock> = db.tx {
        Plan.entries.map { plan ->
            val ready = rows("SELECT count(*) AS n FROM voucher v JOIN batch b ON b.id = v.batch_id WHERE b.plan = ? AND $READY", plan) { int("n") }.single()
            Stock(plan, ready, minimum(plan))
        }
    }

    fun setMinimum(plan: Plan, minimum: Int) {
        require(minimum in 0..MAX_BATCH / 2)
        db.tx { run("INSERT INTO stock_minimum(plan, minimum) VALUES (?, ?) ON CONFLICT(plan) DO UPDATE SET minimum = excluded.minimum", plan, minimum) }
    }

    fun batches(limit: Int = 20): List<Batch> {
        val now = clock.instant()
        return db.tx {
            rows("SELECT b.id, b.plan, b.created_at, s.name FROM batch b LEFT JOIN staff s ON s.id = b.created_by ORDER BY b.id DESC LIMIT ?", limit) {
                Triple(long("id"), Plan.valueOf(text("plan")), time("created_at") to textOrNull("name"))
            }.map { (id, plan, created) ->
                val stages = rows("$SELECT WHERE v.batch_id = ?", id) { voucher().stage(now) }
                Batch(
                    id, plan, created.first, created.second, stages.size,
                    onRouter = stages.count { it != Stage.Planned }, ready = stages.count { it == Stage.Ready },
                    issued = stages.count { it == Stage.Issued }, inUse = stages.count { it is Stage.InUse }, ended = stages.count { it == Stage.Ended },
                )
            }
        }
    }

    private fun Tx.minimum(plan: Plan) =
        rows("SELECT minimum FROM stock_minimum WHERE plan = ?", plan) { int("minimum") }.singleOrNull() ?: 0

    /** Keys nobody has yet: ready ones and those still being made. */
    private fun Tx.coming(plan: Plan) = rows(
        """SELECT count(*) AS n FROM voucher v JOIN batch b ON b.id = v.batch_id
           WHERE b.plan = ? AND v.issued_at IS NULL AND v.started = 0 AND v.ended = 0""", plan,
    ) { int("n") }.single()

    private fun Tx.addBatch(plan: Plan, count: Int, by: Staff?): Long {
        val batch = insert("INSERT INTO batch(plan, devices, created_at, created_by) VALUES (?, ?, ?, ?)", plan, DEVICES, clock.instant(), by?.id)
        repeat(count) {
            run("INSERT INTO voucher(batch_id, username, password) VALUES (?, ?, ?)", batch, freshUsername(), fourSigns())
        }
        return batch
    }

    private fun Tx.freshUsername(): String = generateSequence(::fourSigns)
        .first { rows("SELECT 1 AS one FROM voucher WHERE username = ?", it) { true }.isEmpty() }

    private fun Row.voucher() = Voucher(
        id = long("id"), plan = Plan.valueOf(text("plan")), devices = int("devices"), username = text("username"), password = textOrNull("password")?.let(::Secret),
        onRouterAt = timeOrNull("on_router_at"), issuedAt = timeOrNull("issued_at"), issuedBy = textOrNull("issuer"), room = textOrNull("room"),
        started = bool("started"), endsAt = timeOrNull("ends_at"), ended = bool("ended"),
    )

    companion object {
        const val MAX_BATCH = 300

        /** For new batches. A batch keeps its own number, so a card always tells what its key can do. */
        const val DEVICES = 7

        /** As many cards as fit on one A4 sheet. */
        const val MAX_CARDS = 8

        private const val READY = "v.on_router_at IS NOT NULL AND v.issued_at IS NULL AND v.started = 0 AND v.ended = 0"
        private const val SELECT = """SELECT v.*, b.plan, b.devices, s.name AS issuer FROM voucher v
            JOIN batch b ON b.id = v.batch_id LEFT JOIN staff s ON s.id = v.issued_by"""

        /** Capitals and digits; O and I are left out because they look like 0 and 1. */
        private const val ALPHABET = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        private val random = SecureRandom()
        /** The name of a key, and its password: short enough to type from paper on a phone. */
        private fun fourSigns() = String(CharArray(4) { ALPHABET[random.nextInt(ALPHABET.length)] })
    }
}

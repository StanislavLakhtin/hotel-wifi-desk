package desk

import kotlinx.coroutines.delay
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** An invented hotel, so that every screen can be seen without touching the real router. */
class SimulatedRouter(private val clock: Clock) : Router {
    private val made = ConcurrentHashMap<String, KeyState>()
    private val load = mapOf(
        "Reception" to 5, "Restaurant" to 6, "Terrace" to 4, "Spa" to 0, "Outdoor_1" to 4, "Outdoor_2" to 2, "Outdoor_3" to 5, "Outdoor_4" to 1,
        "101" to 0, "103" to 1, "107" to 2, "111" to 0, "202" to 2, "204" to 1, "301" to 3, "501" to 2, "Office" to 2, "Private" to 1, "Server_room" to 0,
    )

    override suspend fun look(): NetworkView {
        val hosts = listOf("iPhone", "Galaxy-S24", "MacBook", null, "Android")
        val devices = load.entries.flatMapIndexed { p, (point, n) ->
            List(n) { i ->
                val known = (p + i) % 7 == 3
                Device(
                    point, username = if (known) null else made.keys.elementAtOrNull(p * 3 + i) ?: "older", knownAs = if (known) "Hotel printer" else null,
                    hostName = hosts[(p + i) % hosts.size], signal = -48 - (p * 7 + i * 5) % 35, since = clock.instant() - Duration.ofMinutes(9L + p * 13 + i * 31),
                )
            }
        }
        return NetworkView(load.keys, devices)
    }

    override suspend fun keyStates(): Map<String, KeyState> = made + (1..190).associate { "older$it" to KeyState.Waiting }

    override suspend fun visits(from: Instant, until: Instant): List<Visit> = inventVisits(clock.instant()).filter { it.last > from && it.last <= until }

    override suspend fun line() = LineCounter("line", clock.instant().epochSecond.let { Traffic(it * 1_400_000, it * 300_000) })

    override suspend fun create(key: NewKey): Creation {
        delay(150)
        made[key.username] = KeyState.Waiting
        return Creation.DONE
    }
}

/** A week behind, one point out of order, a stock of keys and the login "demo", for an empty development database. */
fun inventPast(db: Db, staff: StaffRoom, vouchers: Vouchers, now: Instant) {
    if (staff.all().isEmpty()) {
        staff.hire("demo", "Demo", Secret("demo-demo-demo"), admin = true, lang = Lang.EN)
        for ((plan, minimum) in mapOf(Plan.GUEST to 50, Plan.PRIORITY to 20, Plan.ONE_DAY to 10)) vouchers.setMinimum(plan, minimum)
    }
    inventNetwork(db, now)
    inventUsage(db, now)
}

/** The same past at every call: two months of evenings, busier towards the weekend. */
private fun inventVisits(now: Instant): List<Visit> = (0L..58).flatMap { back ->
    val day = now.truncatedTo(ChronoUnit.DAYS) - Duration.ofDays(back)
    val chance = Random(day.epochSecond)
    List(20 + chance.nextInt(12) + if (day.epochSecond / 86_400 % 7 in 1..2) 12 else 0) { n ->
        val from = day + Duration.ofMinutes(chance.nextLong(4 * 60, 18 * 60))
        Visit("*$back-$n", "older${(back / 9 * 30 + chance.nextInt(45)) % 190 + 1}", from, from + Duration.ofMinutes(chance.nextLong(5, 400)), Traffic(chance.nextLong(5_000_000, 4_000_000_000), chance.nextLong(1_000_000, 700_000_000)))
    }
}.filter { it.last <= now }

private fun inventUsage(db: Db, now: Instant) = db.tx {
    // The first reading then takes one step instead of twenty.
    run("INSERT INTO usage_read(one, until_at) VALUES (1, ?) ON CONFLICT(one) DO NOTHING", now - Watch.USAGE_STEP + Duration.ofHours(1))
    for (back in 1L..12) run("INSERT INTO line_day(day, down, up) VALUES (?, ?, ?) ON CONFLICT(day) DO NOTHING", now.epochSecond / 86_400 - back, 110_000_000_000 + back % 5 * 9_000_000_000, 20_000_000_000)
}

private fun inventNetwork(db: Db, now: Instant) = db.tx {
    if (rows("SELECT id FROM uplink_span LIMIT 1") { true }.isNotEmpty()) return@tx
    fun hoursAgo(h: Double) = now - Duration.ofSeconds((h * 3600).toLong())
    val story = listOf(
        Triple(true, 168.0, 152.0), Triple(true, 147.5, 116.0), Triple(false, 116.0, 114.8), Triple(true, 114.8, 60.0),
        Triple(false, 60.0, 59.6), Triple(true, 59.6, 51.0), Triple(true, 48.5, 4.3), Triple(false, 4.3, 4.0), Triple(true, 4.0, 0.0),
    )
    for ((online, from, until) in story) run("INSERT INTO uplink_span(online, from_at, until_at) VALUES (?, ?, ?)", online, hoursAgo(from), hoursAgo(until))
    run("INSERT INTO point(identity, label, seen_at) VALUES ('503', '503', ?)", hoursAgo(5.0))
}

package desk

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

val zone: ZoneId = ZoneId.of("Africa/Dar_es_Salaam")

class HandClock(var at: Instant = Instant.parse("2026-12-25T09:00:00Z")) : Clock() {
    override fun instant() = at
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?) = this
    fun pass(time: Duration) { at += time }
}

fun freshFile(): Path = Files.createTempDirectory("desk").resolve("desk.db")

private val unusedRouter = RouterConfig.Real(URI("https://router.test"), "", RouterLogin("r", Secret("")), RouterLogin("w", Secret("")))

/** A router whose behaviour the test decides. */
class StubRouter : Router {
    val created = mutableListOf<NewKey>()
    var answer: (NewKey) -> Creation = { Creation.DONE }
    var states = emptyMap<String, KeyState>()
    override suspend fun look() = NetworkView(setOf("Spa"), emptyList())
    override suspend fun keyStates() = states
    var visits = emptyList<Visit>()
    val asked = mutableListOf<Pair<Instant, Instant>>()
    override suspend fun visits(from: Instant, until: Instant): List<Visit> { asked += from to until; return visits.filter { it.last > from && it.last <= until } }
    override suspend fun line() = LineCounter("line", Traffic(0, 0))
    override suspend fun create(key: NewKey): Creation { created += key; return answer(key) }
}

class World(val file: Path = freshFile(), val clock: HandClock = HandClock()) {
    val db = Db(file)
    val staff = StaffRoom(db, clock)
    val vouchers = Vouchers(db, clock)
    val uplink = Uplink(db)
    val points = Points(db, clock)
    val usage = Usage(db, zone)
    val router = StubRouter()
    val watch = Watch(router, { true }, vouchers, uplink, points, usage, clock)
    val config = Config(file, 0, URI("https://wifi.test"), zone, unusedRouter, GuestNetwork("Test net", Secret("wifi-pass-77"), "login.test"))
    val desk = Desk(config, staff, vouchers, uplink, points, usage, watch, clock)

    fun hire(login: String, admin: Boolean = false): Staff {
        check(staff.hire(login, login.replaceFirstChar(Char::uppercase), Secret(PASSWORD), admin, Lang.EN))
        return staff.all().single { it.login == login }
    }

    suspend fun makeAll() { while (watch.makeNext()) Unit }

    companion object { const val PASSWORD = "correct horse" }
}

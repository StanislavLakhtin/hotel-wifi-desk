package desk

import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UsageTest {
    private val world = World()
    private val usage = world.usage
    private val today = LocalDate.parse("2026-12-25")
    private fun at(text: String) = java.time.LocalDateTime.parse(text).atZone(zone).toInstant()
    private fun visit(last: String, down: Long, id: String = "*1", user: String = "K7M2") = Visit(id, user, at("2026-12-24T22:00"), at(last), Traffic(down, 10))
    private fun guests(day: LocalDate) = usage.days(day, day).single().guests.down

    @Test
    fun `a visit read again adds only its growth, to the days it grew in`() {
        usage.learn(listOf(visit("2026-12-24T23:00", 100)), at("2026-12-24T23:00"))
        repeat(3) { usage.learn(listOf(visit("2026-12-25T01:00", 300)), at("2026-12-25T01:00")) }
        assertEquals(200, guests(today.minusDays(1)))
        assertEquals(100, guests(today))
        assertEquals(300, usage.key(usage.numbers(listOf("K7M2")).values.single())!!.traffic.down)
        assertEquals(1, usage.keysUsed(today.minusDays(6)))
    }

    @Test
    fun `nothing is lost when an amount is divided over days`() {
        val whole = Traffic(1_000_000_007, 13)
        val parts = spread(whole, at("2026-12-01T17:23"), at("2026-12-09T03:11"), zone)
        assertEquals(9, parts.size)
        assertEquals(whole, parts.values.reduce(Traffic::plus))
        assertTrue(parts.values.all { it.down >= 0 && it.up >= 0 })
        assertEquals(mapOf(today to whole), spread(whole, at("2026-12-25T05:00"), at("2026-12-25T05:00"), zone))
    }

    @Test
    fun `the past is read in steps, then once an hour, and a power cut is caught up`() = runBlocking {
        val start = world.clock.at
        world.router.visits = listOf(visit("2026-12-25T01:00", 300))
        var steps = 0
        while (usage.readUntil() != start) { world.watch.readUsage(); steps++ }
        assertEquals(19, steps)
        assertTrue(world.router.asked.zipWithNext().all { (a, b) -> b.first < a.second }, "no gap between the steps")
        world.clock.pass(Duration.ofMinutes(59)); world.watch.readUsage()
        assertEquals(19, world.router.asked.size, "the router is left in peace")
        world.clock.pass(Duration.ofHours(9)); world.watch.readUsage()
        assertEquals(20, world.router.asked.size)
        assertEquals(world.clock.at, usage.readUntil())
        assertEquals(300, guests(today) + guests(today.minusDays(1)))
    }

    @Test
    fun `the line is counted from the first look and survives a restart of the router`() {
        fun look(time: String, down: Long) = usage.line(LineCounter("line", Traffic(down, 0)), at(time))
        look("2026-12-25T10:00", 5_000); look("2026-12-25T10:05", 5_700); look("2026-12-25T10:10", 40)
        assertEquals(740, usage.days(today, today).single().line!!.down)
    }

    @Test
    fun `months count a key once`() {
        usage.learn(listOf(visit("2026-12-24T23:00", 100), visit("2026-12-25T01:00", 50, id = "*2"), visit("2026-12-24T23:00", 7, id = "*3", user = "9XDA")), Instant.EPOCH)
        assertEquals(listOf(2 to 157L), usage.months().map { it.keys to it.guests.down })
    }

    @Test
    fun `volumes are short and speak the reader's language`() {
        world.hire("amina")
        fun said(lang: Lang) = Reader(world.staff.all().single().copy(lang = lang), zone, world.clock.at, NetworkSummary(true, 1, 1)).let { r ->
            listOf(0L, 450_000, 73_000_000, 999_999_999, 1_250_000_000, 185_400_000_000, 3_572_000_000_000).map(r::volume).map { it.replace('\u00a0', ' ') }
        }
        assertEquals(listOf("0 MB", "0 MB", "73 MB", "1000 MB", "1.3 GB", "185 GB", "3.6 TB"), said(Lang.EN))
        assertEquals("3,6 ТБ", said(Lang.RU).last())
        assertTrue(Locale.getAvailableLocales().any { it.language == "sw" })
    }
}

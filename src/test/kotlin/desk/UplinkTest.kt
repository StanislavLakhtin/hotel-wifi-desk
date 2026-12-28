package desk

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class UplinkTest {
    private val uplink = World().uplink
    private val noon = Instant.parse("2026-12-25T09:00:00Z") // 12:00 on Zanzibar

    private fun probe(online: Boolean, from: Long, until: Long) = (from..until step 15).forEach { uplink.record(online, noon.plusSeconds(it)) }

    @Test
    fun `answers join into spans and silence stays a gap`() {
        probe(true, 0, 600); probe(false, 615, 900); probe(true, 915, 1200)
        probe(true, 5000, 6000) // the server had no power between 1200 and 5000
        val spans = uplink.since(noon.minusSeconds(1))
        assertEquals(listOf(true, false, true, true), spans.map(Span::online))
        assertEquals(Duration.ofSeconds(300), spans[1].length)
        assertEquals(noon.plusSeconds(1200) to noon.plusSeconds(5000), spans[2].until to spans[3].from)
    }

    @Test
    fun `a day is covered whole, without holes and overlaps`() {
        probe(true, 0, 600); probe(false, 615, 900); probe(true, 5000, 6000)
        val now = noon.plusSeconds(6010)
        val (today, yesterday) = dayStrips(uplink.since(noon.minusSeconds(90_000)), now, zone, 2)
        assertEquals(listOf(Mark.NO_DATA, Mark.ONLINE, Mark.OUTAGE, Mark.NO_DATA, Mark.ONLINE, Mark.FUTURE), today.pieces.map(Piece::mark))
        today.pieces.zipWithNext { a, b -> assertEquals(a.until, b.from) }
        assertEquals(Duration.ofDays(1), today.length)
        assertEquals(now, today.pieces.last().from)
        assertEquals(listOf(Mark.NO_DATA), yesterday.pieces.map(Piece::mark))
    }

    @Test
    fun `a span over midnight is cut between two days`() {
        val midnight = Instant.parse("2026-12-24T21:00:00Z")
        val span = Span(false, midnight.minusSeconds(600), midnight.plusSeconds(300))
        val (today, yesterday) = dayStrips(listOf(span), noon, zone, 2)
        assertEquals(Duration.ofSeconds(300), today.pieces.first().let { Duration.between(it.from, it.until) })
        assertEquals(Duration.ofSeconds(600), yesterday.pieces.last().let { Duration.between(it.from, it.until) })
    }
}

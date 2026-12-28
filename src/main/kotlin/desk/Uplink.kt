package desk

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** An unbroken stretch of the same answer. A time without a span is a time without data. */
data class Span(val online: Boolean, val from: Instant, val until: Instant) {
    val length: Duration get() = Duration.between(from, until)
}

class Uplink(private val db: Db) {
    /** Prolongs the last span, or starts a new one when the answer changed or the application was silent. */
    fun record(online: Boolean, at: Instant) = db.tx {
        val last = last()
        val silent = last == null || Duration.between(last.second.until, at) > SILENCE
        when {
            silent -> add(online, at, at)
            last.second.online == online -> run("UPDATE uplink_span SET until_at = ? WHERE id = ?", at, last.first)
            else -> add(online, last.second.until, at)
        }
    }

    fun last(): Span? = db.tx { last()?.second }

    fun since(from: Instant): List<Span> = db.tx {
        rows("SELECT * FROM uplink_span WHERE until_at > ? ORDER BY from_at", from) { span() }
    }

    private fun Tx.last() = rows("SELECT * FROM uplink_span ORDER BY id DESC LIMIT 1") { long("id") to span() }.singleOrNull()
    private fun Tx.add(online: Boolean, from: Instant, until: Instant) =
        run("INSERT INTO uplink_span(online, from_at, until_at) VALUES (?, ?, ?)", online, from, until)

    private fun Row.span() = Span(bool("online"), time("from_at"), time("until_at"))

    companion object {
        val SILENCE: Duration = Duration.ofMinutes(1)
    }
}

enum class Mark { ONLINE, OUTAGE, NO_DATA, FUTURE }
data class Piece(val mark: Mark, val from: Instant, val until: Instant)
data class DayStrip(val day: LocalDate, val pieces: List<Piece>) {
    val length: Duration get() = Duration.between(pieces.first().from, pieces.last().until)
}

/** Cuts the spans into whole days, newest first; what no span covers is NO_DATA, or FUTURE after [now]. */
fun dayStrips(spans: List<Span>, now: Instant, zone: ZoneId, days: Int): List<DayStrip> {
    val today = now.atZone(zone).toLocalDate()
    return (0L until days).map { back ->
        val day = today.minusDays(back)
        val start = day.atStartOfDay(zone).toInstant()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
        val pieces = buildList {
            var at = start
            fun gapTo(to: Instant) {
                if (at < minOf(to, now)) add(Piece(Mark.NO_DATA, at, minOf(to, now)))
                if (maxOf(at, now) < to) add(Piece(Mark.FUTURE, maxOf(at, now), to))
                at = maxOf(at, to)
            }
            for (span in spans.filter { it.until > start && it.from < end }) {
                gapTo(maxOf(span.from, start))
                val until = minOf(span.until, end)
                if (until > at) add(Piece(if (span.online) Mark.ONLINE else Mark.OUTAGE, at, until))
                at = maxOf(at, until)
            }
            // A few seconds since the last probe are not a gap.
            val tail = lastOrNull()?.takeIf { it.mark != Mark.NO_DATA && at < now && Duration.between(at, now) <= Uplink.SILENCE }
            if (tail != null) { set(lastIndex, tail.copy(until = minOf(now, end))); at = minOf(now, end) }
            gapTo(end)
        }
        DayStrip(day, pieces)
    }
}

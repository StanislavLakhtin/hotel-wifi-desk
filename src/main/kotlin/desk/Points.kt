package desk

import java.time.Clock
import java.time.Duration
import java.time.Instant

/** The router forgets a point the moment it loses it, so the list of expected points lives here. */
data class Point(val identity: String, val label: String, val seenAt: Instant) {
    fun lostAt(now: Instant): Boolean = Duration.between(seenAt, now) > PATIENCE

    companion object {
        val PATIENCE: Duration = Duration.ofMinutes(2)
    }
}

class Points(private val db: Db, private val clock: Clock) {
    fun saw(identities: Set<String>) = db.tx {
        for (identity in identities) {
            run(
                "INSERT INTO point(identity, label, seen_at) VALUES (?, ?, ?) ON CONFLICT(identity) DO UPDATE SET seen_at = excluded.seen_at",
                identity, identity.replace('_', ' '), clock.instant(),
            )
        }
    }

    fun all(): List<Point> = db.tx { rows("SELECT * FROM point ORDER BY label") { Point(text("identity"), text("label"), time("seen_at")) } }
    fun rename(identity: String, label: String) = db.tx { run("UPDATE point SET label = ? WHERE identity = ?", label, identity) }
    fun forget(identity: String) = db.tx { run("DELETE FROM point WHERE identity = ?", identity) }
}

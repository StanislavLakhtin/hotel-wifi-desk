package desk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Answers whether the internet is reachable from the hotel. */
fun interface Probe {
    suspend fun online(): Boolean
}

/** Two independent addresses, no names: a broken DNS server is not a broken uplink. */
object InternetProbe : Probe {
    private val targets = listOf("1.1.1.1", "8.8.8.8")

    override suspend fun online() = targets.any { reaches(it) } || run { delay(3.seconds); targets.any { reaches(it) } }

    private suspend fun reaches(address: String): Boolean = runInterruptible(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(address, 443), 3_000) } }.isSuccess
    }
}

data class Seen(val view: NetworkView, val at: Instant)

/** Everything that happens without a person: watching the network and making planned keys. */
class Watch(
    private val router: Router, private val probe: Probe, private val vouchers: Vouchers,
    private val uplink: Uplink, private val points: Points, private val usage: Usage, private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(Watch::class.java)

    private val lastSeen = MutableStateFlow<Seen?>(null)
    val seen: StateFlow<Seen?> = lastSeen

    private val foreign = MutableStateFlow<Int?>(null)
    /** Unused keys made before this application. */
    val foreignKeys: StateFlow<Int?> = foreign

    private val makerStuck = MutableStateFlow(false)
    /** True while the router refuses or does not answer to the key maker. */
    val stuck: StateFlow<Boolean> = makerStuck

    fun start(scope: CoroutineScope) {
        scope.every(15.seconds, "uplink") { uplink.record(probe.online(), clock.instant()) }
        scope.every(30.seconds, "network") {
            val view = router.look()
            points.saw(view.points)
            lastSeen.value = Seen(view, clock.instant())
        }
        scope.every(5.minutes, "key states") { foreign.value = vouchers.learn(router.keyStates()) }
        scope.every(5.minutes, "line") { router.line()?.let { usage.line(it, clock.instant()) } }
        scope.every(1.minutes, "usage") { readUsage() }
        scope.every(5.seconds, "key maker") {
            try {
                vouchers.topUp()
                while (makeNext()) makerStuck.value = false
                makerStuck.value = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                makerStuck.value = true
                throw e
            }
        }
    }

    /** One step towards now. A long past is read in pieces, with a pause after each, so that the router has time for its guests. */
    suspend fun readUsage() {
        val now = clock.instant()
        val from = usage.readUntil() ?: (now - PAST)
        if (java.time.Duration.between(from, now) < USAGE_PAUSE) return
        val until = minOf(from + USAGE_STEP, now)
        usage.learn(router.visits(from - CLOCKS_DIFFER, until), until)
    }

    /** Puts one planned key on the router; false when none is left. */
    suspend fun makeNext(): Boolean {
        val next = vouchers.nextPlanned() ?: return false
        when (router.create(NewKey(next.id, next.plan, next.devices, next.username, checkNotNull(next.password)))) {
            Creation.DONE -> vouchers.markOnRouter(next.id)
            Creation.NAME_TAKEN -> vouchers.rename(next.id)
        }
        return true
    }

    private fun CoroutineScope.every(pause: Duration, name: String, work: suspend () -> Unit) = launch {
        var failing = false
        while (isActive) {
            try {
                work()
                if (failing) log.info("{} works again", name)
                failing = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only the kind of failure: a library may put a reply into the message.
                if (!failing) log.warn("{} failed: {}{}", name, e::class.simpleName, (e as? RouterRefused)?.let { " " + it.status } ?: "")
                failing = true
            }
            delay(if (failing) maxOf(pause, 20.seconds) else pause)
        }
    }

    companion object {
        /** How far back the first reading looks. */
        val PAST: java.time.Duration = java.time.Duration.ofDays(3 * 365)
        val USAGE_STEP: java.time.Duration = java.time.Duration.ofDays(60)
        /** Every reading costs the router half a minute of work, however little has changed. */
        val USAGE_PAUSE: java.time.Duration = java.time.Duration.ofHours(1)
        private val CLOCKS_DIFFER = java.time.Duration.ofMinutes(5)
    }
}

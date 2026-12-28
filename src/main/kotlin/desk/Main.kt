package desk

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.time.Clock
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val config = try {
        Config.from(System.getenv())
    } catch (e: Exception) {
        System.err.println("Cannot start: ${e.message}")
        exitProcess(2)
    }
    val clock = Clock.systemUTC()
    val db = Db(config.database)
    val staff = StaffRoom(db, clock)

    if (args.firstOrNull() == "admin") return appointAdmin(staff, args.getOrNull(1), args.drop(2).joinToString(" "))

    val vouchers = Vouchers(db, clock)
    val uplink = Uplink(db)
    val points = Points(db, clock)
    val usage = Usage(db, config.zone)
    val router = when (val r = config.router) {
        RouterConfig.Simulated -> SimulatedRouter(clock).also { inventPast(db, staff, vouchers, clock.instant()) }
        is RouterConfig.Real -> RestRouter(r, config.zone, clock)
    }
    val watch = Watch(router, InternetProbe, vouchers, uplink, points, usage, clock)

    val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    watch.start(background)
    val server = embeddedServer(Netty, port = config.port, host = config.listen) { web(Desk(config, staff, vouchers, uplink, points, usage, watch, clock)) }
    Runtime.getRuntime().addShutdownHook(Thread { background.cancel(); server.stop(500, 2_000); db.close() })
    server.start(wait = true)
}

/** An administrator is made at the server's own terminal, so there is no default password, and a forgotten one is replaced the same way. */
private fun appointAdmin(staff: StaffRoom, login: String?, name: String) {
    val console = System.console()
    if (login == null || console == null) {
        System.err.println("Usage, in an interactive terminal: admin <login> <name>")
        exitProcess(2)
    }
    val password = choosePassword(::println) { prompt -> console.readPassword("%s: ", prompt)?.let { Secret(String(it)) } } ?: exitProcess(2)
    staff.appoint(login, name.ifBlank { login }, password)
    println("Administrator $login can sign in with this password")
}

/** Typing is invisible, so only two equal entries count. Returns null when the input ends. */
internal fun choosePassword(say: (String) -> Unit, ask: (String) -> Secret?): Secret? {
    while (true) {
        val first = ask("New password") ?: return null
        if (first.reveal().length < StaffRoom.SHORTEST_PASSWORD) {
            say("The password needs at least ${StaffRoom.SHORTEST_PASSWORD} characters")
            continue
        }
        val second = ask("The same password again") ?: return null
        if (first.reveal() == second.reveal()) return first
        say("The two passwords differ, try again")
    }
}

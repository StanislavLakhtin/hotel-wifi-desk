package desk

import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.auth.session
import io.ktor.server.html.respondHtml
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.csrf.CSRF
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.sessions.SessionSerializer
import io.ktor.server.sessions.Sessions
import io.ktor.server.sessions.clear
import io.ktor.server.sessions.cookie
import io.ktor.server.sessions.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

data class Token(val value: String) {
    override fun toString() = "hidden"
}

private object PlainToken : SessionSerializer<Token> {
    override fun serialize(session: Token) = session.value
    override fun deserialize(text: String) = Token(text)
}

class Desk(
    val config: Config, val staff: StaffRoom, val vouchers: Vouchers,
    val uplink: Uplink, val points: Points, val usage: Usage, val watch: Watch, val clock: Clock,
)

fun Application.web(desk: Desk) {
    val log = LoggerFactory.getLogger("desk.web")
    val origin = desk.config.publicUrl.toString().trimEnd('/')

    install(XForwardedHeaders)
    install(DefaultHeaders) {
        header("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; frame-src 'self'; form-action 'self'; frame-ancestors 'self'; base-uri 'none'")
        header("X-Content-Type-Options", "nosniff")
        header("Referrer-Policy", "same-origin")
        header(HttpHeaders.CacheControl, "no-store")
    }
    install(CSRF) { allowOrigin(origin) }
    install(Sessions) {
        cookie<Token>("desk") {
            serializer = PlainToken
            cookie.httpOnly = true
            cookie.secure = desk.config.publicUrl.scheme == "https"
            cookie.extensions["SameSite"] = "Strict"
            cookie.encoding = CookieEncoding.RAW
            cookie.maxAgeInSeconds = StaffRoom.SHIFT.toSeconds()
        }
    }
    install(Authentication) {
        session<Token>("staff") {
            validate { desk.staff.bySession(it.value) }
            challenge { call.respondRedirect("/login") }
        }
    }
    install(StatusPages) {
        exception<BadRequestException> { call, _ -> call.problem(HttpStatusCode.BadRequest) { it.mistake } }
        exception<Throwable> { call, cause ->
            log.error("request failed: {} at {}", cause::class.simpleName, cause.stackTrace.firstOrNull { it.className.startsWith("desk.") })
            call.problem(HttpStatusCode.InternalServerError) { it.mistake }
        }
    }

    routing {
        staticResources("/static", "static")

        get("/login") { call.respondHtml { loginPage(call.browserLang(), null) } }
        post("/login") {
            val form = call.receiveParameters()
            when (val answer = desk.staff.signIn(form.need("login"), Secret(form.need("password")))) {
                is SignIn.Welcome -> { call.sessions.set(Token(answer.token)); call.respondRedirect("/") }
                SignIn.Wrong -> call.respondHtml(HttpStatusCode.Unauthorized) { loginPage(call.browserLang(), call.browserLang().words.wrongPassword) }
                is SignIn.TooOften -> call.respondHtml(HttpStatusCode.TooManyRequests) {
                    loginPage(call.browserLang(), call.browserLang().words.waitSeconds(answer.wait.toSeconds() + 1))
                }
            }
        }

        authenticate("staff") {
            post("/logout") {
                call.sessions.get<Token>()?.let { desk.staff.signOut(it.value) }
                call.sessions.clear<Token>()
                call.respondRedirect("/login")
            }
            post("/lang") {
                val form = call.receiveParameters()
                desk.staff.setLang(me.id, form.choice<Lang>("lang"))
                call.respondRedirect(Tab.entries.find { it.path == form["back"] }?.path ?: "/")
            }

            get("/") {
                val r = reader(desk)
                val room = call.request.queryParameters["room"]?.trim()?.takeIf(String::isNotEmpty)
                val fresh = desk.vouchers.printable(call.ids("fresh"))
                val issued = desk.vouchers.issued(room)
                call.respondHtml {
                    issuePage(
                        r,
                        IssueView(
                            desk.vouchers.stock(), fresh, print = fresh.isNotEmpty() && "print" in call.request.queryParameters,
                            issued = issued, histories = desk.usage.numbers(issued.map(Voucher::username)), room = room,
                            problem = when (call.request.queryParameters["problem"]) { "room" -> r.words.badRoom; "stock" -> r.words.notEnough; else -> null },
                        ),
                    )
                }
            }
            post("/issue") {
                val form = call.receiveParameters()
                val room = form.room() ?: return@post call.respondRedirect("/?problem=room")
                issueAndPrint(desk, form.choice<Plan>("plan"), form.number("count", 1..Vouchers.MAX_CARDS), room)
            }
            post("/voucher/room") {
                val form = call.receiveParameters()
                val room = form.room() ?: return@post call.respondRedirect("/?problem=room")
                desk.vouchers.assignRoom(form.id(), room)
                call.respondRedirect("/")
            }
            get("/print") {
                val keys = desk.vouchers.printable(call.ids("ids"))
                call.respondHtml { printPage(keys, desk.config.guests) }
            }

            get("/network") {
                val r = reader(desk)
                val points = desk.points.all()
                val from = r.now.atZone(desk.config.zone).toLocalDate().minusDays(6).atStartOfDay(desk.config.zone).toInstant()
                val spans = desk.uplink.since(from)
                call.respondHtml {
                    networkPage(
                        r,
                        NetworkPageView(
                            desk.uplink.last(), spans, dayStrips(spans, r.now, desk.config.zone, 7), points, desk.watch.seen.value,
                            desk.vouchers.roomsByUsername(), call.request.queryParameters["point"] ?: points.firstOrNull()?.identity,
                        ),
                    )
                }
            }

            get("/stock") {
                val r = reader(desk)
                call.respondHtml { stockPage(r, StockView(desk.vouchers.stock(), desk.vouchers.batches(), desk.watch.foreignKeys.value, desk.watch.stuck.value)) }
            }
            post("/stock/batch") {
                val form = call.receiveParameters()
                desk.vouchers.plan(form.choice<Plan>("plan"), form.number("count", 1..Vouchers.MAX_BATCH), me)
                call.respondRedirect("/stock")
            }
            post("/stock/minimum") {
                val form = call.receiveParameters()
                desk.vouchers.setMinimum(form.choice<Plan>("plan"), form.number("minimum", 0..Vouchers.MAX_BATCH / 2))
                call.respondRedirect("/stock")
            }
            post("/stock/reserve") { issueAndPrint(desk, Plan.GUEST, Vouchers.MAX_CARDS, room = null) }

            post("/points/rename") {
                val form = admin { call.receiveParameters() } ?: return@post
                desk.points.rename(form.need("identity"), form.need("label").trim().take(40))
                call.respondRedirect("/network?point=${form.need("identity").encodeURLParameter()}")
            }
            post("/points/forget") {
                val form = admin { call.receiveParameters() } ?: return@post
                desk.points.forget(form.need("identity"))
                call.respondRedirect("/network")
            }

            get("/usage") {
                val r = admin { reader(desk) } ?: return@get
                val days = desk.usage.days(r.today.minusDays(29), r.today)
                val periods = listOf(1, 7, 30).map { n ->
                    UsageView.Period(n, days.takeLast(n).fold(Traffic.NONE) { sum, d -> sum + d.guests }, desk.usage.keysUsed(r.today.minusDays(n - 1L)))
                }
                call.respondHtml {
                    usagePage(r, UsageView(desk.usage.readUntil(), days, periods, desk.usage.months(), desk.usage.most(r.today.minusDays(6), 10), desk.vouchers.roomsByUsername()))
                }
            }
            get("/history") {
                val r = reader(desk)
                val key = call.request.queryParameters["key"]?.toLongOrNull()?.let(desk.usage::key) ?: return@get call.respondRedirect("/")
                val voucher = desk.vouchers.issuedAs(key.username)
                // The desk looks after the keys it issued; the rest are for administrators.
                if (voucher == null) admin { } ?: return@get
                call.respondHtml { historyPage(r, HistoryView(key, voucher, desk.usage.visits(key.id, 200))) }
            }

            get("/staff") {
                val r = admin { reader(desk) } ?: return@get
                val problem = when (call.request.queryParameters["problem"]) { "login" -> r.words.loginTaken; "password" -> r.words.shortPassword(StaffRoom.SHORTEST_PASSWORD); else -> null }
                call.respondHtml { staffPage(r, desk.staff.all(), problem) }
            }
            post("/staff/add") {
                val form = admin { call.receiveParameters() } ?: return@post
                val password = form.newPassword() ?: return@post call.respondRedirect("/staff?problem=password")
                val hired = desk.staff.hire(form.need("login").take(40), form.need("name").take(60), password, admin = "admin" in form, lang = Lang.EN)
                call.respondRedirect(if (hired) "/staff" else "/staff?problem=login")
            }
            post("/staff/access") {
                val form = admin { call.receiveParameters() } ?: return@post
                if (form.id() != me.id) desk.staff.setActive(form.id(), form.need("active").toBooleanStrict())
                call.respondRedirect("/staff")
            }
            post("/staff/password") {
                val form = admin { call.receiveParameters() } ?: return@post
                val password = form.newPassword() ?: return@post call.respondRedirect("/staff?problem=password")
                desk.staff.setPassword(form.id(), password)
                call.respondRedirect("/staff")
            }
        }
    }
}

private val RoutingContext.me: Staff get() = call.principal<Staff>()!!

/** Runs [block] for an administrator; anybody else gets a refusal and null comes back. */
private suspend fun <T : Any> RoutingContext.admin(block: suspend () -> T): T? {
    if (me.admin) return block()
    call.problem(HttpStatusCode.Forbidden, me.lang) { it.notAllowed }
    return null
}

/** Addresses carry only numbers of keys: names and passwords must not settle in browser history. */
private suspend fun RoutingContext.issueAndPrint(desk: Desk, plan: Plan, count: Int, room: String?) = try {
    call.respondRedirect("/?fresh=${desk.vouchers.issue(plan, count, room, me).joinToString(",")}&print=1")
} catch (_: NotEnoughKeys) {
    desk.vouchers.makeUp(plan, count, me)
    call.respondRedirect("/?problem=stock")
}

private fun RoutingContext.reader(desk: Desk): Reader {
    val now = desk.clock.instant()
    val points = desk.points.all()
    val online = desk.uplink.last()?.takeIf { Duration.between(it.until, now) <= Uplink.SILENCE }?.online
    return Reader(me, desk.config.zone, now, NetworkSummary(online, points.count { !it.lostAt(now) }, points.size))
}

private suspend fun ApplicationCall.problem(status: HttpStatusCode, lang: Lang = browserLang(), text: (Words) -> String) =
    respondHtml(status) { messagePage(lang, text) }

private fun ApplicationCall.browserLang() = Lang.preferred(request.headers[HttpHeaders.AcceptLanguage])
private fun ApplicationCall.ids(name: String): List<Long> =
    request.queryParameters[name].orEmpty().split(",").mapNotNull(String::toLongOrNull).distinct().take(Vouchers.MAX_CARDS)

private fun Parameters.need(name: String): String = this[name]?.takeIf(String::isNotBlank) ?: throw BadRequestException("missing field")
private fun Parameters.id(): Long = need("id").toLongOrNull() ?: throw BadRequestException("bad number")
private fun Parameters.number(name: String, range: IntRange): Int = need(name).toIntOrNull()?.takeIf { it in range } ?: throw BadRequestException("bad number")
private inline fun <reified E : Enum<E>> Parameters.choice(name: String): E = enumValues<E>().find { it.name == this[name] } ?: throw BadRequestException("bad choice")
private val roomShape = Regex("[\\p{L}\\p{N} -]{1,12}")
private fun Parameters.room(): String? = this["room"]?.trim()?.takeIf(roomShape::matches)
private fun Parameters.newPassword(): Secret? = this["password"]?.takeIf { it.length >= StaffRoom.SHORTEST_PASSWORD }?.let(::Secret)

internal fun String.urlEncoded() = encodeURLParameter()

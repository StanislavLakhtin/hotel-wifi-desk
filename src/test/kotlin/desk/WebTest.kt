package desk

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import io.ktor.server.testing.testApplication
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebTest {
    private val world = World()
    private val log = ListAppender<ILoggingEvent>()
    private val root = LoggerFactory.getLogger("ROOT") as Logger

    @BeforeTest fun listen() { log.start(); root.addAppender(log) }
    @AfterTest fun stop() { root.detachAppender(log) }

    private class Visitor(private val http: HttpClient, private val cookie: String?) {
        suspend fun get(path: String) = http.get(path) { cookie?.let { header(HttpHeaders.Cookie, it) } }
        suspend fun post(path: String, vararg fields: Pair<String, String>, origin: String? = "https://wifi.test"): HttpResponse =
            http.submitForm(path, parameters { fields.forEach { (k, v) -> append(k, v) } }) {
                header("X-Forwarded-Proto", "https"); header("X-Forwarded-Host", "wifi.test")
                origin?.let { header(HttpHeaders.Origin, it) }
                cookie?.let { header(HttpHeaders.Cookie, it) }
            }
    }

    private fun site(test: suspend (http: HttpClient) -> Unit) = testApplication {
        application { web(world.desk) }
        test(createClient { followRedirects = false })
    }

    private suspend fun HttpClient.signIn(login: String): Visitor {
        val reply = Visitor(this, null).post("/login", "login" to login, "password" to World.PASSWORD)
        assertEquals(HttpStatusCode.Found, reply.status)
        val cookie = reply.headers[HttpHeaders.SetCookie]!!
        for (flag in listOf("HttpOnly", "Secure", "SameSite=Strict")) assertContains(cookie, flag)
        return Visitor(this, cookie.substringBefore(";"))
    }

    @Test
    fun `without signing in every page leads to the login`() = site { http ->
        for (path in listOf("/", "/network", "/stock", "/staff", "/print?ids=1")) {
            assertEquals("/login", http.get(path).headers[HttpHeaders.Location], path)
        }
    }

    @Test
    fun `issuing puts a card on paper and nothing secret into addresses or the log`() = site { http ->
        val amina = world.hire("amina")
        world.vouchers.plan(Plan.GUEST, 3, amina); world.makeAll()
        root.level = Level.INFO
        val desk = http.signIn("amina")
        val address = desk.post("/issue", "room" to "204", "plan" to "GUEST", "count" to "2").headers[HttpHeaders.Location]!!
        assertContains(address, "print=1")
        val keys = world.vouchers.issued("204")
        assertEquals(2, keys.size)

        val sheet = desk.get("/print?ids=${keys.joinToString(",") { "${it.id}" }}").bodyAsText()
        assertEquals(2, Regex("Up to 7\u00a0devices").findAll(sheet).count())
        for (secret in keys.map { it.password!!.reveal() } + "wifi-pass-77") {
            assertContains(sheet, secret)
            assertFalse(secret in address)
            assertTrue(log.list.none { secret in it.formattedMessage }, "a secret got into the log")
        }
        assertTrue(log.list.none { World.PASSWORD in it.formattedMessage })
        assertContains(desk.get("/?room=204").bodyAsText(), keys.first().username)
    }

    @Test
    fun `asking for more keys than are ready really gets them made, once`() = site { http ->
        world.vouchers.plan(Plan.GUEST, 1, world.hire("amina")); world.makeAll()
        val desk = http.signIn("amina")
        suspend fun ask() = desk.post("/issue", "room" to "204", "plan" to "GUEST", "count" to "3").headers[HttpHeaders.Location]!!
        repeat(3) { assertEquals("/?problem=stock", ask()) }
        world.makeAll()
        assertEquals(3, world.router.created.size)
        assertContains(ask(), "print=1")
    }

    @Test
    fun `a key that was not issued cannot be printed`() = site { http ->
        world.vouchers.plan(Plan.GUEST, 1, world.hire("amina")); world.makeAll()
        assertFalse(world.router.created.single().username in http.signIn("amina").get("/print?ids=1").bodyAsText())
    }

    @Test
    fun `the desk sees the history of keys it issued, an administrator every history and the totals`() = site { http ->
        val amina = world.hire("amina"); world.hire("boss", admin = true)
        world.vouchers.plan(Plan.GUEST, 1, amina); world.makeAll(); world.vouchers.issue(Plan.GUEST, 1, "204", amina)
        val own = world.router.created.single().username
        val hour = world.clock.at - java.time.Duration.ofHours(1)
        world.usage.learn(listOf(own, "OLDKEY").mapIndexed { i, name -> Visit("*$i", name, hour, world.clock.at, Traffic(2_000_000_000, 1)) }, world.clock.at)
        val number = world.usage.numbers(listOf(own, "OLDKEY"))
        val desk = http.signIn("amina"); val boss = http.signIn("boss")

        assertContains(desk.get("/").bodyAsText(), "/history?key=${number[own]}")
        assertContains(desk.get("/history?key=${number[own]}").bodyAsText(), "Room 204")
        val refused = desk.get("/history?key=${number["OLDKEY"]}")
        assertEquals(HttpStatusCode.Forbidden, refused.status); assertFalse("OLDKEY" in refused.bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, desk.get("/usage").status)
        assertFalse("/usage" in desk.get("/").bodyAsText())

        assertContains(boss.get("/history?key=${number["OLDKEY"]}").bodyAsText(), "OLDKEY")
        val totals = boss.get("/usage").bodyAsText()
        assertContains(totals, "4.0\u00a0GB"); assertContains(totals, "204")
        assertEquals("/login", http.get("/usage").headers[HttpHeaders.Location])
        assertEquals("/login", http.get("/history?key=1").headers[HttpHeaders.Location])
    }

    @Test
    fun `a form from another site is refused`() = site { http ->
        world.hire("amina")
        val desk = http.signIn("amina")
        for (origin in listOf("https://evil.test", null)) {
            assertEquals(HttpStatusCode.BadRequest, desk.post("/stock/batch", "plan" to "GUEST", "count" to "5", origin = origin).status)
        }
        assertEquals(0, world.vouchers.batches().size)
    }

    @Test
    fun `only an administrator manages people and points`() = site { http ->
        val amina = world.hire("amina"); val boss = world.hire("boss", admin = true)
        val desk = http.signIn("amina")
        assertEquals(HttpStatusCode.Forbidden, desk.get("/staff").status)
        val forbidden = listOf(
            "/staff/add" to arrayOf("name" to "X", "login" to "x", "password" to "long enough 1", "admin" to "on"),
            "/staff/access" to arrayOf("id" to "${boss.id}", "active" to "false"),
            "/staff/password" to arrayOf("id" to "${boss.id}", "password" to "long enough 1"),
            "/points/rename" to arrayOf("identity" to "Spa", "label" to "x"), "/points/forget" to arrayOf("identity" to "Spa"),
        )
        for ((path, fields) in forbidden) assertEquals(HttpStatusCode.Forbidden, desk.post(path, *fields).status, path)
        assertEquals(listOf(true, true), world.staff.all().map(Staff::active))

        val admin = http.signIn("boss")
        admin.post("/staff/access", "id" to "${amina.id}", "active" to "false")
        assertEquals("/login", desk.get("/").headers[HttpHeaders.Location], "a closed access works at once")
    }

    @Test
    fun `what people type is shown as text`() = site { http ->
        world.hire("boss", admin = true)
        val admin = http.signIn("boss")
        admin.post("/staff/add", "name" to "<script>alert(1)</script>", "login" to "x", "password" to "long enough 1")
        val page = admin.get("/staff").bodyAsText()
        assertFalse("<script>alert" in page); assertContains(page, "&lt;script&gt;alert")
        assertEquals("/?problem=room", admin.post("/issue", "room" to "<b>", "plan" to "GUEST", "count" to "1").headers[HttpHeaders.Location])
    }

    @Test
    fun `every page opens in every language`() = site { http ->
        world.hire("boss", admin = true); world.points.saw(setOf("Spa")); world.uplink.record(true, world.clock.instant())
        val admin = http.signIn("boss")
        for (lang in Lang.entries) {
            admin.post("/lang", "lang" to lang.name, "back" to "/")
            for ((path, text) in listOf("/" to lang.words.issueTitle, "/network" to lang.words.internetWorks, "/stock" to lang.words.stockTitle, "/staff" to lang.words.addPerson)) {
                val reply = admin.get(path)
                assertEquals(HttpStatusCode.OK, reply.status)
                assertContains(reply.bodyAsText(), text)
            }
        }
    }
}

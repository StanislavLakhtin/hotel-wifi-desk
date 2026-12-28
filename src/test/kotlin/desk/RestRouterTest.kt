package desk

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.io.path.inputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestRouterTest {
    private data class Request(val method: String, val path: String, val body: String)

    private val seen = mutableListOf<Request>()
    private var reply: (Request) -> Pair<Int, String> = { 200 to "[]" }
    private val store = KeyStore.getInstance("PKCS12").apply { certificate.inputStream().use { load(it, "changeit".toCharArray()) } }
    private val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        val keys = KeyManagerFactory.getInstance("PKIX").apply { init(store, "changeit".toCharArray()) }
        httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) })
        createContext("/") { exchange ->
            val request = Request(exchange.requestMethod, exchange.requestURI.toString().removePrefix("/rest/"), exchange.requestBody.readAllBytes().decodeToString())
            synchronized(seen) { seen += request }
            val (status, body) = reply(request)
            exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        start()
    }
    private val fingerprint = MessageDigest.getInstance("SHA-256").digest(store.getCertificate("router").encoded).toHexString()
    private val key = NewKey(7, Plan.GUEST, 6, "k7m4x", Secret("reef-4826"))

    @AfterTest fun stop() = server.stop(0)

    private fun router(certificate: String = fingerprint) = RestRouter(
        RouterConfig.Real(URI("https://127.0.0.1:${server.address.port}"), certificate, RouterLogin("reader", Secret("r")), RouterLogin("writer", Secret("w"))),
        zone, Clock.systemUTC(),
    )

    @Test
    fun `an unknown certificate gets no password`() {
        assertFailsWith<java.io.IOException> { runBlocking { router("00".repeat(32)).keyStates() } }
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `a new key gets its user and its profile`() = runBlocking {
        assertEquals(Creation.DONE, router().create(key))
        assertEquals(listOf("PUT" to "user-manager/user", "GET" to "user-manager/user-profile", "PUT" to "user-manager/user-profile"), seen.map { it.method to it.path.substringBefore("?") })
        assertEquals("""{"name":"k7m4x","password":"reef-4826","group":"default","shared-users":"6","comment":"desk guest #7"}""", seen.first().body)
    }

    @Test
    fun `an interrupted key is finished and a foreign name is left alone`() = runBlocking {
        fun owned(comment: String): (Request) -> Pair<Int, String> = {
            when {
                it.method == "PUT" && it.path == "user-manager/user" -> 400 to """{"error":400}"""
                it.path.startsWith("user-manager/user?") -> 200 to """[{".id":"*1","name":"k7m4x","comment":"$comment"}]"""
                it.path.startsWith("user-manager/user-profile?") -> 200 to """[{".id":"*2","user":"k7m4x"}]"""
                else -> error("must not write")
            }
        }
        reply = owned("desk guest #7"); assertEquals(Creation.DONE, router().create(key))
        reply = owned("251225_guest"); assertEquals(Creation.NAME_TAKEN, router().create(key))
    }

    @Test
    fun `a refusal does not repeat what the router said`() {
        reply = { if (it.method == "PUT") 500 to it.body else 200 to "[]" }
        val refusal = assertFailsWith<RouterRefused> { runBlocking { router().create(key) } }
        assertFalse("reef-4826" in refusal.stackTraceToString())
        assertFalse("reef-4826" in "${key.password}")
    }

    @Test
    fun `the network is put together from the router's tables`() = runBlocking {
        reply = {
            200 to when (it.path.substringBefore("?")) {
                "interface/wifi/capsman/remote-cap" -> """[{"identity":"503_LITE","state":"Ok"},{"identity":"LITE","state":"Ok"},{"identity":"Spa","state":"Joining"}]"""
                "interface/wifi" -> """[{"name":"5G-AX-503_LITE","dynamic":"true","running":"true"},{"name":"SERVER_ROOM_WIFI","running":"true","inactive":"false","disabled":"false"}]"""
                "interface/wifi/registration-table" -> """[{"mac-address":"A","interface":"5G-AX-503_LITE","signal":"-61","uptime":"1h5m"},{"mac-address":"B","interface":"SERVER_ROOM_WIFI","signal":"-50","uptime":"20s"}]"""
                "ip/hotspot/active" -> """[{"mac-address":"A","user":"k7m4x"}]"""
                "ip/hotspot/ip-binding" -> """[{"mac-address":"B","comment":"printer"}]"""
                else -> """[{"mac-address":"A","host-name":"iPhone"}]"""
            }
        }
        val view = router().look()
        assertEquals(setOf("503_LITE", "LITE", "SERVER_ROOM_WIFI"), view.points)
        val (phone, printer) = view.devices
        assertEquals(listOf("503_LITE", "k7m4x", "iPhone", null), listOf(phone.point, phone.username, phone.hostName, phone.knownAs))
        assertEquals(listOf("SERVER_ROOM_WIFI", null, "printer"), listOf(printer.point, printer.username, printer.knownAs))
        assertTrue(Duration.between(phone.since, Instant.now()) in Duration.ofMinutes(65)..Duration.ofMinutes(66))
    }

    @Test
    fun `the router's own radio is in contact while it transmits, even with nobody on it`() = runBlocking {
        fun radio(name: String, inactive: Boolean, disabled: Boolean) = """{"name":"$name","running":"false","inactive":"$inactive","disabled":"$disabled"}"""
        reply = {
            200 to when (it.path.substringBefore("?")) {
                "interface/wifi" -> "[${radio("EMPTY", inactive = false, disabled = false)},${radio("SILENT", inactive = true, disabled = false)},${radio("OFF", inactive = false, disabled = true)}]"
                else -> "[]"
            }
        }
        assertEquals(setOf("EMPTY"), router().look().points)
    }

    @Test
    fun `visits and the line are read as the router writes them`() = runBlocking {
        reply = {
            200 to when (it.path.substringBefore("?")) {
                "user-manager/session/print" -> """[{".id":"*FF","user":"K7M2","started":"2026-12-25 12:00:00","last-accounting-packet":"2026-12-25 12:30:00","download":"900","upload":"40"},{".id":"*FE","started":"2026-12-25 12:00:00"}]"""
                "ip/route" -> """[{"immediate-gw":"ether9"},{"active":"true","immediate-gw":"10.0.0.1%pppoe one"}]"""
                else -> """[{"rx-byte":"77","tx-byte":"5"}]"""
            }
        }
        val noon = Instant.parse("2026-12-25T09:00:00Z")
        assertEquals(listOf(Visit("*FF", "K7M2", noon, noon.plusSeconds(1800), Traffic(900, 40))), router().visits(noon, noon.plusSeconds(3600)))
        assertEquals("""{".proplist":[".id","user","started","last-accounting-packet","download","upload"],".query":[">last-accounting-packet=2026-12-25 12:00:00","<last-accounting-packet=2026-12-25 13:00:01"]}""", seen.single().body)
        assertEquals(LineCounter("pppoe one", Traffic(77, 5)), router().line())
    }

    @Test
    fun `states and durations are read as the router writes them`() {
        assertEquals(KeyState.Waiting, keyState("waiting", "not-yet-running", zone))
        assertEquals(KeyState.Running(Instant.parse("2027-01-08T09:00:00Z")), keyState("running-active", "2027-01-08 12:00:00", zone))
        assertEquals(KeyState.Running(null), keyState("running-active", "unlimited", zone))
        assertEquals(KeyState.Ended, keyState("used", "2026-01-01 00:00:00", zone))
        assertEquals(Duration.ofDays(15).plusHours(1).plusMinutes(14).plusSeconds(40), routerDuration("2w1d1h14m40s"))
    }

    private companion object {
        val certificate = Files.createTempDirectory("desk").resolve("router.p12").also {
            val made = ProcessBuilder(
                "${System.getProperty("java.home")}/bin/keytool", "-genkeypair", "-alias", "router", "-keyalg", "EC", "-dname", "CN=some other name",
                "-keystore", "$it", "-storetype", "PKCS12", "-storepass", "changeit",
            ).redirectErrorStream(true).start()
            check(made.waitFor() == 0) { made.inputStream.readAllBytes().decodeToString() }
        }
    }
}

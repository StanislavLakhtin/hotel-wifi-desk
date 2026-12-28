package desk

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/** RouterOS 7 REST API. Every value in its replies is a string. */
class RestRouter(private val config: RouterConfig.Real, private val zone: ZoneId, private val clock: Clock) : Router {
    private val http = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(5))
        .sslContext(SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedCertificate(config.certificateSha256)), null) })
        .build()

    override suspend fun look(): NetworkView = coroutineScope {
        val caps = async { list("interface/wifi/capsman/remote-cap", "identity,state") }
        val radios = async { list("interface/wifi", "name,dynamic,inactive,disabled") }
        val clients = async { list("interface/wifi/registration-table", "mac-address,interface,signal,uptime") }
        val signedIn = async { list("ip/hotspot/active", "mac-address,user") }
        val bindings = async { list("ip/hotspot/ip-binding", "mac-address,comment") }
        val leases = async { list("ip/dhcp-server/lease", "mac-address,host-name") }

        val identities = caps.await().filter { it["state"].orEmpty().startsWith("ok", ignoreCase = true) }.mapNotNull { it["identity"] }
        // The router's own radio is not among the remote points: it is a point under its interface name.
        // Its "running" only says that somebody is connected; a radio that does not transmit is "inactive".
        val own = radios.await().filter { radio -> listOf("dynamic", "inactive", "disabled").none { radio[it] == "true" } }.mapNotNull { it["name"] }
        val users = signedIn.await().by("user")
        val names = bindings.await().by("comment")
        val hosts = leases.await().by("host-name")
        val now = clock.instant()
        NetworkView(
            points = (identities + own).toSet(),
            devices = clients.await().map { client ->
                val mac = client["mac-address"].orEmpty()
                Device(
                    point = pointOf(client["interface"].orEmpty(), identities),
                    username = users[mac], knownAs = names[mac], hostName = hosts[mac],
                    signal = client["signal"]?.toIntOrNull(),
                    since = now - routerDuration(client["uptime"].orEmpty()),
                )
            },
        )
    }

    override suspend fun keyStates(): Map<String, KeyState> =
        list("user-manager/user-profile", "user,state,end-time").mapNotNull { row ->
            row["user"]?.let { it to keyState(row["state"].orEmpty(), row["end-time"].orEmpty(), zone) }
        }.toMap()

    override suspend fun visits(from: Instant, until: Instant): List<Visit> {
        val question = buildJsonObject {
            putJsonArray(".proplist") { for (name in listOf(".id", "user", "started", "last-accounting-packet", "download", "upload")) add(name) }
            // The router compares texts, and its times are written so that their order is the order in time.
            putJsonArray(".query") { add(">last-accounting-packet=${from.text()}"); add("<last-accounting-packet=${until.plusSeconds(1).text()}") }
        }
        val request = HttpRequest.newBuilder(address("user-manager/session/print")).header("Content-Type", "application/json").POST(BodyPublishers.ofString("$question"))
        return table(send(config.reader, request, patience = Duration.ofMinutes(3))).mapNotNull { row ->
            Visit(
                id = row[".id"] ?: return@mapNotNull null,
                username = row["user"]?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                from = routerTime(row["started"].orEmpty(), zone) ?: return@mapNotNull null,
                last = routerTime(row["last-accounting-packet"].orEmpty(), zone) ?: return@mapNotNull null,
                traffic = Traffic(row["download"]?.toLongOrNull() ?: 0, row["upload"]?.toLongOrNull() ?: 0),
            )
        }
    }

    override suspend fun line(): LineCounter? {
        val name = list("ip/route", "active,immediate-gw", "dst-address" to "0.0.0.0/0")
            .firstOrNull { it["active"] == "true" }?.get("immediate-gw")?.substringAfterLast("%") ?: return null
        val line = list("interface", "rx-byte,tx-byte", "name" to name.urlEncoded()).singleOrNull() ?: return null
        return LineCounter(name, Traffic(line["rx-byte"]?.toLongOrNull() ?: return null, line["tx-byte"]?.toLongOrNull() ?: return null))
    }

    private fun Instant.text() = atZone(zone).format(withTime)

    override suspend fun create(key: NewKey): Creation {
        val mark = "desk ${key.plan.profile} #${key.id}"
        try {
            put("user-manager/user") {
                put("name", key.username)
                put("password", key.password.reveal())
                put("group", key.plan.group)
                put("shared-users", key.devices.toString())
                put("comment", mark)
            }
        } catch (refusal: RouterRefused) {
            // Either a power cut interrupted this very key, or somebody else owns the name.
            val owner = list("user-manager/user", "name,comment", "name" to key.username).singleOrNull() ?: throw refusal
            if (owner["comment"] != mark) return Creation.NAME_TAKEN
        }
        if (list("user-manager/user-profile", "user", "user" to key.username).isEmpty()) {
            put("user-manager/user-profile") {
                put("user", key.username)
                put("profile", key.plan.profile)
            }
        }
        return Creation.DONE
    }

    private suspend fun list(menu: String, properties: String, vararg filter: Pair<String, String>): List<Map<String, String>> {
        val query = (filter.toList() + (".proplist" to properties)).joinToString("&") { (name, value) -> "$name=$value" }
        return table(send(config.reader, HttpRequest.newBuilder(address("$menu?$query")).GET()))
    }

    private fun table(body: String): List<Map<String, String>> =
        (Json.parseToJsonElement(body) as JsonArray).map { row -> (row as JsonObject).mapValues { it.value.jsonPrimitive.content } }

    private suspend fun put(menu: String, fields: JsonObjectBuilder.() -> Unit) {
        send(
            config.writer,
            HttpRequest.newBuilder(address(menu)).header("Content-Type", "application/json").PUT(BodyPublishers.ofString(buildJsonObject(fields).toString())),
        )
    }

    private suspend fun send(login: RouterLogin, request: HttpRequest.Builder, patience: Duration = Duration.ofSeconds(60)): String {
        val pair = "${login.name}:${login.password.reveal()}".toByteArray()
        val reply = http.sendAsync(
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(pair)).timeout(patience).build(),
            BodyHandlers.ofString(),
        ).await()
        if (reply.statusCode() !in 200..299) throw RouterRefused(reply.statusCode())
        return reply.body()
    }

    private fun address(path: String): URI = config.url.resolve("/rest/$path")

    private fun List<Map<String, String>>.by(property: String) =
        mapNotNull { row -> row[property]?.takeIf(String::isNotBlank)?.let { row["mac-address"] to it } }.toMap()
}

/** Interfaces of remote points are named "<band>-<identity>"; anything else is the router's own radio. */
internal fun pointOf(radio: String, identities: Collection<String>): String =
    identities.filter { radio.endsWith("-$it") }.maxByOrNull(String::length) ?: radio

internal fun keyState(state: String, end: String, zone: ZoneId): KeyState = when {
    state == "waiting" -> KeyState.Waiting
    state.startsWith("running") -> KeyState.Running(routerTime(end, zone))
    else -> KeyState.Ended
}

private val withTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** "unlimited" has no end. */
private fun routerTime(text: String, zone: ZoneId): Instant? =
    runCatching { LocalDateTime.parse(text, withTime).atZone(zone).toInstant() }.getOrNull()

private val parts = Regex("(\\d+)(ms|[wdhms])")

/** "2w1d3h4m5s" */
internal fun routerDuration(text: String): Duration = parts.findAll(text).fold(Duration.ZERO) { sum, part ->
    val (number, unit) = part.destructured
    val n = number.toLong()
    sum + when (unit) {
        "w" -> Duration.ofDays(7 * n)
        "d" -> Duration.ofDays(n)
        "h" -> Duration.ofHours(n)
        "m" -> Duration.ofMinutes(n)
        "s" -> Duration.ofSeconds(n)
        else -> Duration.ofMillis(n)
    }
}

/** Trusts exactly one certificate, whatever name it carries: stricter than any list of authorities. */
private class PinnedCertificate(private val sha256: String) : X509ExtendedTrustManager() {
    private fun check(chain: Array<out X509Certificate>) {
        val actual = MessageDigest.getInstance("SHA-256").digest(chain.first().encoded)
        if (!MessageDigest.isEqual(actual, sha256.hexToByteArray())) throw CertificateException("the router showed another certificate")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String, engine: SSLEngine) = check(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String, socket: Socket) = check(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String) = check(chain)
    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String, engine: SSLEngine) = throw CertificateException()
    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String, socket: Socket) = throw CertificateException()
    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String) = throw CertificateException()
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

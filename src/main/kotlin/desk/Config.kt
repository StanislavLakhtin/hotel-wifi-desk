package desk

import java.net.URI
import java.nio.file.Path
import java.time.ZoneId
import kotlin.io.path.Path
import kotlin.io.path.readText

/** A value that never shows itself in logs, exception messages or string templates. */
@JvmInline
value class Secret(private val value: String) {
    fun reveal() = value
    override fun toString() = "hidden"
}

data class RouterLogin(val name: String, val password: Secret)

sealed interface RouterConfig {
    /** Invented hotel for development: nothing leaves this computer. */
    data object Simulated : RouterConfig

    /**
     * [reader] is used all the time, [writer] only to create keys.
     * The router signs its own certificate, so it is recognised by [certificateSha256].
     */
    data class Real(
        val url: URI,
        val certificateSha256: String,
        val reader: RouterLogin,
        val writer: RouterLogin,
    ) : RouterConfig
}

/** What the guest needs before the key itself: printed on every card. */
data class GuestNetwork(val name: String, val password: Secret, val signInPage: String)

data class Config(
    val database: Path,
    val port: Int,
    /** The address people type. Decides the cookie's Secure flag and which origin may send forms. */
    val publicUrl: URI,
    val zone: ZoneId,
    val router: RouterConfig,
    val guests: GuestNetwork,
) {
    /** A desk on localhost is for development and does not answer the neighbours. */
    val listen: String get() = if (publicUrl.host == "localhost") "127.0.0.1" else "0.0.0.0"

    init {
        require(publicUrl.scheme == "https" || publicUrl.host == "localhost") {
            "DESK_PUBLIC_URL must start with https:// unless the host is localhost"
        }
        require(router != RouterConfig.Simulated || publicUrl.host == "localhost") {
            "The simulated router has a well-known demo login and works only on localhost"
        }
    }

    companion object {
        fun from(env: Map<String, String>): Config {
            fun need(name: String) = env[name]?.takeIf(String::isNotBlank) ?: error("Set $name")
            fun login(role: String) = RouterLogin(
                need("DESK_ROUTER_${role}"),
                Secret(Path(need("DESK_ROUTER_${role}_PASSWORD_FILE")).readText().trim()),
            )
            return Config(
                database = Path(env["DESK_DATABASE"] ?: "desk.db"),
                port = env["DESK_PORT"]?.toInt() ?: 8080,
                publicUrl = URI(env["DESK_PUBLIC_URL"] ?: "http://localhost:8080"),
                zone = ZoneId.of(env["DESK_ZONE"] ?: "Africa/Dar_es_Salaam"),
                router = when (val url = need("DESK_ROUTER_URL")) {
                    "simulated" -> RouterConfig.Simulated
                    else -> RouterConfig.Real(
                        url = URI(url).also { require(it.scheme == "https") { "DESK_ROUTER_URL must start with https://" } },
                        certificateSha256 = need("DESK_ROUTER_CERTIFICATE_SHA256").replace(":", "").lowercase(),
                        reader = login("READER"),
                        writer = login("WRITER"),
                    )
                },
                guests = GuestNetwork(
                    name = need("DESK_WIFI_NAME"),
                    password = Secret(Path(need("DESK_WIFI_PASSWORD_FILE")).readText().trim()),
                    signInPage = need("DESK_WIFI_SIGN_IN_PAGE"),
                ),
            )
        }
    }
}

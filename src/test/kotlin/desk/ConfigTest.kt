package desk

import kotlin.io.path.createTempFile
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ConfigTest {
    private val secret = createTempFile().apply { writeText("very-secret-1\n") }.toString()
    private val real = mapOf(
        "DESK_PUBLIC_URL" to "https://wifi.test", "DESK_ROUTER_URL" to "https://192.0.2.1", "DESK_ROUTER_CERTIFICATE_SHA256" to "AB:CD",
        "DESK_ROUTER_READER" to "r", "DESK_ROUTER_READER_PASSWORD_FILE" to secret, "DESK_ROUTER_WRITER" to "w", "DESK_ROUTER_WRITER_PASSWORD_FILE" to secret,
        "DESK_WIFI_NAME" to "n", "DESK_WIFI_PASSWORD_FILE" to secret, "DESK_WIFI_SIGN_IN_PAGE" to "s",
    )

    @Test
    fun `secrets come from files and never show in the printed settings`() {
        val config = Config.from(real)
        assertEquals("very-secret-1", config.guests.password.reveal())
        assertEquals("abcd", (config.router as RouterConfig.Real).certificateSha256)
        assertFalse("very-secret" in "$config")
    }

    @Test
    fun `an open address or a demo in the network does not start`() {
        assertFailsWith<IllegalArgumentException> { Config.from(real + ("DESK_PUBLIC_URL" to "http://wifi.test")) }
        assertFailsWith<IllegalArgumentException> { Config.from(real + ("DESK_ROUTER_URL" to "simulated")) }
        assertEquals("127.0.0.1", Config.from(real + mapOf("DESK_ROUTER_URL" to "simulated", "DESK_PUBLIC_URL" to "http://localhost:8080")).listen)
    }
}

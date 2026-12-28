package desk

import java.time.Instant

/** What the application needs from the router, and nothing more. */
interface Router {
    suspend fun look(): NetworkView
    suspend fun keyStates(): Map<String, KeyState>

    /** Visits that changed after [from] and not later than [until]. Slow: the router looks through all it has ever kept. */
    suspend fun visits(from: Instant, until: Instant): List<Visit>

    /** Null while no line leads to the internet. */
    suspend fun line(): LineCounter?

    /** Safe to repeat: after a power cut the same key is simply created again. */
    suspend fun create(key: NewKey): Creation
}

class NewKey(val id: Long, val plan: Plan, val devices: Int, val username: String, val password: Secret)

enum class Creation { DONE, NAME_TAKEN }

sealed interface KeyState {
    data object Waiting : KeyState
    data class Running(val until: Instant?) : KeyState
    data object Ended : KeyState
}

/** The network at one moment. [points] are only those in contact: the router forgets the others. */
data class NetworkView(val points: Set<String>, val devices: List<Device>)

data class Device(
    val point: String,
    /** The key it signed in with, if any. */
    val username: String?,
    /** The name an administrator gave to a device that needs no key. */
    val knownAs: String?,
    val hostName: String?,
    val signal: Int?,
    val since: Instant,
)

/** Carries only the status: the router's reply may repeat a password. */
class RouterRefused(val status: Int) : Exception("router answered $status")

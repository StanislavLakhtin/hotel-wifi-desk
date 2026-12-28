package desk

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StaffTest {
    private val world = World()
    private val amina = world.hire("amina")
    private fun signIn(password: String = World.PASSWORD, login: String = "amina") = world.staff.signIn(login, Secret(password))

    @Test
    fun `a session lives one shift and dies with access or password`() {
        fun open() = assertIs<SignIn.Welcome>(signIn()).token
        val first = open()
        assertEquals(amina.id, world.staff.bySession(first)?.id)
        world.staff.setPassword(amina.id, Secret(World.PASSWORD))
        assertNull(world.staff.bySession(first))
        val second = open()
        world.staff.setActive(amina.id, false)
        assertNull(world.staff.bySession(second))
        assertEquals(SignIn.Wrong, signIn())
        world.staff.setActive(amina.id, true)
        val third = open()
        world.clock.pass(StaffRoom.SHIFT)
        assertNull(world.staff.bySession(third))
    }

    @Test
    fun `guessing slows down but never locks out for longer than a minute`() {
        repeat(5) { assertEquals(SignIn.Wrong, signIn("wrong")) }
        assertIs<SignIn.TooOften>(signIn(), "even the right password waits")
        val throttle = Throttle(world.clock)
        repeat(1000) { throttle.failed("x") }
        assertEquals(Duration.ofMinutes(1), assertNotNull(throttle.wait("x")))
    }

    @Test
    fun `the database keeps neither passwords nor session tokens`() {
        val token = assertIs<SignIn.Welcome>(signIn()).token
        val stored = world.db.tx { rows("SELECT password AS t FROM staff UNION ALL SELECT token_hash FROM session") { text("t") } }
        assertEquals(emptyList(), stored.filter { World.PASSWORD in it || token in it })
    }

    @Test
    fun `appointing gives back a lost administrator`() {
        val old = assertIs<SignIn.Welcome>(signIn()).token
        world.staff.setActive(amina.id, false)
        world.staff.appoint("Amina", "Another name", Secret("a brand new phrase"))
        assertNull(world.staff.bySession(old))
        assertEquals(SignIn.Wrong, signIn())
        val back = assertNotNull(world.staff.bySession(assertIs<SignIn.Welcome>(signIn("a brand new phrase")).token))
        assertEquals(amina.copy(admin = true), back)
    }

    @Test
    fun `a mistyped or short password is never accepted`() {
        val typed = ArrayDeque(listOf("short", "long enough phrase", "long enough phrasa", "second long phrase", "second long phrase"))
        val said = mutableListOf<String>()
        assertEquals("second long phrase", choosePassword(said::add) { typed.removeFirstOrNull()?.let(::Secret) }?.reveal())
        assertEquals(2, said.size)
        assertEquals(emptyList(), said.filter { "phras" in it })
        assertNull(choosePassword(said::add) { null })
    }
}

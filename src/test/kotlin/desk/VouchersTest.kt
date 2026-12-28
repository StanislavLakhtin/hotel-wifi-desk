package desk

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VouchersTest {
    private val world = World()
    private val amina = world.hire("amina")
    private fun ready(plan: Plan) = world.vouchers.stock().single { it.plan == plan }.ready

    @Test
    fun `a key walks its whole road and its password is forgotten at the end`() = runBlocking {
        world.vouchers.plan(Plan.GUEST, 1, amina)
        assertEquals(0, ready(Plan.GUEST), "a key that is not on the router yet must not be offered")
        world.makeAll()
        assertEquals(1, ready(Plan.GUEST))

        val id = world.vouchers.issue(Plan.GUEST, 1, "204", amina).single()
        fun key() = world.vouchers.issued("204").single()
        assertEquals(Stage.Issued, key().stage(world.clock.instant()))
        assertEquals("Amina", key().issuedBy)

        val end = world.clock.instant() + Duration.ofDays(14)
        world.vouchers.learn(mapOf(key().username to KeyState.Running(end)))
        assertEquals(Stage.InUse(end), key().stage(world.clock.instant()))
        assertEquals(Stage.Ended, key().stage(end), "the end comes by time even if the router is silent")

        world.vouchers.learn(mapOf(key().username to KeyState.Ended))
        assertNull(key().password)
        assertTrue(world.vouchers.printable(listOf(id)).isEmpty())
    }

    @Test
    fun `keys made before the number of devices was kept keep what the router gave them`() = runBlocking {
        val old = freshFile()
        Db(old).use { db ->
            db.tx {
                run("ALTER TABLE batch DROP COLUMN devices")
                Plan.entries.forEachIndexed { i, plan ->
                    run("INSERT INTO batch(id, plan, created_at) VALUES (?, ?, 0)", i + 1, plan)
                    run("INSERT INTO voucher(batch_id, username, password, on_router_at) VALUES (?, ?, 'p', 0)", i + 1, "OLD$i")
                }
                run("PRAGMA user_version = 2")
            }
        }
        val world = World(old)
        val amina = world.hire("amina")
        fun issued(plan: Plan) = world.vouchers.issue(plan, 1, "204", amina).let(world.vouchers::printable).single().devices
        assertEquals(listOf(5, 20, 5), listOf(Plan.GUEST, Plan.PRIORITY, Plan.ONE_DAY).map(::issued))
        for (plan in Plan.entries) world.vouchers.plan(plan, 1, amina)
        world.makeAll()
        assertEquals(listOf(7, 7, 7), Plan.entries.map(::issued))
        assertEquals(listOf(7, 7, 7), world.router.created.map(NewKey::devices))
    }

    @Test
    fun `two desks never get the same key`() {
        runBlocking { world.vouchers.plan(Plan.GUEST, 40, amina); world.makeAll() }
        val pool = Executors.newFixedThreadPool(8)
        val issued = pool.invokeAll(List(20) { Callable { world.vouchers.issue(Plan.GUEST, 2, "1", amina) } }).flatMap { it.get() }
        pool.shutdown()
        assertEquals(40, issued.toSet().size)
        assertFailsWith<NotEnoughKeys> { world.vouchers.issue(Plan.GUEST, 1, "1", amina) }
    }

    @Test
    fun `names and passwords are four capitals or digits without O and I`() = runBlocking {
        world.vouchers.plan(Plan.GUEST, 200, amina); world.makeAll()
        val texts = world.router.created.flatMap { listOf(it.username, it.password.reveal()) }
        assertEquals(400, texts.size)
        assertEquals(emptyList(), texts.filterNot(Regex("[0-9A-HJ-NP-Z]{4}")::matches))
        assertEquals(200, world.router.created.map { it.username }.toSet().size)
    }

    @Test
    fun `an issue is all or nothing`() {
        runBlocking { world.vouchers.plan(Plan.ONE_DAY, 2, amina); world.makeAll() }
        assertFailsWith<NotEnoughKeys> { world.vouchers.issue(Plan.ONE_DAY, 3, "1", amina) }
        assertEquals(2, ready(Plan.ONE_DAY))
    }

    @Test
    fun `after a power cut the batch goes on from the same key`() = runBlocking {
        world.vouchers.plan(Plan.GUEST, 3, amina)
        world.watch.makeNext()
        world.router.answer = { throw java.io.IOException("no power") }
        assertFailsWith<java.io.IOException> { world.watch.makeNext() }
        world.db.close()

        val after = World(world.file, world.clock)
        after.makeAll()
        assertEquals(3, after.vouchers.batches().single().onRouter)
        assertEquals(world.router.created.last().username, after.router.created.first().username, "the interrupted key is repeated, not replaced")
    }

    @Test
    fun `a name that is taken on the router is replaced`() = runBlocking {
        world.vouchers.plan(Plan.GUEST, 1, amina)
        var asked = 0
        world.router.answer = { if (asked++ == 0) Creation.NAME_TAKEN else Creation.DONE }
        world.makeAll()
        assertEquals(2, world.router.created.map { it.username }.toSet().size)
        assertEquals(1, ready(Plan.GUEST))
    }

    @Test
    fun `stock is topped up once, not at every look`() = runBlocking {
        world.vouchers.setMinimum(Plan.GUEST, 4)
        repeat(3) { world.vouchers.topUp() }
        assertEquals(8, world.vouchers.batches().single().size)
        world.makeAll()
        world.vouchers.issue(Plan.GUEST, 5, "7", amina)
        world.vouchers.topUp()
        assertEquals(listOf(5, 8), world.vouchers.batches().map { it.size })
    }

    @Test
    fun `a new installation writes nothing to the router until it is asked`() = runBlocking {
        world.vouchers.topUp()
        world.makeAll()
        assertTrue(world.router.created.isEmpty())
    }

    @Test
    fun `a reserve card gets its room once`() = runBlocking {
        world.vouchers.plan(Plan.GUEST, 1, amina); world.makeAll()
        val id = world.vouchers.issue(Plan.GUEST, 1, null, amina).single()
        world.vouchers.assignRoom(id, "301"); world.vouchers.assignRoom(id, "999")
        assertEquals("301", world.vouchers.printable(listOf(id)).single().room)
    }

    @Test
    fun `older keys are counted and never offered`() {
        assertEquals(2, world.vouchers.learn(mapOf("a" to KeyState.Waiting, "b" to KeyState.Waiting, "c" to KeyState.Ended)))
        assertEquals(0, ready(Plan.GUEST))
    }

    @Test
    fun `only the owner may read the database file`() {
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(world.file)))
        assertNotNull(world.file)
    }
}

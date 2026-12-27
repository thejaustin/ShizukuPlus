package rikka.shizuku.server

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SuspensionLeasesTest {
    private class FakeStore : SuspensionLeases.Store {
        var saved = emptyList<SuspensionLeases.Lease>()

        override fun load() = saved

        override fun save(leases: List<SuspensionLeases.Lease>) {
            saved = leases
        }
    }

    private class FakeSystem : SuspensionLeases.System {
        var time = 1_000_000L
        var boot = "boot-1"
        val suspended = mutableSetOf<Pair<String, Int>>()
        val gone = mutableSetOf<Int>()
        var refuse = false
        var delay = 0L

        override fun now() = time

        override fun bootId() = boot

        override fun setSuspended(
            packageName: String,
            userId: Int,
            suspended: Boolean,
        ): Boolean {
            if (refuse) return false
            if (suspended) this.suspended += packageName to userId else this.suspended -= packageName to userId
            return true
        }

        override fun isSuspended(
            packageName: String,
            userId: Int,
        ) = packageName to userId in suspended

        override fun isInstalled(
            packageName: String,
            userId: Int,
        ) = true

        override fun uidExists(uid: Int) = uid !in gone

        override fun schedule(delayMs: Long) {
            delay = delayMs
        }
    }

    private val store = FakeStore()
    private val system = FakeSystem()
    private val leases = SuspensionLeases(store, system)

    @Test
    fun `an app comes back when its time is up`() {
        assertTrue(leases.take(APP, "game", 10_000, false))
        assertEquals(10_000, system.delay)
        system.time += 9_999
        leases.checkNow()
        assertTrue(system.isSuspended("game", 0))
        system.time += 1
        leases.checkNow()
        assertFalse(system.isSuspended("game", 0))
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun `a reboot ends a lease even in a new server that only has the file`() {
        assertTrue(leases.take(APP, "game", 0, true))
        val restarted = SuspensionLeases(store, system)
        restarted.checkNow()
        assertTrue(system.isSuspended("game", 0), "same boot")
        system.boot = "boot-2"
        SuspensionLeases(store, system).checkNow()
        assertFalse(system.isSuspended("game", 0))
    }

    @Test
    fun `no time limit needs clearOnBoot`() {
        assertFalse(leases.take(APP, "game", 0, false))
        assertFalse(leases.take(APP, "game", -1, true))
    }

    @Test
    fun `two holders, the app returns when the last one lets go`() {
        leases.take(APP, "game", 10_000, false)
        leases.take(OTHER, "game", 50_000, false)
        assertEquals(0, leases.releaseAll(APP))
        assertTrue(system.isSuspended("game", 0))
        assertEquals(1, leases.releaseAll(OTHER))
        assertFalse(system.isSuspended("game", 0))
    }

    @Test
    fun `an app someone else suspended is left alone`() {
        system.suspended += "game" to 0
        assertFalse(leases.take(APP, "game", 10_000, true))
        leases.checkNow()
        assertTrue(system.isSuspended("game", 0))
    }

    @Test
    fun `an uninstalled holder's leases end`() {
        leases.take(APP, "game", 10_000, false)
        system.gone += APP
        leases.checkNow()
        assertFalse(system.isSuspended("game", 0))
    }

    @Test
    fun `a refused suspend leaves no lease, a refused unsuspend is tried again`() {
        system.refuse = true
        assertFalse(leases.take(APP, "game", 10_000, false))
        assertTrue(leases.heldBy(APP).isEmpty())
        system.refuse = false
        leases.take(APP, "game", 10_000, false)
        system.refuse = true
        assertEquals(0, leases.releaseAll(APP))
        leases.checkNow()
        // Not every second: another app may hold it for hours.
        assertEquals(SuspensionLeases.MAX_CHECK_MS, system.delay)
        system.refuse = false
        leases.checkNow()
        assertTrue(system.isSuspended("game", 0))
        system.time += SuspensionLeases.RETRY_MS
        leases.checkNow()
        assertFalse(system.isSuspended("game", 0))
    }

    @Test
    fun `the same app in two profiles is two things`() {
        leases.take(APP, "game", 10_000, false)
        leases.take(1_000_000 + APP, "game", 10_000, false)
        leases.releaseAll(APP)
        assertFalse(system.isSuspended("game", 0))
        assertTrue(system.isSuspended("game", 10))
    }

    @Test
    fun `long waits are checked in short steps`() {
        leases.take(APP, "game", 3_600_000, false)
        assertEquals(SuspensionLeases.MAX_CHECK_MS, system.delay)
    }

    private companion object {
        const val APP = 10123
        const val OTHER = 10456
    }
}

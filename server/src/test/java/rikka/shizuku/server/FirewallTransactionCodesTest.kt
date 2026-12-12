package rikka.shizuku.server

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The App Connection Firewall blocks power actions by transaction code. Codes are read from the
 * framework stub by method name, because the numbers move between Android versions and fixed
 * numbers blocked ordinary calls, crashing callers like Canta (#346).
 */
class FirewallTransactionCodesTest {

    object FakeStub {
        const val TRANSACTION_reboot = 41
        const val TRANSACTION_shutdown = 7
        const val TRANSACTION_getRunningAppProcesses = 50
    }

    @Test
    fun `codes come from the stub's own fields`() {
        val codes = ShizukuService.transactionCodes(FakeStub::class.java.name, "reboot", "shutdown")
        assertEquals(setOf(41, 7), codes)
    }

    @Test
    fun `methods missing on this Android version are skipped`() {
        val codes = ShizukuService.transactionCodes(FakeStub::class.java.name, "reboot", "rebootSafeMode")
        assertEquals(setOf(41), codes)
    }

    @Test
    fun `missing stub class blocks nothing`() {
        assertTrue(ShizukuService.transactionCodes("android.os.INoSuchManager\$Stub", "reboot").isEmpty())
    }
}

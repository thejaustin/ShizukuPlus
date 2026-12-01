package af.shizuku.manager.settings

import af.shizuku.common.util.TrustedSigners
import android.app.Application
import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import moe.shizuku.server.IShizukuService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RuntimeSignerPolicyTest {
    @Test
    fun staleServerStateNeverPopulatesFreshManagerPolicy() {
        val server = mockk<IShizukuService>(relaxed = true)
        every { server.getPlusSetting(TrustedSigners.POLICY_LIST) } returnsMany listOf("a".repeat(64), "")
        assertTrue(RuntimeSignerPolicy.applySnapshot(server, emptySet()))
        verify(exactly = 1) { server.setPlusSetting(TrustedSigners.POLICY_REPLACE, "") }
    }

    @Test
    fun oldServerDoesNotReceiveThePolicyAndIncorrectReadbackRemainsPending() {
        val server = mockk<IShizukuService>(relaxed = true)
        val cert = "1".repeat(64)
        every { server.getPlusSetting(TrustedSigners.POLICY_LIST) } returns null
        assertFalse(RuntimeSignerPolicy.applySnapshot(server, setOf(cert)))
        verify(exactly = 0) { server.setPlusSetting(any(), any()) }
        every { server.getPlusSetting(TrustedSigners.POLICY_LIST) } returns ""
        assertFalse(RuntimeSignerPolicy.applySnapshot(server, setOf(cert)))
    }

    @Test
    fun localAdditionAndRemovalRemainDurableWhileServerIsUnavailable() {
        val context: Context = RuntimeEnvironment.getApplication()
        val cert = "b".repeat(64)
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putString(TrustedSigners.POLICY_LIST, cert)
            .commit()
        assertTrue(RuntimeSignerPolicy.reconcile(context).desired.isEmpty())
        val saved = RuntimeSignerPolicy.change(context, cert, true)
        assertEquals(setOf(cert), saved.desired)
        assertEquals(saved, RuntimeSignerPolicy.reconcile(context))
        RuntimeSignerPolicy.change(context, cert, false)
        assertTrue(RuntimeSignerPolicy.reconcile(context).desired.isEmpty())
    }
}

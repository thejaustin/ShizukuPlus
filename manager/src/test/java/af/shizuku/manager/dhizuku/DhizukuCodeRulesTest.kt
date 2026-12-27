package af.shizuku.manager.dhizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DhizukuCodeRulesTest {
    @Test
    fun `a user service is loaded only from the caller's own packages`() {
        val caller = arrayOf("com.example.app", "com.example.shared")
        assertTrue(DhizukuCodeRules.isOwnPackage("com.example.shared", caller))
        assertFalse(DhizukuCodeRules.isOwnPackage("com.example.other", caller))
        assertFalse(DhizukuCodeRules.isOwnPackage("com.example", caller))
        assertFalse(DhizukuCodeRules.isOwnPackage("", arrayOf("")))
        assertFalse(DhizukuCodeRules.isOwnPackage(null, caller))
        assertFalse(DhizukuCodeRules.isOwnPackage("com.example.app", null))
    }

    @Test
    fun `commands without a program are refused`() {
        assertNull(DhizukuCodeRules.commandError(arrayOf("sh", "-c", "")))
        assertNotNull(DhizukuCodeRules.commandError(null))
        assertNotNull(DhizukuCodeRules.commandError(emptyArray()))
        assertNotNull(DhizukuCodeRules.commandError(arrayOf("")))
        assertNotNull(DhizukuCodeRules.commandError(arrayOf("sh", null)))
        assertNotNull(DhizukuCodeRules.commandError(arrayOf("sh\u0000x")))
    }

    @Test
    fun `environment entries are split at the first equals sign`() {
        assertEquals(
            mapOf("A" to "1=2", "B" to "", "C" to "x"),
            DhizukuCodeRules.parseEnvironment(arrayOf("A=1=2", "B=", "C=x\u0000D=y", "noequals", "=v", null)),
        )
        assertEquals(emptyMap<String, String>(), DhizukuCodeRules.parseEnvironment(null))
    }

    @Test
    fun `calls are relayed to system services only`() {
        assertTrue(DhizukuCodeRules.isRelayTarget("android.app.admin.IDevicePolicyManager"))
        assertFalse(DhizukuCodeRules.isRelayTarget("af.shizuku.manager.dhizuku.IUserServiceHost"))
        assertFalse(DhizukuCodeRules.isRelayTarget("moe.shizuku.server.IShizukuService"))
        assertFalse(DhizukuCodeRules.isRelayTarget(""))
        assertFalse(DhizukuCodeRules.isRelayTarget(null))
    }
}

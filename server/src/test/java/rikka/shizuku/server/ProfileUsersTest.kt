package rikka.shizuku.server

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileUsersTest {
    private val none = -10000

    @Test
    fun `work, clone and private profiles are profiles`() {
        for (type in listOf("MANAGED", "CLONE", "PRIVATE")) {
            assertTrue(ProfileUsers.isProfile(10, "android.os.usertype.profile.$type", 0, 0), type)
        }
    }

    @Test
    fun `an OEM clone with its own type is known by its parent`() {
        assertTrue(ProfileUsers.isProfile(999, "com.oem.usertype.DUAL_APP", 0, 0))
    }

    @Test
    fun `before user types, the managed profile flag counts`() {
        assertTrue(ProfileUsers.isProfile(10, null, none, 0x20))
    }

    @Test
    fun `the main user and a switched-to user are not profiles`() {
        assertFalse(ProfileUsers.isProfile(0, "android.os.usertype.full.SYSTEM", 0, 0))
        assertFalse(ProfileUsers.isProfile(10, "android.os.usertype.full.SECONDARY", none, 0))
        assertFalse(ProfileUsers.isProfile(10, "android.os.usertype.full.SECONDARY", 10, 0))
        assertFalse(ProfileUsers.isProfile(null))
    }
}

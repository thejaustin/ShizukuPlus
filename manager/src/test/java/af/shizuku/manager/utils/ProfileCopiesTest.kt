package af.shizuku.manager.utils

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProfileCopiesTest {
    private val context = mockk<Context> { every { packageName } returns PKG }

    private val shell =
        mapOf(
            "pm list users" to "Users:\n\tUserInfo{0:Owner:4c13} running\n\tUserInfo{10:Work:1030} running\n\tUserInfo{999:Clone apps:4001010} running",
            "pm list packages --user 10" to "package:com.example\npackage:$PKG.other",
            "pm list packages --user 999" to "package:$PKG\npackage:af.shizuku.plus.dhizuku\npackage:moe.shizuku.privileged.api",
        )

    @Test
    fun `finds the copy and its add-on, not similarly named apps or Compat Hub`() {
        assertEquals(
            listOf(ProfileCopies.Copy(999, "Clone apps", listOf(PKG, "af.shizuku.plus.dhizuku"))),
            ProfileCopies.findOthers(context, 0) { shell[it] },
        )
    }

    @Test
    fun `no server means no copies, not a crash`() {
        assertEquals(emptyList<ProfileCopies.Copy>(), ProfileCopies.findOthers(context, 0) { null })
    }

    @Test
    fun `removing names the profile every time`() {
        val commands = mutableListOf<String>()
        val copy = ProfileCopies.Copy(999, "Clone apps", listOf(PKG, "af.shizuku.plus.dhizuku"))
        assertTrue(
            ProfileCopies.remove(copy, 0) {
                commands += it
                "Success"
            },
        )
        assertEquals(listOf("pm uninstall --user 999 $PKG", "pm uninstall --user 999 af.shizuku.plus.dhizuku"), commands)
        assertFalse(ProfileCopies.remove(copy, 0) { "Failure [DELETE_FAILED_INTERNAL_ERROR]" })
    }

    /** A switch added to the sync later must be locked in a copy too, or it is misleading again. */
    @Test
    fun `every switch pushed to the server that has a settings row is locked in a copy`() {
        val sync = File("src/main/java/af/shizuku/manager/ShizukuSettings.java").readText()
        val pushed = Regex("""updatePlusFeatureEnabled\("(\w+)"""").findAll(sync).map { it.groupValues[1] }.toSet()
        val rows =
            File("src/main/res/xml")
                .listFiles { f -> f.name.startsWith("settings_") }!!
                .flatMap { f -> Regex("""android:key="(\w+)"""").findAll(f.readText()).map { it.groupValues[1] } }
                .toSet()
        val missing = pushed.flatMap { listOf(it, "${it}_enabled") }.filter { it in rows && it !in ProfileCopies.SERVER_SETTINGS }
        assertTrue("$missing", pushed.size > 30 && missing.isEmpty())
        assertEquals(emptyList<String>(), ProfileCopies.SERVER_SETTINGS.keys.filter { it !in rows })
    }

    private companion object {
        const val PKG = "af.shizuku.plus.api"
    }
}

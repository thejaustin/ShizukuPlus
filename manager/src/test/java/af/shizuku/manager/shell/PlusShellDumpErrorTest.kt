package af.shizuku.manager.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlusShellDumpErrorTest {
    @Test
    fun `extracts message from error tag payload`() {
        assertEquals(
            "Experimental features disabled",
            PlusShell.unwrapErrorTag("<error>Experimental features disabled</error>"),
        )
        assertEquals(
            "Root node unavailable",
            PlusShell.unwrapErrorTag("<error>Root node unavailable</error>"),
        )
        assertEquals(
            "Failed to dump window hierarchy.",
            PlusShell.unwrapErrorTag("<error>   </error>"),
        )
    }

    @Test
    fun `returns null for valid hierarchy XML or empty text`() {
        assertNull(PlusShell.unwrapErrorTag("<node class=\"android.widget.FrameLayout\"/>"))
        assertNull(PlusShell.unwrapErrorTag(""))
        assertNull(PlusShell.unwrapErrorTag(null))
    }
}

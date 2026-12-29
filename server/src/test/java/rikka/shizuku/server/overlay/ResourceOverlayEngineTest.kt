package rikka.shizuku.server.overlay

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResourceOverlayEngineTest {
    /** Behaves like the overlay service: a registered overlay is off until it is enabled. */
    private class FakeBackend : OverlayBackend {
        val overlays = linkedMapOf<String, Boolean>()
        var failEnable = false
        var hang = false

        override fun register(owner: String, name: String, target: String, entries: List<OverlayEntry>) {
            overlays["$owner:$name"] = false
        }

        override fun setEnabled(identifier: String, enabled: Boolean, userId: Int) {
            if (failEnable) throw SecurityException("no")
            overlays[identifier] = enabled
        }

        override fun unregister(identifier: String) {
            overlays.remove(identifier)
        }

        override fun list(userId: Int): List<OverlayState> {
            if (hang) Thread.sleep(60_000)
            return overlays.map { OverlayState(it.key, it.value) }
        }
    }

    private val backend = FakeBackend()
    private val engine = ResourceOverlayEngine(backend, { true }, timeoutMs = 2_000)
    private val red = listOf(OverlayEntry("android:color/accent", 28, "#ff0000"))

    @Test
    fun `a set overlay is enabled, and setting it again replaces it`() {
        engine.set(APP, "accent", "android", red, 0)
        engine.set(APP, "accent", "android", red, 0)
        assertEquals(listOf("accent:true"), engine.list(APP, 0))
        assertEquals(1, backend.overlays.size)
    }

    @Test
    fun `an app can't see, switch or remove another app's overlay`() {
        engine.set(APP, "accent", "android", red, 0)
        for (other in listOf("com.other", "com.hex", "$APP.sub")) {
            assertEquals(emptyList(), engine.list(other, 0))
            assertFalse(engine.setEnabled(other, "accent", false, 0))
            assertFalse(engine.remove(other, "accent", 0))
        }
        assertEquals(listOf("accent:true"), engine.list(APP, 0))
    }

    @Test
    fun `an overlay can be switched off and removed`() {
        engine.set(APP, "accent", "android", red, 0)
        assertTrue(engine.setEnabled(APP, "accent", false, 0))
        assertEquals(listOf("accent:false"), engine.list(APP, 0))
        assertTrue(engine.remove(APP, "accent", 0))
        assertEquals(emptyMap(), backend.overlays.toMap())
    }

    @Test
    fun `a new overlay that can't be enabled is not left behind`() {
        backend.failEnable = true
        assertThrows<SecurityException> { engine.set(APP, "accent", "android", red, 0) }
        assertEquals(emptyMap(), backend.overlays.toMap())
    }

    @Test
    fun `without root it says so and touches nothing`() {
        val shell = ResourceOverlayEngine(backend, { false })
        assertThrows<UnsupportedOperationException> { shell.set(APP, "accent", "android", red, 0) }
        assertEquals(emptyMap(), backend.overlays.toMap())
    }

    @Test
    fun `after a hang, later calls fail at once`() {
        backend.hang = true
        val engine = ResourceOverlayEngine(backend, { true }, timeoutMs = 50)
        assertThrows<IllegalStateException> { engine.list(APP, 0) }
        backend.hang = false
        assertThrows<IllegalStateException> { engine.list(APP, 0) }
    }

    @Test
    fun `waiting behind slow calls is not taken for a hang`() {
        val slow =
            object : OverlayBackend by backend {
                override fun list(userId: Int): List<OverlayState> {
                    Thread.sleep(300)
                    return emptyList()
                }
            }
        val engine = ResourceOverlayEngine(slow, { true }, timeoutMs = 400)
        val callers = List(4) { Thread { runCatching { engine.list(APP, 0) } }.apply { start() } }
        callers.forEach { it.join() }
        assertEquals(0, engine.list(APP, 0).size)
    }

    @Test
    fun `values parse as colours and numbers, and nonsense is refused`() {
        assertEquals(0xFFFF0000.toInt(), ResourceOverlayEngine.parseInt("#ff0000"))
        assertEquals(0x80FF0000.toInt(), ResourceOverlayEngine.parseInt("#80ff0000"))
        assertEquals(0xFF112233.toInt(), ResourceOverlayEngine.parseInt("0xff112233"))
        assertEquals(-5, ResourceOverlayEngine.parseInt("-5"))
        assertEquals(0xFF112233.toInt(), ResourceOverlayEngine.parseInt("4279312947"))
        for (bad in listOf("", "red", "#fff0", "99999999999")) {
            assertThrows<IllegalArgumentException>(bad) { ResourceOverlayEngine.parseInt(bad) }
        }
        assertThrows<IllegalArgumentException> {
            engine.set(APP, "accent", "android", listOf(OverlayEntry("android:color/accent", 28, "red")), 0)
        }
    }

    @Test
    fun `names that could reach outside the app's own prefix are refused`() {
        for (bad in listOf("", "1a", "_a", "a.b", "a:b", "../x", "a/b")) {
            assertThrows<IllegalArgumentException>(bad) { engine.set(APP, bad, "android", red, 0) }
        }
    }

    private companion object {
        const val APP = "com.hexodus"
    }
}

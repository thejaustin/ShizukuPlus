package af.shizuku.manager.home

import org.junit.Assert.assertEquals
import org.junit.Test

class StartMethodResolverTest {
    @Test
    fun `uid 0 always reports Root`() {
        assertEquals(
            "Root",
            StartMethodResolver.resolve(0, "wireless_adb", 41235, "41235", "5555", "mtp,adb"),
        )
    }

    @Test
    fun `recorded wireless adb survives after wireless debugging turns off`() {
        assertEquals(
            "Wireless ADB (41235)",
            StartMethodResolver.resolve(2000, "wireless_adb", 41235, "", "", ""),
        )
    }

    @Test
    fun `recorded tcp start uses live persist port 5555 even when usb is attached`() {
        assertEquals(
            "ADB over TCP (5555)",
            StartMethodResolver.resolve(2000, "adb_tcp", 5555, "", "5555", "mtp,adb"),
        )
    }

    @Test
    fun `live usb overrides stale wireless record when no wireless or tcp port is active`() {
        assertEquals(
            "ADB (USB)",
            StartMethodResolver.resolve(2000, "wireless_adb", 41235, "", "", "mtp,adb"),
        )
    }

    @Test
    fun `device owner transport is preserved`() {
        assertEquals(
            "Device Owner",
            StartMethodResolver.resolve(2000, "device_owner", 0, "", "", ""),
        )
    }

    @Test
    fun `fallback prefers live tls then tcp then usb then generic ADB`() {
        assertEquals(
            "Wireless ADB (39001)",
            StartMethodResolver.resolve(2000, "", 0, "39001", "5555", "mtp,adb"),
        )
        assertEquals(
            "ADB over TCP (5555)",
            StartMethodResolver.resolve(2000, "", 0, "-1", "5555", "mtp,adb"),
        )
        assertEquals(
            "ADB (USB)",
            StartMethodResolver.resolve(2000, "", 0, "0", "-1", "mtp,adb"),
        )
        assertEquals(
            "ADB",
            StartMethodResolver.resolve(2000, "", 0, "", "", "mtp"),
        )
    }
}

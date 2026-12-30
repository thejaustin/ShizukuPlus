package af.shizuku.manager.adb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class AdbdWatchTest {
    @Test
    fun noticesWhenAdbdGoesAway() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { adbd ->
            AdbdWatch.open(adbd.localPort)!!.use { watch ->
                val connection = adbd.accept()
                assertFalse(watch.isGone())
                assertFalse("asking twice changes nothing", watch.isGone())
                connection.close()
                val deadline = System.currentTimeMillis() + 2_000
                while (!watch.isGone() && System.currentTimeMillis() < deadline) Thread.sleep(10)
                assertTrue(watch.isGone())
            }
        }
    }

    @Test
    fun nothingListeningIsNotAWatch() {
        val port = ServerSocket(0).use { it.localPort }
        assertNull(AdbdWatch.open(port))
    }
}

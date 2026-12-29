package af.shizuku.manager.utils

import android.os.Binder
import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import rikka.shizuku.server.ServerConstants

/** Only a server that reports an older build itself may be restarted without asking (#729). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ServerBuildTest {
    private class FakeServer(
        val answer: (Parcel) -> Boolean,
    ) : Binder() {
        override fun onTransact(
            code: Int,
            data: Parcel,
            reply: Parcel?,
            flags: Int,
        ): Boolean = code == ServerConstants.BINDER_TRANSACTION_getServerBuild && answer(reply!!)
    }

    private fun reporting(build: Int) =
        FakeServer {
            it.writeNoException()
            it.writeInt(build)
            true
        }

    @Test
    fun `a current server is left alone`() {
        val build = ServerBuild.query(reporting(INSTALLED))
        assertEquals(ServerBuild.Known(INSTALLED), build)
        assertFalse(build.isOlderThan(INSTALLED))
        assertFalse(build.mayRestartUnasked(INSTALLED))
    }

    @Test
    fun `an older server may be restarted`() {
        val build = ServerBuild.query(reporting(INSTALLED - 1))
        assertTrue(build.isOlderThan(INSTALLED))
        assertTrue(build.mayRestartUnasked(INSTALLED))
    }

    @Test
    fun `a server without the query is offered a restart, never restarted unasked`() {
        val build = ServerBuild.query(FakeServer { false })
        assertEquals(ServerBuild.Unsupported, build)
        assertTrue(build.isOlderThan(INSTALLED))
        assertFalse(build.mayRestartUnasked(INSTALLED))
    }

    @Test
    fun `a failed call says nothing about the server`() {
        val build =
            ServerBuild.query(
                FakeServer {
                    it.writeException(SecurityException("not allowed"))
                    true
                },
            )
        assertEquals(ServerBuild.Unknown, build)
        assertFalse(build.isOlderThan(INSTALLED))
        assertFalse(build.mayRestartUnasked(INSTALLED))
    }

    private companion object {
        const val INSTALLED = 3754
    }
}

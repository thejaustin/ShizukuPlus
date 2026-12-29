package rikka.shizuku.server

import android.os.IBinder
import android.os.Parcel
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Parcel.writeException rethrows exception types it can't carry. On a binder thread that reaches the
 * uncaught-exception handler, which stops the server for every app, so those are answered instead.
 */
class TransactFailureTest {

    @Test
    fun `types a Parcel can carry go to the caller as they are`() {
        for (e in listOf(
            SecurityException(),
            IllegalArgumentException(),
            NullPointerException(),
            IllegalStateException(),
            UnsupportedOperationException(),
        )) {
            assertTrue(ShizukuService.isReplyable(e), e.javaClass.name)
        }
    }

    @Test
    fun `other types are not thrown on the binder thread`() {
        for (e in listOf(ArrayIndexOutOfBoundsException(), ClassCastException(), RuntimeException(), ArithmeticException())) {
            assertFalse(ShizukuService.isReplyable(e), e.javaClass.name)
        }
    }

    @Test
    fun `the caller gets an IllegalStateException in a clean reply`() {
        val reply = mockk<Parcel>(relaxed = true)
        ShizukuService.replyWithIllegalState(ArrayIndexOutOfBoundsException(), reply, 0)
        verifyOrder {
            reply.setDataSize(0)
            reply.setDataPosition(0)
            reply.writeException(match { it is IllegalStateException && it.message == "ArrayIndexOutOfBoundsException" })
        }
    }

    @Test
    fun `a oneway call gets no reply`() {
        val reply = mockk<Parcel>(relaxed = true)
        ShizukuService.replyWithIllegalState(ClassCastException(), reply, IBinder.FLAG_ONEWAY)
        ShizukuService.replyWithIllegalState(ClassCastException(), null, 0)
        verify(exactly = 0) { reply.writeException(any()) }
    }
}

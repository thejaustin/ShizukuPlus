package rikka.shizuku.server

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderUriTest {
    @Test
    fun `ordinary uris pass, an at sign after the authority too`() {
        assertTrue(ProviderUri.staysInUser("content://sms/inbox"))
        assertTrue(ProviderUri.staysInUser("content://media/external/file?name=a@b"))
    }

    @Test
    fun `a uri naming another user is refused`() {
        assertFalse(ProviderUri.staysInUser("content://0@com.android.contacts/data"))
        assertFalse(ProviderUri.staysInUser("content://0%40com.android.contacts/data"))
        assertFalse(ProviderUri.staysInUser("file:///sdcard/a"))
        assertFalse(ProviderUri.staysInUser("content:///data"))
    }
}

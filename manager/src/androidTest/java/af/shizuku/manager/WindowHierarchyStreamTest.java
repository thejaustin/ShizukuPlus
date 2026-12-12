package af.shizuku.manager;

import android.os.Binder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import af.shizuku.common.util.WindowHierarchyStream;
import org.junit.Test;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Exercises descriptor ownership and UTF-8 over two Binder/Parcel wrappers on Android. */
public class WindowHierarchyStreamTest {
    private Binder endpoint(WindowHierarchyStream.Source source) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                return WindowHierarchyStream.onTransact(code, data, reply, source)
                        || super.onTransact(code, data, reply, flags);
            }
        };
    }

    @Test(timeout = 15000)
    public void completeLargeUnicodeTreeSurvivesTwoHops() throws Exception {
        StringBuilder xml = new StringBuilder("<node>");
        for (int i = 0; i < 20000; i++) {
            xml.append("<node text=\"Кириллица ⚡ &amp; &quot; ").append(i)
                    .append("\" bounds=\"[1,2][3,4]\" />");
        }
        xml.append("<node text=\"LAST_NODE_COMPLETE\" /></node>");
        byte[] expected = xml.toString().getBytes(StandardCharsets.UTF_8);
        assertTrue(expected.length > 1024 * 1024);
        Binder bridge = endpoint(() -> WindowHierarchyStream.pipe(xml.toString()));
        Binder server = endpoint(() -> WindowHierarchyStream.open(bridge));
        try (ParcelFileDescriptor fd = WindowHierarchyStream.open(server);
             ParcelFileDescriptor.AutoCloseInputStream input =
                     new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            assertArrayEquals(expected, output.toByteArray());
        }
    }

    @Test
    public void olderBinderReportsUnsupported() throws Exception {
        assertNull(WindowHierarchyStream.open(new Binder()));
    }

    @Test
    public void unrelatedTransactionDoesNotOpenTheSource() throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            assertFalse(WindowHierarchyStream.onTransact(1, data, reply, () -> {
                fail("Unrelated transaction reached hierarchy source");
                return null;
            }));
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Test(expected = SecurityException.class)
    public void wrongInterfaceTokenIsRejectedBeforeOpeningSource() throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("wrong.interface");
            data.setDataPosition(0);
            WindowHierarchyStream.onTransact(WindowHierarchyStream.TRANSACTION_OPEN, data, reply, () -> {
                fail("Wrong token reached hierarchy source");
                return null;
            });
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}

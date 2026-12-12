package af.shizuku.common.util;

import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;
import android.os.RemoteException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Optional streaming transaction shared by the AICore and accessibility bridge binders.
 * Kept outside the API submodule so existing AIDL method numbers and String clients stay intact.
 */
public final class WindowHierarchyStream {
    // An application transaction well outside the existing AIDL method range (ASCII "HIE").
    public static final int TRANSACTION_OPEN = 0x00484945;
    public static final String DESCRIPTOR = "af.shizuku.common.IWindowHierarchyStream";

    private WindowHierarchyStream() {}

    public interface Source {
        ParcelFileDescriptor open() throws IOException, RemoteException;
    }

    /** Returns false for unrelated transactions; permissions must be checked by source.open(). */
    public static boolean onTransact(int code, Parcel data, Parcel reply, Source source)
            throws RemoteException {
        if (code != TRANSACTION_OPEN) return false;
        data.enforceInterface(DESCRIPTOR);
        if (reply == null) throw new IllegalArgumentException("Hierarchy stream requires a reply");
        try (ParcelFileDescriptor stream = source.open()) {
            reply.writeNoException();
            reply.writeInt(stream == null ? 0 : 1);
            if (stream != null) stream.writeToParcel(reply, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
        } catch (IOException e) {
            throw new IllegalStateException("Could not open hierarchy stream", e);
        }
        return true;
    }

    /** Null means the peer predates streaming. An empty stream means unavailable/disabled. */
    public static ParcelFileDescriptor open(IBinder binder) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (!binder.transact(TRANSACTION_OPEN, data, reply, 0)) return null;
            reply.readException();
            return reply.readInt() == 0 ? null : ParcelFileDescriptor.CREATOR.createFromParcel(reply);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** The writer must run after returning the read end: XML can exceed pipe capacity too. */
    public static ParcelFileDescriptor pipe(String xml) throws IOException {
        byte[] bytes = xml != null ? xml.getBytes(StandardCharsets.UTF_8) : new byte[0];
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
        Thread writer = new Thread(() -> {
            // Do not use try-with-resources: closing AutoCloseOutputStream before catch runs
            // closes pipe[1] cleanly first, so closeWithError() fails and write errors are lost.
            ParcelFileDescriptor.AutoCloseOutputStream output =
                    new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
            try {
                output.write(bytes);
                output.close();
            } catch (IOException e) {
                try {
                    pipe[1].closeWithError("Hierarchy stream write failed");
                } catch (IOException ignored) {
                    try {
                        output.close();
                    } catch (IOException ignoredClose) {
                    }
                }
            }
        }, "aicore-hierarchy");
        writer.setDaemon(true);
        try {
            writer.start();
        } catch (RuntimeException | Error e) {
            pipe[0].close();
            pipe[1].close();
            throw e;
        }
        return pipe[0];
    }
}

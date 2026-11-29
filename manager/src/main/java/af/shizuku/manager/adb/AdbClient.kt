package af.shizuku.manager.adb

import af.shizuku.manager.adb.AdbProtocol.ADB_AUTH_RSAPUBLICKEY
import af.shizuku.manager.adb.AdbProtocol.ADB_AUTH_SIGNATURE
import af.shizuku.manager.adb.AdbProtocol.ADB_AUTH_TOKEN
import af.shizuku.manager.adb.AdbProtocol.A_AUTH
import af.shizuku.manager.adb.AdbProtocol.A_CLSE
import af.shizuku.manager.adb.AdbProtocol.A_CNXN
import af.shizuku.manager.adb.AdbProtocol.A_MAXDATA
import af.shizuku.manager.adb.AdbProtocol.A_OKAY
import af.shizuku.manager.adb.AdbProtocol.A_OPEN
import af.shizuku.manager.adb.AdbProtocol.A_STLS
import af.shizuku.manager.adb.AdbProtocol.A_STLS_VERSION
import af.shizuku.manager.adb.AdbProtocol.A_VERSION
import af.shizuku.manager.adb.AdbProtocol.A_WRTE
import rikka.core.util.BuildUtils
import timber.log.Timber
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

private const val TAG = "AdbClient"
private const val MAX_PAYLOAD = 1024 * 1024

/** adbd's own upper bound for one message payload. */
private const val MAX_PAYLOAD = 1024 * 1024

/** adbd's legacy auth token length (TOKEN_SIZE in adb's protocol). */
private const val ADB_TOKEN_SIZE = 20

/** Bounds on one [AdbClient.command]: the starter and the commands around it print a few KiB and finish in seconds. */
internal const val COMMAND_MAX_OUTPUT_BYTES = 256 * 1024
internal const val COMMAND_DEADLINE_MS = 120_000L

class AdbClient(
    private val host: String,
    private val port: Int,
    private val key: AdbKey,
    /** Called once, right after the public key was offered to adbd and the connection starts
     *  waiting for the user to accept the "Allow USB debugging?" dialog. */
    private val onAuthorizationPending: (() -> Unit)? = null,
    /**
     * Whether this port may answer the hello with the legacy token challenge instead of TLS, asked
     * when it does. Only adbd's own TCP port (adb tcpip) speaks it. Wireless debugging always
     * switches to TLS, so a port found through mDNS or the loopback scan that answers otherwise is
     * not the adbd this app paired with: the connection ends there, without answering.
     */
    private val allowLegacyAuth: () -> Boolean = { false },
    private val connectTimeoutMs: Int = 5000,
    private val pinStore: PreferenceAdbServerPinStore = AdbServerPin.store(),
    private val pinChangeLog: ((String) -> Unit)? = null,
    /** The exact SPKI the user confirmed; no other changed key is accepted. */
    private val expectedPin: String? = null,
    private val requireRecordedPin: Boolean = false,
    /**
     * Whether a first successful A_CNXN over TLS should commit the pin. Scan connections set this
     * to false so the brute-force scan cannot take the first-use pin.
     */
    private val commitFirstUse: Boolean = true,
    private val readTimeoutMs: Int = 15000,
    /** A discovery result must still present this key when the start connects. */
    private val requiredPin: String? = null,
) : Closeable {
    private val socketLock = Any()
    private var aborted = false

    /** Deadline/cancellation closes the raw socket, including an in-progress TLS handshake. */
    internal fun abort() =
        synchronized(socketLock) {
            aborted = true
            runCatching { socket?.close() }
        }

    @Volatile
    private var socket: Socket? = null
    private var plainInputStream: DataInputStream? = null
    private var plainOutputStream: DataOutputStream? = null

    private var useTls = false

    private var tlsSocket: SSLSocket? = null
    private var tlsInputStream: DataInputStream? = null
    private var tlsOutputStream: DataOutputStream? = null

    private val inputStream get() =
        (if (useTls) tlsInputStream else plainInputStream)
            ?: throw IllegalStateException("inputStream is null - AdbClient not connected or closed")
    private val outputStream get() =
        (if (useTls) tlsOutputStream else plainOutputStream)
            ?: throw IllegalStateException("outputStream is null - AdbClient not connected or closed")

    private var pinTrust: PinnedAdbServerTrustManager? = null
    val seenPin: String? get() = pinTrust?.seenPin

    fun connect() {
        require(port in 1..65535) { "port out of range: $port" }
        useTls = false // Reset TLS state for each connection attempt
        val s = Socket()
        synchronized(socketLock) {
            if (aborted) {
                s.close()
                throw java.net.SocketException("ADB connection cancelled")
            }
            socket = s
        }
        val address = InetSocketAddress(host, port)

        pinTrust = null
        try {
            s.connect(address, connectTimeoutMs)
            s.tcpNoDelay = true
            s.soTimeout = readTimeoutMs
            s.keepAlive = true

            plainInputStream = DataInputStream(s.getInputStream())
            val pout = DataOutputStream(s.getOutputStream())
            plainOutputStream = pout

            write(A_CNXN, A_VERSION, A_MAXDATA, "host::")

            var message = read()
            if (message.command != A_STLS && !allowLegacyAuth()) {
                throw AdbTlsRequiredException("adbd on port $port did not switch to TLS, which this port requires")
            }
            if (message.command == A_STLS) {
                if (!BuildUtils.atLeast29) {
                    error("Connect to adb with TLS is not supported before Android 9")
                }
                write(A_STLS, A_STLS_VERSION, 0)

                val trust = PinnedAdbServerTrustManager(pinStore, expectedPin, pinChangeLog, requireRecordedPin, requiredPin)
                pinTrust = trust
                val sslContext = key.sslContext(trust)
                val ts = sslContext.socketFactory.createSocket(s, host, port, true) as SSLSocket
                tlsSocket = ts
                ts.soTimeout = readTimeoutMs
                ts.startHandshake()
                Timber.tag(TAG).d("Handshake succeeded.")

                tlsInputStream = DataInputStream(ts.inputStream)
                tlsOutputStream = DataOutputStream(ts.outputStream)
                useTls = true

                message = read()
            } else if (message.command == A_AUTH) {
                if (message.arg0 != ADB_AUTH_TOKEN) error("not A_AUTH ADB_AUTH_TOKEN")
                // adbd's tokens are always 20 bytes (TOKEN_SIZE); sign nothing else.
                if (message.data?.size != ADB_TOKEN_SIZE) error("adb token of unexpected size ${message.data?.size}")
                write(A_AUTH, ADB_AUTH_SIGNATURE, 0, key.sign(message.data))

                message = read()
                if (message.command != A_CNXN) {
                    message = offerKeyAndAwaitAuthorization(s)
                }
            }

            if (message.command != A_CNXN) error("not A_CNXN")
            if (useTls && commitFirstUse) pinTrust?.commitFirstUse()
        } catch (e: Exception) {
            close()
            var reason: Throwable? = e
            while (reason != null) {
                if (reason is AdbServerPinMissingException) throw reason
                reason = reason.cause
            }
            if (pinTrust?.mismatchSeen == true) throw AdbServerCertChangedException(e, pinTrust?.seenPin)
            throw e
        }
    }

    /**
     * adbd answers an offered public key only when the user accepts its dialog: a denied dialog
     * gets no reply at all and leaves the connection open and unauthorised (AOSP adbd_auth.cpp,
     * DenyUsbDevice), so a rejection and an unanswered dialog look the same here. adbd raises one
     * dialog per key offer and queues the rest behind the one showing. Reconnecting after the
     * normal read timeout would therefore stack dialogs, so this holds the one connection open
     * for [AdbAuthWait.TIMEOUT_MS] after the last offer; "Ask again" may offer the key again on it,
     * once ([AdbAuthWait.reoffer]). Anything that goes wrong once the key has been offered (the
     * deadline, a dropped connection, a malformed reply) surfaces as [AdbAuthTimeoutException],
     * which callers do not retry.
     */
    private fun offerKeyAndAwaitAuthorization(s: Socket): AdbMessage {
        // Claim the wait slot before the key goes out: the claim is a single compare-and-set, so
        // two connections racing past their callers' advisory isWaiting() checks cannot both
        // offer a key and stack two dialogs. The loser aborts without adbd ever seeing its key.
        // Everything constructed after the CAS lives inside the try, so the slot cannot leak if
        // setup (e.g. the Timer's thread creation) fails: end() runs on every post-claim path.
        val deadlineHit = AtomicBoolean(false)
        if (!AdbAuthWait.tryBegin()) {
            throw AdbAuthPendingException("another start is already waiting for the adbd authorisation dialog")
        }
        var deadline: Timer? = null
        val timeoutMs = AdbAuthWait.timeoutMs
        // Offers and the end of the wait take this lock, so once this thread has read adbd's reply
        // no re-offer ("Ask again") is written. That narrows, but cannot close, the window in which
        // a key is offered on a connection adbd has just accepted (its A_CNXN may already be on the
        // wire), which raises a stray dialog.
        val offerLock = Any()
        var settled = false
        // When the wait ends, as System.nanoTime(); each offer moves it. Whether it has passed is
        // decided once, under this lock rather than offerLock (which a stuck write may hold while
        // the deadline must still close the socket): a deadline task already running when the key
        // is offered again then cannot close the renewed wait, and no key goes out once it has.
        val deadlineLock = Any()
        var deadlineAt = 0L
        var expired = false
        try {
            Timber.tag(TAG).i("Waiting up to %d ms for the user to accept the adbd authorisation dialog", timeoutMs)
            // A socket timeout bounds each read call, not the whole wait, so a peer trickling bytes
            // could hold the connection (and the process-wide gate) open. Close the socket at a
            // deadline instead, restarted by each offer so a re-offered key gets the whole wait.
            val timer = Timer("adb-auth-deadline", true).also { deadline = it }
            var deadlineTask: TimerTask? = null

            fun offer() {
                // Recorded before the key goes out and removed only when adbd accepts it, so every
                // other way this wait can end (the deadline, a dropped connection, the worker being
                // stopped or cancelled, this process dying) leaves the marker that stops unattended
                // starts from offering the key again. Whoever offered it, worker or not. An offer
                // that cannot be recorded is not made.
                check(AdbAuthWait.markUnanswered()) { "the pending authorisation could not be recorded" }
                // The new deadline is scheduled before the old one is cancelled and before the key
                // goes out: a timer that cannot take it fails this offer, and the old one stands.
                val task =
                    object : TimerTask() {
                        override fun run() {
                            synchronized(deadlineLock) {
                                if (expired || System.nanoTime() - deadlineAt < 0) return
                                expired = true
                            }
                            deadlineHit.set(true)
                            runCatching { s.close() }
                        }
                    }
                timer.schedule(task, timeoutMs.toLong())
                synchronized(deadlineLock) {
                    if (expired) {
                        task.cancel()
                        error("the deadline has passed")
                    }
                    deadlineAt = System.nanoTime() + timeoutMs * 1_000_000L
                }
                // For the prompt's text: when this wait now ends, as a time of day.
                AdbAuthWait.deadlineArmed(timeoutMs)
                deadlineTask?.cancel()
                deadlineTask = task
                write(A_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, key.adbPublicKey)
            }

            // The reply, read in slices of what is left of the wait: a backstop that ends it even if
            // no deadline task runs (the timer thread died, or its wall clock jumped).
            fun awaitReply(): AdbMessage {
                while (true) {
                    val leftMs =
                        synchronized(deadlineLock) {
                            ((deadlineAt - System.nanoTime()) / 1_000_000L).also { if (it <= 0) expired = true }
                        }
                    if (leftMs <= 0) {
                        deadlineHit.set(true)
                        throw java.net.SocketTimeoutException("deadline")
                    }
                    s.soTimeout = leftMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    try {
                        return read()
                    } catch (_: java.net.SocketTimeoutException) {
                        // A re-offer may have moved the deadline; the loop checks.
                    }
                }
            }

            synchronized(offerLock) { offer() }
            runCatching { onAuthorizationPending?.invoke() }
            // adbd never reports a denied dialog, so "Ask again" offers the key again on this
            // connection (AdbAuthWait.reoffer): one new dialog, on the user's tap. A wait re-offers
            // at most once, so it lasts at most about twice the timeout.
            AdbAuthWait.holdReoffer {
                synchronized(offerLock) {
                    if (settled) return@holdReoffer
                    Timber.tag(TAG).i("Offering the key again on the held connection")
                    offer()
                    // Under the lock too: it can then never run after the wait has ended, and so
                    // never posts a prompt for a wait that is gone.
                    runCatching { onAuthorizationPending?.invoke() }
                }
            }
            val message = awaitReply()
            synchronized(offerLock) { settled = true }
            if (message.command != A_CNXN) error("not A_CNXN")
            AdbAuthWait.clearUnanswered()
            return message
        } catch (e: Exception) {
            throw if (deadlineHit.get() || e is java.net.SocketTimeoutException) {
                AdbAuthTimeoutException("adbd authorisation dialog was not answered within ${timeoutMs / 1000}s")
            } else {
                AdbAuthTimeoutException("adbd did not accept the key: ${e.message}")
            }
        } finally {
            synchronized(offerLock) { settled = true }
            deadline?.cancel()
            AdbAuthWait.end()
            runCatching { s.soTimeout = 15000 }
        }
    }

    /**
     * Runs [cmd] and streams its output to [listener]. The read timeout bounds each read, not the
     * command, so the command as a whole is bounded too: at most [maxOutputBytes] of output and
     * [deadlineMs] from the start, checked as each message arrives (so up to one read timeout
     * later). Past either bound the connection is closed and an [AdbCommandLimitException] thrown.
     */
    fun command(
        cmd: String,
        maxOutputBytes: Int = COMMAND_MAX_OUTPUT_BYTES,
        deadlineMs: Long = COMMAND_DEADLINE_MS,
        listener: ((ByteArray) -> Unit)? = null,
    ) {
        val localId = 1
        val startedAt = System.nanoTime()
        var outputBytes = 0L

        fun checkBounds() {
            val reason =
                when {
                    outputBytes > maxOutputBytes -> "more than $maxOutputBytes bytes of output"
                    System.nanoTime() - startedAt > deadlineMs * 1_000_000L -> "still running after ${deadlineMs / 1000} s"
                    else -> return
                }
            close()
            throw AdbCommandLimitException("${cmd.substringBefore(':')} command stopped: $reason")
        }
        write(A_OPEN, localId, 0, cmd)
        // These services restart adbd; invalidate only once the command has been sent successfully.
        // A failed write keeps the existing pin so a retry does not trust a changed key blindly.
        if (cmd.startsWith("tcpip:") || cmd == "usb:") pinStore.clear()

        var message = read()
        when (message.command) {
            A_OKAY -> {
                while (true) {
                    message = read()
                    checkBounds()
                    val remoteId = message.arg0
                    if (message.command == A_WRTE) {
                        outputBytes += message.data?.size ?: 0
                        checkBounds()
                        message.data?.let { listener?.invoke(it) }
                        write(A_OKAY, localId, remoteId)
                    } else if (message.command == A_CLSE) {
                        write(A_CLSE, localId, remoteId)
                        break
                    } else {
                        error("not A_WRTE or A_CLSE")
                    }
                }
            }
            A_CLSE -> {
                val remoteId = message.arg0
                write(A_CLSE, localId, remoteId)
            }
            else -> {
                error("not A_OKAY or A_CLSE")
            }
        }
    }

    private fun write(
        command: Int,
        arg0: Int,
        arg1: Int,
        data: ByteArray? = null,
    ) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(
        command: Int,
        arg0: Int,
        arg1: Int,
        data: String,
    ) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(message: AdbMessage) {
        val os = if (useTls) tlsOutputStream else plainOutputStream
        if (os == null) {
            Timber.tag(TAG).w("write called on closed/unconnected AdbClient - dropping ${message.toStringShort()}")
            return
        }
        os.write(message.toByteArray())
        os.flush()
        Timber.tag(TAG).d("write ${message.toStringShort()}")
    }

    private fun read(): AdbMessage {
        val buffer = ByteBuffer.allocate(AdbMessage.HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)

        inputStream.readFully(buffer.array(), 0, 24)

        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val dataLength = buffer.int
        val checksum = buffer.int
        val magic = buffer.int
        // Check the header before trusting its length: a corrupt or hostile one could ask for a
        // 2 GB buffer. 1 MiB is adb's own MAX_PAYLOAD; we advertise far less (A_MAXDATA).
        if (magic != (command xor -1) || dataLength > MAX_PAYLOAD) {
            throw IllegalArgumentException("invalid adb header (command=$command, length=$dataLength)")
        }
        val data: ByteArray?
        // Bound the allocation: the length comes from the peer and is read before validation.
        if (dataLength > MAX_PAYLOAD) error("adb message too large: $dataLength")
        if (dataLength >= 0) {
            data = ByteArray(dataLength)
            inputStream.readFully(data, 0, dataLength)
        } else {
            data = null
        }
        val message = AdbMessage(command, arg0, arg1, dataLength, checksum, magic, data)
        message.validateOrThrow()
        Timber.tag(TAG).d("read ${message.toStringShort()}")
        return message
    }

    override fun close() {
        try {
            plainInputStream?.close()
        } catch (_: Throwable) {
        } finally {
            plainInputStream = null
        }
        try {
            plainOutputStream?.close()
        } catch (_: Throwable) {
        } finally {
            plainOutputStream = null
        }
        try {
            socket?.close()
        } catch (_: Exception) {
        } finally {
            socket = null
        }

        if (useTls) {
            try {
                tlsInputStream?.close()
            } catch (_: Throwable) {
            } finally {
                tlsInputStream = null
            }
            try {
                tlsOutputStream?.close()
            } catch (_: Throwable) {
            } finally {
                tlsOutputStream = null
            }
            try {
                tlsSocket?.close()
            } catch (_: Exception) {
            } finally {
                tlsSocket = null
            }
        }
    }
}

/** The peer on a port that must use TLS answered without it; nothing was signed or offered. */
class AdbTlsRequiredException(
    message: String,
) : IllegalStateException(message)

/** A command ran past its output or time bound; the connection was closed. */
class AdbCommandLimitException(
    message: String,
) : java.io.IOException(message)

package af.shizuku.manager.adb

import android.content.Context
import android.content.SharedPreferences
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import timber.log.Timber
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class FakeAdbClientHandler(
    private val context: Context,
    private val socket: Socket,
) {
    companion object {
        private const val TAG = "FakeAdbClient"
        private const val PREFS_NAME = "fake_adb_keys"
        private const val MAX_ADB_PAYLOAD_SIZE = 16 * 1024 * 1024 // 16MB, well above real adb's ~1MB max payload

        // Until it's authenticated a client must keep talking: a silent socket is dropped.
        private const val AUTH_READ_TIMEOUT_MS = 30_000
        private const val MAX_SIGNATURE_ATTEMPTS = 10

        // Without shell_v2 an adb client can't learn a command's exit code and reports success.
        // Raw bytes: the String constructor's trailing NUL would become part of the feature name.
        private val DEVICE_BANNER = "device::features=shell_v2".toByteArray()

        // Multiplexing
        private val localIdCounter = AtomicInteger(1)
    }

    private val inputStream = DataInputStream(socket.getInputStream())
    private val outputStream = DataOutputStream(socket.getOutputStream())

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // We only support one active session per connection, but could support multiple
    private val activeProcesses = ConcurrentHashMap<Int, ShizukuRemoteProcess>()

    // Present only for streams that speak the v2 shell protocol.
    private val stdinDecoders = ConcurrentHashMap<Int, ShellV2.Decoder>()

    fun loop() {
        socket.soTimeout = AUTH_READ_TIMEOUT_MS
        // Wait for CNXN
        var msg = readMessage()
        if (msg.command != AdbProtocol.A_CNXN) {
            Timber.tag(TAG).w("Expected CNXN, got ${msg.command}")
            return
        }

        // Send AUTH(TOKEN)
        val token = ByteArray(20)
        java.security.SecureRandom().nextBytes(token)
        writeMessage(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.ADB_AUTH_TOKEN, 0, token))

        var authenticated = false
        var signatureAttempts = 0
        while (!authenticated) {
            msg = readMessage()
            if (msg.command == AdbProtocol.A_AUTH) {
                if (msg.arg0 == AdbProtocol.ADB_AUTH_SIGNATURE) {
                    val signature =
                        msg.data ?: run {
                            Timber.tag(TAG).w("AUTH_SIGNATURE with null data — ignoring")
                            continue
                        }
                    if (++signatureAttempts > MAX_SIGNATURE_ATTEMPTS) {
                        Timber.tag(TAG).w("Too many signature attempts; closing")
                        return
                    }
                    if (verifySignature(token, signature)) {
                        authenticated = true
                        writeMessage(AdbMessage(AdbProtocol.A_CNXN, AdbProtocol.A_VERSION, AdbProtocol.A_MAXDATA, DEVICE_BANNER))
                    } else {
                        // Send another token, prompt client to try next key or send public key
                        java.security.SecureRandom().nextBytes(token)
                        writeMessage(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.ADB_AUTH_TOKEN, 0, token))
                    }
                } else if (msg.arg0 == AdbProtocol.ADB_AUTH_RSAPUBLICKEY) {
                    val rawKeyData =
                        msg.data ?: run {
                            Timber.tag(TAG).w("AUTH_RSAPUBLICKEY with null data — ignoring")
                            continue
                        }
                    val pubKeyStr = String(rawKeyData).trimEnd('\u0000')

                    // Always ask. A public key isn't a secret, so being sent one that's already
                    // trusted proves nothing; a client holding the private key signs the token
                    // above instead and never reaches this branch.
                    val allowed = promptUserForPairingBlocking(pubKeyStr)
                    if (allowed) {
                        authorizeKey(pubKeyStr)
                        authenticated = true
                        writeMessage(AdbMessage(AdbProtocol.A_CNXN, AdbProtocol.A_VERSION, AdbProtocol.A_MAXDATA, DEVICE_BANNER))
                    } else {
                        Timber.tag(TAG).w("User denied pairing for key ${FakeAdbPairingActivity.fingerprint(pubKeyStr)}")
                        return
                    }
                }
            } else {
                Timber.tag(TAG).e("Expected AUTH, got ${msg.command}")
                return
            }
        }

        Timber.tag(TAG).i("Client authenticated. Entering multiplex loop.")
        // Shell sessions can sit idle; only the handshake is time-limited.
        socket.soTimeout = 0

        while (true) {
            msg = readMessage()
            when (msg.command) {
                AdbProtocol.A_OPEN -> {
                    val remoteId = msg.arg0
                    val rawData = msg.data
                    if (rawData == null) {
                        Timber.tag(TAG).w("A_OPEN with null data — closing channel")
                        writeMessage(AdbMessage(AdbProtocol.A_CLSE, 0, remoteId, ByteArray(0)))
                    } else {
                        val destination = String(rawData).trimEnd('\u0000')
                        val request = ShellRequest.parse(destination)
                        if (request != null) {
                            startShellProcess(remoteId, request)
                        } else {
                            Timber.tag(TAG).w("Unsupported destination: $destination")
                            writeMessage(AdbMessage(AdbProtocol.A_CLSE, 0, remoteId, ByteArray(0)))
                        }
                    }
                }
                AdbProtocol.A_WRTE -> {
                    // The sender's id comes first: arg0 is the client's, arg1 is ours.
                    val localId = msg.arg1
                    val remoteId = msg.arg0
                    val writeData = msg.data
                    val process = activeProcesses[localId]
                    if (process != null && writeData != null) {
                        try {
                            writeStdin(process, stdinDecoders[localId], writeData)
                            writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, remoteId, ByteArray(0)))
                        } catch (e: Exception) {
                            Timber.tag(TAG).e(e, "Error writing to process stdin")
                        }
                    }
                }
                AdbProtocol.A_CLSE -> {
                    val localId = msg.arg1
                    stdinDecoders.remove(localId)
                    val process = activeProcesses.remove(localId)
                    process?.destroy()
                }
            }
        }
    }

    private fun writeStdin(
        process: ShizukuRemoteProcess,
        decoder: ShellV2.Decoder?,
        data: ByteArray,
    ) {
        if (decoder == null) {
            process.outputStream.write(data)
            process.outputStream.flush()
            return
        }
        decoder.feed(data) { id, payload ->
            when (id) {
                ShellV2.ID_STDIN -> {
                    process.outputStream.write(payload)
                    process.outputStream.flush()
                }

                ShellV2.ID_CLOSE_STDIN -> {
                    process.outputStream.close()
                }
            }
        }
    }

    private fun startShellProcess(
        remoteId: Int,
        request: ShellRequest,
    ) {
        val localId = localIdCounter.getAndIncrement()
        // A client can open a shell while Shizuku itself isn't running yet; newProcess() would
        // throw "binder haven't been received" (SHIZUKUPLUS-CQ). Refuse the channel quietly.
        if (!Shizuku.pingBinder()) {
            Timber.tag(TAG).w("Shell open refused: Shizuku is not running")
            writeMessage(AdbMessage(AdbProtocol.A_CLSE, 0, remoteId, ByteArray(0)))
            return
        }
        try {
            // Acknowledge the OPEN
            writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, remoteId, ByteArray(0)))

            val commandArray = if (request.command.isEmpty()) arrayOf("sh") else arrayOf("sh", "-c", request.command)
            // newProcess() is a Java platform type: null on some chipsets (e.g. MT6833) when the
            // binder is alive but process spawn fails. Treat null the same as an exception.
            val process =
                Shizuku.newProcess(commandArray, null, null)
                    ?: throw IllegalStateException("Shizuku.newProcess returned null")
            if (request.v2) stdinDecoders[localId] = ShellV2.Decoder()
            activeProcesses[localId] = process

            // Both streams are drained at once: a command that fills the stderr pipe would
            // otherwise block forever while we wait for the end of its stdout.
            val stderr = pump(process, process.errorStream, localId, remoteId, ShellV2.ID_STDERR.takeIf { request.v2 })
            val stdout = pump(process, process.inputStream, localId, remoteId, ShellV2.ID_STDOUT.takeIf { request.v2 })
            Thread {
                try {
                    stdout.join()
                    stderr.join()
                    val exitCode = process.waitFor()
                    if (request.v2) {
                        writeMessage(AdbMessage(AdbProtocol.A_WRTE, localId, remoteId, ShellV2.exitPacket(exitCode)))
                    }
                    process.destroy()
                    writeMessage(AdbMessage(AdbProtocol.A_CLSE, localId, remoteId, ByteArray(0)))
                } catch (e: Exception) {
                    // The client hung up, or the service died under the command.
                    Timber.tag(TAG).w("Shell stream ended early: %s", e.message)
                    runCatching { writeMessage(AdbMessage(AdbProtocol.A_CLSE, localId, remoteId, ByteArray(0))) }
                } finally {
                    activeProcesses.remove(localId)
                    stdinDecoders.remove(localId)
                }
            }.also { it.isDaemon = true }.start()
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to start shell process")
            if (request.v2) {
                val message = "Shizuku+: could not start the command\n".toByteArray()
                writeMessage(AdbMessage(AdbProtocol.A_WRTE, localId, remoteId, ShellV2.packet(ShellV2.ID_STDERR, message)))
                writeMessage(AdbMessage(AdbProtocol.A_WRTE, localId, remoteId, ShellV2.exitPacket(1)))
            }
            writeMessage(AdbMessage(AdbProtocol.A_CLSE, localId, remoteId, ByteArray(0)))
        }
    }

    /** Copies [input] to the client; [packetId] wraps it for the v2 protocol, null sends it as is. */
    private fun pump(
        process: ShizukuRemoteProcess,
        input: java.io.InputStream,
        localId: Int,
        remoteId: Int,
        packetId: Int?,
    ): Thread =
        Thread {
            // We don't wait for the client's OKAY between writes; real adb clients accept that.
            val buf = ByteArray(AdbProtocol.A_MAXDATA - ShellV2.HEADER_LENGTH)
            try {
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    val payload = if (packetId == null) buf.copyOf(r) else ShellV2.packet(packetId, buf, r)
                    writeMessage(AdbMessage(AdbProtocol.A_WRTE, localId, remoteId, payload))
                }
            } catch (_: Exception) {
                // The process or the client is gone. Nobody drains the pipe any more, so end the
                // command rather than leave it blocked on a full one.
                runCatching { process.destroy() }
            }
        }.also {
            it.isDaemon = true
            it.start()
        }

    private fun verifySignature(
        token: ByteArray,
        signature: ByteArray,
    ): Boolean {
        val allKeys = prefs.getStringSet("keys", emptySet()) ?: emptySet()
        for (keyStr in allKeys) {
            try {
                if (verifyAdbTokenSignature(parseAdbPublicKey(keyStr), token, signature)) return true
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Error verifying signature")
            }
        }
        return false
    }

    private fun authorizeKey(pubKeyStr: String) {
        val allKeys = prefs.getStringSet("keys", emptySet())?.toMutableSet() ?: mutableSetOf()
        allKeys.add(pubKeyStr)
        prefs.edit().putStringSet("keys", allKeys).apply()
    }

    private fun promptUserForPairingBlocking(pubKeyStr: String): Boolean {
        Timber.tag(TAG).i("Prompting user for pairing...")
        // Start an activity to ask the user. We must block until the result is available.
        // For now, let's implement a simple intent to FakeAdbPairingActivity and use a static lock/callback
        return FakeAdbPairingActivity.requestPairingSync(context, pubKeyStr)
    }

    private fun readMessage(): AdbMessage {
        val header = ByteArray(24)
        inputStream.readFully(header)
        val buf =
            java.nio.ByteBuffer
                .wrap(header)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val command = buf.int
        val arg0 = buf.int
        val arg1 = buf.int
        val data_length = buf.int
        val data_crc32 = buf.int
        val magic = buf.int

        // Something other than an adb client (another app probing localhost ports with HTTP, for
        // one) sent this. Checked before data_length, which would be garbage too.
        if (magic != command.inv() ||
            command !in
            intArrayOf(
                AdbProtocol.A_SYNC,
                AdbProtocol.A_CNXN,
                AdbProtocol.A_AUTH,
                AdbProtocol.A_OPEN,
                AdbProtocol.A_OKAY,
                AdbProtocol.A_CLSE,
                AdbProtocol.A_WRTE,
                AdbProtocol.A_STLS,
            )
        ) {
            throw NonAdbPeerException()
        }

        var data: ByteArray? = null
        if (data_length > 0) {
            // data_length comes straight off the wire before CRC/magic are verified, so a
            // corrupt or hostile peer can claim an arbitrary size here; without a cap this
            // allocates unboundedly and OOMs the process (Sentry SHIZUKUPLUS-8F, 825MB alloc).
            if (data_length > MAX_ADB_PAYLOAD_SIZE) {
                throw java.io.IOException("ADB message data_length $data_length exceeds max $MAX_ADB_PAYLOAD_SIZE")
            }
            data = ByteArray(data_length)
            inputStream.readFully(data)
        }
        return AdbMessage(command, arg0, arg1, data_length, data_crc32, magic, data)
    }

    private fun writeMessage(msg: AdbMessage) {
        synchronized(outputStream) {
            outputStream.write(msg.toByteArray())
            outputStream.flush()
        }
    }
}

/** The peer on the proxy port doesn't speak adb. Expected; not worth an error report. */
internal class NonAdbPeerException : java.io.IOException("Peer is not an adb client")

// adb signs the token as if it were a SHA-1 digest: PKCS#1 v1.5 over DigestInfo(SHA-1) || token
// (the same block AdbKey.sign builds by hand).
private val SHA1_DIGEST_INFO_PREFIX =
    byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

/** Checks the whole PKCS#1 block (padding and DigestInfo), not just that it ends with the token. */
internal fun verifyAdbTokenSignature(
    publicKey: java.security.PublicKey,
    token: ByteArray,
    signature: ByteArray,
): Boolean =
    runCatching {
        java.security.Signature.getInstance("NONEwithRSA").run {
            initVerify(publicKey)
            update(SHA1_DIGEST_INFO_PREFIX)
            update(token)
            verify(signature)
        }
    }.getOrDefault(false)

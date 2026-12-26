package rikka.shizuku.server

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** A finished command. Unlike a relaxed mock, its streams end, so code that reads them returns. */
class FakeProcess(
    private val code: Int = 0,
    output: String = "",
) : Process() {
    private val stdout = ByteArrayInputStream(output.toByteArray())
    private val stderr = ByteArrayInputStream(ByteArray(0))
    private val stdin = ByteArrayOutputStream()

    override fun getInputStream(): InputStream = stdout

    override fun getErrorStream(): InputStream = stderr

    override fun getOutputStream(): OutputStream = stdin

    override fun waitFor(): Int = code

    override fun exitValue(): Int = code

    override fun destroy() = Unit
}

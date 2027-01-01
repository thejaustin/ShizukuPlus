package af.shizuku.manager.home

/** Which port a Start tap should connect to. Ports are -1 (or anything outside 1..65535) when unknown. */
internal object StartPort {
    private fun Int.isPort() = this in 1..65535

    /**
     * service.adb.tcp.port keeps its value after USB debugging is switched off, so the property alone
     * doesn't mean adbd is there (#791). If the loopback probe ran and nothing answered on it, it is stale.
     */
    fun isStale(
        sysPropPort: Int,
        answeringPort: Int,
        probed: Boolean,
    ): Boolean = probed && sysPropPort.isPort() && !answeringPort.isPort()

    /** The port adbd can be reached on now, or -1. */
    fun live(
        answeringPort: Int,
        sysPropPort: Int,
        discoveredPort: Int,
        probed: Boolean,
    ): Int =
        when {
            answeringPort.isPort() -> answeringPort
            sysPropPort.isPort() && !isStale(sysPropPort, answeringPort, probed) -> sysPropPort
            discoveredPort.isPort() -> discoveredPort
            else -> -1
        }
}

package af.shizuku.manager.dhizuku

/** Argument checks for the Dhizuku calls that run code; kept free of Android types for tests. */
object DhizukuCodeRules {
    // Interface descriptors of the Shizuku+ server and its sub-binders (server, remote
    // process, Plus services, rish), and of the user service hosts.
    private val OWN_DESCRIPTOR_PREFIXES = listOf("moe.shizuku.", "af.shizuku.", "rikka.shizuku.", "rikka.rish.")

    /**
     * Whether a client may have a call relayed to a binder with this descriptor. One without a
     * name could be anything, ours included; system services all have one.
     */
    fun isRelayTarget(descriptor: String?): Boolean =
        !descriptor.isNullOrEmpty() && OWN_DESCRIPTOR_PREFIXES.none { descriptor.startsWith(it) }

    /** A user service is loaded only from a package of the uid asking for it. */
    fun isOwnPackage(
        packageName: String?,
        callerPackages: Array<out String>?,
    ): Boolean = !packageName.isNullOrEmpty() && callerPackages != null && packageName in callerPackages

    /** Null when [cmd] can be run, else why not. */
    fun commandError(cmd: Array<out String?>?): String? =
        when {
            cmd == null || cmd.isEmpty() -> "cmd is empty"
            cmd.any { it == null || '\u0000' in it } -> "cmd holds a null or NUL argument"
            cmd[0].isNullOrEmpty() -> "cmd has no program"
            else -> null
        }

    /** "KEY=value" entries as Dhizuku reads them: cut at the first NUL, no "=" means ignored. */
    fun parseEnvironment(env: Array<out String?>?): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        env?.forEach { raw ->
            val entry = raw?.substringBefore('\u0000') ?: return@forEach
            val sign = entry.indexOf('=')
            if (sign > 0) result[entry.substring(0, sign)] = entry.substring(sign + 1)
        }
        return result
    }
}

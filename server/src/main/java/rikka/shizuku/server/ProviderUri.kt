package rikka.shizuku.server

/** Checks content URIs that apps hand to the server. */
internal object ProviderUri {
    /**
     * Android reads content://10@authority as "user 10's provider", which would get an app past the
     * limit to its own user. An authority has no other use for an @.
     */
    fun staysInUser(uri: String): Boolean {
        if (!uri.startsWith("content://")) return false
        val authority = uri.removePrefix("content://").takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
        return authority.isNotBlank() && '@' !in authority && '%' !in authority
    }
}

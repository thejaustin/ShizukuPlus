package af.shizuku.manager.update

import af.shizuku.manager.BuildConfig

/** Release coordinates are compiled into each signed distribution. */
internal object ReleaseUrls {
    const val PAGE = "https://github.com/${BuildConfig.RELEASE_REPOSITORY}/releases"
    const val API = "https://api.github.com/repos/${BuildConfig.RELEASE_REPOSITORY}/releases"
    private val safeTag = Regex("^v?[0-9][0-9A-Za-z._-]{0,63}$")

    fun isTag(tag: String): Boolean = safeTag.matches(tag)

    fun tagPage(tag: String): String = if (isTag(tag)) "$PAGE/tag/$tag" else PAGE
}

package com.kendo.lofi.update

import java.net.URI

/**
 * Solo se abren enlaces del repo público de APK: https, host github.com exacto, sin usuario ni puerto raro.
 * Lo demás (otro host, otro repo, http, otra extensión) se descarta, aunque lo mande la API de GitHub.
 */
object ReleaseUrls {
    const val OWNER_REPO = "kendoulises05-svg/lofi-music-releases"
    private const val DOWNLOAD_PREFIX = "/$OWNER_REPO/releases/download/"
    private const val PAGE_PREFIX = "/$OWNER_REPO/releases"

    /** El APK de un release: `https://github.com/<repo>/releases/download/<tag>/<nombre>.apk`. */
    fun safeApkUrl(url: String?): String? = github(url)?.takeIf { uri ->
        val path = uri.rawPath
        path.startsWith(DOWNLOAD_PREFIX) &&
            path.removePrefix(DOWNLOAD_PREFIX).split('/').let { it.size == 2 && it.all(String::isNotEmpty) } &&
            path.endsWith(".apk", ignoreCase = true) &&
            uri.rawQuery == null &&
            uri.rawFragment == null
    }?.toString()

    /** La página de un release (respaldo si no hay APK): `https://github.com/<repo>/releases[/…]`. */
    fun safePageUrl(url: String?): String? = github(url)?.takeIf { uri ->
        val path = uri.rawPath
        path == PAGE_PREFIX || path.startsWith("$PAGE_PREFIX/")
    }?.toString()

    private fun github(url: String?): URI? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val ok =
            uri.scheme.equals("https", ignoreCase = false) &&
                uri.host == "github.com" &&
                uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port == 443) &&
                !uri.rawPath.isNullOrEmpty() &&
                ".." !in uri.rawPath &&
                "%2e" !in uri.rawPath.lowercase() &&
                "%2f" !in uri.rawPath.lowercase()
        return uri.takeIf { ok }
    }
}

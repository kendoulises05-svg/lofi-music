package com.kendo.lofi.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseUrlsTest {
    private val good = "https://github.com/kendoulises05-svg/lofi-music-releases/releases/download/v2.4.1/LofiMusic-2.4.1-arm64.apk"

    @Test fun aceptaElApkDelRepo() = assertEquals(good, ReleaseUrls.safeApkUrl(good))

    @Test fun rechazaHttp() = assertNull(ReleaseUrls.safeApkUrl(good.replace("https://", "http://")))

    @Test fun rechazaOtroHost() {
        assertNull(ReleaseUrls.safeApkUrl(good.replace("github.com", "evil.com")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("github.com", "github.com.evil.com")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("github.com", "objects.githubusercontent.com")))
    }

    @Test fun rechazaUsuarioYPuerto() {
        assertNull(ReleaseUrls.safeApkUrl(good.replace("github.com", "github.com@evil.com")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("github.com", "evil.com@github.com")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("github.com", "github.com:8443")))
    }

    @Test fun rechazaOtroRepo() {
        assertNull(ReleaseUrls.safeApkUrl(good.replace("lofi-music-releases", "otro-repo")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("kendoulises05-svg", "alguien")))
    }

    @Test fun rechazaRutasRaras() {
        assertNull(ReleaseUrls.safeApkUrl(good.replace("/v2.4.1/", "/v2.4.1/../../../../x/y/releases/download/a/")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("/v2.4.1/", "/%2e%2e/")))
        assertNull(ReleaseUrls.safeApkUrl(good.replace("/v2.4.1/", "/v2.4.1/extra/")))
        assertNull(ReleaseUrls.safeApkUrl("$good?x=1"))
        assertNull(ReleaseUrls.safeApkUrl("$good#x"))
    }

    @Test fun exigeApk() {
        assertNull(ReleaseUrls.safeApkUrl(good.removeSuffix(".apk") + ".zip"))
        assertNull(ReleaseUrls.safeApkUrl(null))
        assertNull(ReleaseUrls.safeApkUrl("no es url"))
        assertNull(ReleaseUrls.safeApkUrl("javascript:alert(1)//.apk"))
    }

    @Test fun paginaDelRelease() {
        val page = "https://github.com/kendoulises05-svg/lofi-music-releases/releases/tag/v2.4.1"
        assertEquals(page, ReleaseUrls.safePageUrl(page))
        assertNull(ReleaseUrls.safePageUrl("https://github.com/kendoulises05-svg/lofi-app/releases/tag/v2.4.1"))
        assertNull(ReleaseUrls.safePageUrl("https://evil.com/kendoulises05-svg/lofi-music-releases/releases"))
    }
}

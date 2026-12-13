// Motor de YouTube (InnerTube) tomado de ArchiveTune `core`, sin GenreBlock (el bloqueo vive en :app).
plugins {
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(libs.ktor.client.core) // algunas funciones de YouTube devuelven HttpResponse
    implementation(libs.ktor.client.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.encoding)
    implementation(libs.brotli)
    implementation(libs.newpipe.extractor)
    implementation(libs.re2j)
    testImplementation(libs.junit)
}

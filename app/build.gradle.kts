import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val localProperties =
    Properties().apply {
        rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load)
    }

android {
    namespace = "com.kendo.lofi"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.kendo.lofi"
        minSdk = 26
        targetSdk = 37
        versionCode = 35
        versionName = "2.4.2"

        val lastfmApiKey = localProperties.getProperty("LASTFM_API_KEY") ?: System.getenv("LASTFM_API_KEY") ?: ""
        buildConfigField("String", "LASTFM_API_KEY", "\"$lastfmApiKey\"")
        // Secreto de la app de Last.fm (para firmar los scrobbles); solo en local.properties
        val lastfmSecret = localProperties.getProperty("LASTFM_SECRET") ?: System.getenv("LASTFM_SECRET") ?: ""
        buildConfigField("String", "LASTFM_SECRET", "\"$lastfmSecret\"")
    }

    // Firma propia: la ruta de la llave y sus contraseñas van en local.properties (nunca en el repo)
    val releaseStore = localProperties.getProperty("RELEASE_STORE_FILE")?.let(::file)?.takeIf { it.isFile }
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = releaseStore
                storePassword = localProperties.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProperties.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProperties.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Sin R8: el motor de YouTube usa reflexión (ktor, serialización, QuickJS)
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":youtube"))
    implementation(project(":deobfuscator"))

    implementation(libs.activity)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.material3)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.timber)
    implementation(libs.work.runtime)
    implementation(libs.serialization.json)

    testImplementation(libs.junit)
    // org.json de verdad en las pruebas (el de Android solo existe en el teléfono)
    testImplementation(libs.json)
}

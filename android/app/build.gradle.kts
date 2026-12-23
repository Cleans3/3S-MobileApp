plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun prop(name: String, default: String) = providers.gradleProperty(name).orElse(default).get().trim()

// Dev server from the emulator. Release has no usable default: it must be set with -Pshelftap.apiBaseUrl.
val debugApiBaseUrl = prop("shelftap.apiBaseUrl", "https://10.0.2.2:8443/")
val releaseApiBaseUrl = prop("shelftap.apiBaseUrl", "https://api.shelftap.example/")
val apiPins = prop("shelftap.apiPins", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
val signingCertSha256 = prop("shelftap.signingCertSha256", "").replace(":", "").lowercase()
val inactivityMinutes = prop("shelftap.inactivityMinutes", "5").toInt()
val appVersionCode = prop("shelftap.versionCode", "1").toInt()
val appVersionName = prop("shelftap.versionName", "0.1.0")
// Release signing key, from the environment only (CI secret); without it assembleRelease leaves the APK unsigned.
val releaseKeystore: String? = providers.environmentVariable("SHELFTAP_KEYSTORE").orNull

require(debugApiBaseUrl.startsWith("https://") && releaseApiBaseUrl.startsWith("https://")) {
    "shelftap.apiBaseUrl must be https://"
}
require(debugApiBaseUrl.endsWith("/")) { "shelftap.apiBaseUrl must end with /" }
apiPins.forEach { require(Regex("sha256/[A-Za-z0-9+/]{43}=").matches(it)) { "bad pin '$it', want sha256/<44 base64 chars>" } }
require(signingCertSha256.isEmpty() || Regex("[0-9a-f]{64}").matches(signingCertSha256)) {
    "shelftap.signingCertSha256 must be 64 hex chars"
}
// A release build must pin the API host with two keys: the one in use and a backup (Android: without a backup pin, a key
// change locks every installed app out until an update). -Pshelftap.allowUnpinnedRelease=true is the way out for a local
// build that has no server certificate yet; it prints a warning.
val allowUnpinnedRelease = prop("shelftap.allowUnpinnedRelease", "false").toBoolean()
if (gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) } && apiPins.distinct().size < 2) {
    if (!allowUnpinnedRelease) {
        throw GradleException(
            "A release build needs two different certificate pins (-Pshelftap.apiPins=sha256/<current>,sha256/<backup>); " +
                "found ${apiPins.distinct().size}. For a local build without a server certificate pass -Pshelftap.allowUnpinnedRelease=true.",
        )
    }
    logger.warn("WARNING: release built WITHOUT full certificate pinning (${apiPins.distinct().size} pin(s), allowUnpinnedRelease)")
}

android {
    namespace = "shelftap.android"
    // Compose 1.12, lifecycle 2.11, navigation 2.10, coil 3.6 and OkHttp 5.5 all require compileSdk 37; behaviour stays at targetSdk 36.
    compileSdk = 37

    defaultConfig {
        applicationId = "shelftap.android"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("long", "INACTIVITY_LIMIT_MS", "${inactivityMinutes * 60_000L}L")
        buildConfigField("String", "SIGNING_CERT_SHA256", "\"$signingCertSha256\"")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("SHELFTAP_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("SHELFTAP_KEY_ALIAS").orElse("shelftap").get()
                keyPassword = providers.environmentVariable("SHELFTAP_KEY_PASSWORD").orElse(providers.environmentVariable("SHELFTAP_KEYSTORE_PASSWORD")).get()
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
            // Dev TLS is a user-installed CA (network_security_config debug-overrides), so debug never pins.
            buildConfigField("String", "API_PINS", "\"\"")
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
            buildConfigField("String", "API_PINS", "\"${apiPins.joinToString(",")}\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // For timing only, never shipped: release without the debug flag (R8, Baseline Profile) signed with the debug key, against the dev
        // server (src/measure/ trusts its user-installed CA). Build with `assembleMeasure -Pshelftap.apiBaseUrl=https://<host>:8443/`.
        create("measure") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
            buildConfigField("String", "API_PINS", "\"\"")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.all { it.useJUnit() }
    }

    // The BouncyCastle jars (JMRTD, CCCD login) each carry the same license and OSGi files.
    packaging {
        resources {
            excludes += listOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.work.runtime)
    implementation(libs.zxing.core)
    // CCCD (ICAO 9303) chip login: PACE, file reads and Active Authentication (nfc/Cccd.kt).
    implementation(libs.jmrtd)
    implementation(libs.scuba.sc.android)
    // Barcode / ISBN scanner (lookup and reserve only; borrowing stays NFC).
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlin.test.junit)
    // UI audit (androidTest/uiaudit): real screens on a device, checked with the Accessibility Test Framework.
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.accessibility.test.framework)
    androidTestImplementation(libs.guava) // ATF exposes Guava types in its API
    // Compose ui-test pulls Espresso 3.5.0, which calls InputManager.getInstance by reflection; that method is gone on Android 17 (API 37).
    androidTestImplementation(libs.androidx.test.espresso.core)
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "optdemo.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "optdemo.app" // Android bắt buộc tên gói có ít nhất một dấu chấm
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        // region:r8-after
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
        // endregion:r8-after
        // Cùng mã nguồn, chỉ tắt R8. Mã ứng dụng riêng nên cài được song song với bản release.
        // region:r8-before
        create("noR8") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            applicationIdSuffix = ".nor8"
            matchingFallbacks += "release"
        }
        // endregion:r8-before
    }

    // Ảnh gốc 4288x2848 cho demo B1, dùng chung tệp có sẵn trong repo để không lưu hai bản.
    sourceSets["main"].assets.directories.add("$rootDir/../../../android/app/src/androidTest/assets/measure")

    buildFeatures { compose = true }
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-tls:5.5.1")
    implementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}

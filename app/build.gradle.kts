plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVer = groovy.json.JsonSlurper().parse(rootProject.file("version.json")) as Map<*, *>

android {
    namespace = "ir.lowping.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "ir.lowping.app"
        minSdk = 24
        targetSdk = 34
        versionCode = (appVer["versionCode"] as Number).toInt()
        versionName = appVer["versionName"].toString()
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("com.wireguard.android:tunnel:1.0.20230706")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    // هسته Xray (در GitHub Actions دانلود می‌شود)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
}

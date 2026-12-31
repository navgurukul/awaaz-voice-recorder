import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Anonymous usage counts go to Google Analytics for Firebase, set up by app/google-services.json (not a secret).
// Without the file the app still builds and sends nothing.
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

android {
    namespace = "org.navgurukul.awaaz"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.navgurukul.awaaz"
        minSdk = 26
        targetSdk = 36
        // CI passes -PversionCode=<next code on Play>; local builds default to 1.
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "0.1.15"
        // Speech models run on ARM phones; x86_64 keeps emulators working.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        // On-device tests (app/src/androidTest), run on Firebase Test Lab: FullDiskTest fills the phone's storage.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Upload key comes from environment variables (CI secrets) or ~/.gradle/gradle.properties.
    // Without it, release builds fall back to the debug key so they still install for testing.
    val uploadStore = (System.getenv("AWAAZ_KEYSTORE") ?: project.findProperty("awaaz.keystore") as String?)
        ?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (uploadStore != null) create("upload") {
            storeFile = uploadStore
            storePassword = System.getenv("AWAAZ_KEYSTORE_PASSWORD") ?: project.findProperty("awaaz.keystorePassword") as String?
            keyAlias = System.getenv("AWAAZ_KEY_ALIAS") ?: project.findProperty("awaaz.keyAlias") as String? ?: "upload"
            keyPassword = System.getenv("AWAAZ_KEY_PASSWORD") ?: project.findProperty("awaaz.keyPassword") as String?
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // Robolectric runs the app's screens as plain unit tests, with no emulator (LaunchSmokeTest, ScreensTest).
    testOptions { unitTests.isIncludeAndroidResources = true }
    androidResources { generateLocaleConfig = true } // lists our languages in the phone's App languages setting
    packaging { jniLibs { useLegacyPackaging = false } }
    // RNNoise (noise removal) is built from source in src/main/cpp.
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
}

// sherpa-onnx (Apache-2.0, k2-fsa): speaker labels, offline. (Speech to text is TinyASR, in src/main/cpp/tinyasr.) Not on
// Maven Central, so the official release AAR is fetched once into app/libs (gitignored) and checked against its SHA-256.
val sherpaAar: File = file("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar").also { f ->
    val sha = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
    fun sum(x: File) = MessageDigest.getInstance("SHA-256").digest(x.readBytes()).joinToString("") { b -> "%02x".format(b) }
    if (!f.exists() || sum(f) != sha) {
        f.parentFile.mkdirs()
        val tmp = File(f.path + ".part")
        URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar")
            .toURL().openStream().use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        check(sum(tmp) == sha) { "sherpa-onnx AAR checksum mismatch" }
        tmp.renameTo(f)
    }
}

dependencies {
    implementation(files(sherpaAar))
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.json:json:20240303") // Android's org.json is a stub in local unit tests
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    testImplementation(composeBom)
    testImplementation("org.robolectric:robolectric:4.16") // LaunchSmokeTest and ScreensTest, without an emulator
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")

    // Anonymous usage counts (Analytics.kt), without the advertising ID library.
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-analytics") {
        exclude(group = "com.google.android.gms", module = "play-services-ads-identifier")
    }

}

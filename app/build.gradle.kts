import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing comes from local.properties (never committed), e.g.
//   release.storeFile=C:/keys/twicebaked-release.jks
//   release.storePassword=...   release.keyAlias=twicebaked   release.keyPassword=...
// Without it, assembleRelease produces an unsigned APK.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.twicebaked.launcher"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.twicebaked.launcher"
        minSdk = 29            // AYN Thor ships Android 13; 29 keeps older handhelds
        targetSdk = 36
        versionCode = 5
        versionName = "0.2.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        localProps.getProperty("release.storeFile")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = localProps.getProperty("release.storePassword")
                keyAlias = localProps.getProperty("release.keyAlias")
                keyPassword = localProps.getProperty("release.keyPassword")
            }
        }
    }
    buildTypes {
        release {
            // R8 is off: Godot and the plugins are reached through JNI and reflection.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        // Duplicate jar metadata (okhttp, bouncycastle, protobuf); none is needed at runtime.
        resources.excludes += setOf("META-INF/*", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

dependencies {
    implementation(project(":godot-plugin"))
    // Built by engine/build_godot_lib.sh from the Godot 3.x commit Brotato uses.
    implementation(files("../engine/out/godot-lib.release.aar"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.fragment.ktx)
    implementation(libs.navigation.compose)
    implementation(libs.coroutines.android)
    implementation(libs.javasteam)
    implementation(libs.javasteam.depotdownloader)
    implementation(libs.protobuf.java)
    implementation(libs.bouncycastle)
    // JavaSteam decompresses Zstandard depot chunks with zstd-jni but doesn't declare it.
    // The @aar build carries the Android native libraries (the plain jar is desktop-only).
    // 1.5.7-6 is the last release that compiles against SDK 36 (1.6.x needs 37).
    implementation("com.github.luben:zstd-jni:1.5.7-6@aar")
    // ...and LZMA ("VZip") depot chunks with xz, also undeclared.
    implementation("org.tukaani:xz:1.12")
    implementation(libs.zxing.core)
    implementation(libs.coil.compose)
    implementation(libs.security.crypto)
}

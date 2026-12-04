plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.retato.launcher"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.retato.launcher"
        minSdk = 29            // AYN Thor ships Android 13; 29 keeps older handhelds
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += setOf("META-INF/*") }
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
    implementation(libs.zxing.core)
    implementation(libs.coil.compose)
    implementation(libs.security.crypto)
}

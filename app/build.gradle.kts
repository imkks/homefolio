plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "com.homefolio.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.evertrail.allcap"
        minSdk = 26
        targetSdk = 35
        versionCode = 30
        versionName = "0.7.0"
    }
    // Stable debug signing: the VM's default /root/.android/debug.keystore is
    // regenerated on restart, which changes the APK signature and blocks
    // updates (INSTALL_FAILED_UPDATE_INCOMPATIBLE) — this already bit Selvane
    // and Homefolio v3->v4. Prefer the persistent workspace keystore when
    // present; fall back to the default elsewhere (CI / fresh checkout),
    // where a one-time uninstall may be needed.
    signingConfigs {
        getByName("debug") {
            val ks = file("../../tools/android-debug.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    buildTypes { release { isMinifyEnabled = true; isShrinkResources = true } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
dependencies {
    implementation(project(":core:model")); implementation(project(":core:ledger"))
    implementation(project(":core:tax")); implementation(project(":core:ingest"))
    implementation(project(":core:feeds")); implementation(project(":core:privacy"))
    implementation(project(":core:database"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui); implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.ktx); implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.pdfbox.android)
    implementation(libs.androidx.biometric)
    // Must stay explicit: without it, biometric 1.1.0 resolves fragment
    // 1.2.5 and every ActivityResultLauncher (import/backup pickers)
    // crashes in FragmentActivity.checkForValidRequestCode.
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.room.runtime); implementation(libs.androidx.room.ktx)
    // Pure-Java zstd streaming for bulk archives (no native .so; see
    // gradle/libs.versions.toml for the zstd-jni evaluation).
    implementation(libs.aircompressor)
    testImplementation(libs.junit.jupiter); testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.sqlite.jdbc)
}
tasks.withType<Test> { useJUnitPlatform() }

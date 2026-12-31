plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    // Pure-Java zstd for the captn3m0 bulk archives (see libs.versions.toml
    // for why zstd-jni cannot run on Android). The app layer declares the
    // same dependency for its streaming transport.
    implementation(libs.aircompressor)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
tasks.test { useJUnitPlatform() }

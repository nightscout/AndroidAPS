plugins {
    alias(libs.plugins.android.library)
    id("android-module-dependencies")
    id("test-module-dependencies")
    id("jacoco-module-dependencies")
}

android {
    namespace = "app.aaps.pump.tandem.emulator"
}

dependencies {
    implementation(project(":core:interfaces"))
    // The emulated pump answers with the same pumpX2 messages a real Tandem pump is parsed into.
    implementation(libs.com.github.jwoglom.pumpx2.android)
}

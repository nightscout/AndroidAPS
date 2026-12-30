plugins {
    alias(libs.plugins.android.library)
    id("android-module-dependencies")
    id("test-module-dependencies")
    id("jacoco-module-dependencies")
    // The emulated pump is saved for a test that kills the app.
    id("kotlinx-serialization")
}

android {
    namespace = "app.aaps.pump.danar.emulator"
}

dependencies {
    implementation(project(":core:interfaces"))
    implementation(project(":pump:dana:common"))

    testImplementation(project(":shared:tests"))

}

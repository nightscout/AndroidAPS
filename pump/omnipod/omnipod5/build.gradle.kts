plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.metro)
    id("kotlinx-serialization")
    id("android-module-dependencies")
    id("test-module-dependencies")
    // Robolectric and the Compose test artifacts, for the tests of the certificate screens on the JVM.
    id("compose-test-module-dependencies")
    id("jacoco-module-dependencies")
}

android {
    namespace = "app.aaps.pump.omnipod.omnipod5"
}

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:interfaces"))
    implementation(project(":core:keys"))
    implementation(project(":core:utils"))
    implementation(project(":core:ui"))
    implementation(project(":pump:common"))
    implementation(project(":pump:omnipod:common"))
    implementation(project(":pump:omnipod:emulator"))

    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.rxjava3)
    implementation(libs.kotlinx.coroutines.rx3)

    implementation(libs.jetbrains.compose.ui.tooling.preview)
    debugImplementation(libs.jetbrains.compose.ui.tooling)

    implementation(libs.androidx.webkit)

    testImplementation(project(":shared:tests"))
    ksp(libs.androidx.room.compiler)
}

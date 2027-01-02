plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.metro)
    id("android-module-dependencies")
    id("test-module-dependencies")
    id("compose-test-module-dependencies")
    id("jacoco-module-dependencies")
}

android {

    namespace = "app.aaps.pump.tandem"

}

// The screen tests use Robolectric. Each test JVM starts Robolectric once, which takes about 20 s
// alone and much longer when all JVMs start it at the same time. With 2 JVMs the tests of this module
// ran in about 150 s instead of 210 s (measured 2026-12-18, 12 cores), with no failures. This is set
// for this module only. A machine with fewer cores keeps its smaller count.
tasks.withType<Test>().configureEach {
    maxParallelForks = maxParallelForks.coerceAtMost(2)
}


ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}


dependencies {
    // aaps core
    implementation(project(":core:data"))
    implementation(project(":core:interfaces"))
    implementation(project(":core:objects"))
    implementation(project(":core:keys"))
    implementation(project(":core:ui"))

    testImplementation(project(":shared:impl"))
    testImplementation(project(":shared:tests"))

    implementation(libs.jetbrains.compose.ui.tooling.preview)
    debugImplementation(libs.jetbrains.compose.ui.tooling)


    // pump-common
    implementation(project(":pump:common"))

    // The in-tree emulator, picked by the `emulate_tandem` option (TandemLinkBindings).
    implementation(project(":pump:tandem:emulator"))

    // room database
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room.compiler)

    // pumpX2 (tandem comm library)
    implementation(libs.com.jakewharton.timber)
    implementation(libs.com.github.weliem.blessed.android)
    implementation(libs.com.github.jwoglom.pumpx2.android)

    // compose project specific
    implementation(libs.androidx.compose.navigation)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.io.github.vanpra.compose.dialogs.datetime)

}

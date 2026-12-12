plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.metro)
    id("android-module-dependencies")
    id("test-module-dependencies")
    id("jacoco-module-dependencies")
}

android {

    namespace = "app.aaps.pump.tandem"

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
    implementation(libs.androidx.room.rxjava3)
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

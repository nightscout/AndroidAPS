plugins {
    id("kmp-android-library")
    alias(libs.plugins.ksp)
    id("kotlinx-serialization")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    // Metro builds this module's classes into the graph.
    alias(libs.plugins.metro)
}

registerKeyStrings("equil")

compose.resources {
    packageOfResClass = "app.aaps.pump.equil.resources"
    publicResClass = false
}

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

// The Equil driver (also Lumipod). Its code is in commonMain; androidMain and iosMain have the Room file and the
// registration of their platform.
kotlin {
    android {
        namespace = "app.aaps.pump.equil"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
    sourceSets {
        commonMain {
            dependencies {
                api(project(":pump:equil:protocol"))
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":core:objects"))
                implementation(project(":core:utils"))
                implementation(project(":core:ui"))
                // The in-tree emulator, picked by the `emulate_equil` option.
                implementation(project(":pump:equil:emulator"))
                // The pump history of the driver, with Room for every target.
                api(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)
                implementation(libs.jetbrains.compose.runtime)
                implementation(libs.jetbrains.compose.foundation)
                implementation(libs.jetbrains.compose.ui)
                implementation(libs.jetbrains.compose.material3)
                implementation(libs.jetbrains.compose.material.icons.extended)
                implementation(libs.jetbrains.compose.ui.tooling.preview)
                // The multiplatform lifecycle: ViewModel, viewModelScope and collectAsStateWithLifecycle.
                implementation(libs.jetbrains.lifecycle.viewmodel.compose)
                implementation(libs.jetbrains.lifecycle.runtime.compose)
                // The pump picture of the overview screen and the frames of the wizard animations
                // (src/commonMain/composeResources).
                implementation(libs.jetbrains.compose.components.resources)
            }
        }
        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        iosMain {
            dependencies {
                // The history database is opened with the bundled SQLite, as the AAPS database is
                // (EquilHistoryIosBindings).
                implementation(libs.androidx.sqlite.bundled)
            }
        }
        // Written by hand: test-module-dependencies applies com.android.library, so this module cannot use it.
        getByName("androidHostTest") {
            dependencies {
                implementation(project(":shared:tests"))
                implementation(kotlin("test"))
                implementation(libs.org.junit.jupiter)
                implementation(libs.org.junit.jupiter.api)
                implementation(libs.org.mockito.junit.jupiter)
                implementation(libs.org.mockito.kotlin)
                implementation(libs.joda.time)
                implementation(libs.com.google.truth)
                implementation(libs.org.skyscreamer.jsonassert)
                implementation(libs.kotlinx.coroutines.test)
                // The profiles of TestBaseWithProfile are read from JSON, which the Android stub would give as null.
                implementation(libs.org.json.android)
                // The reference for the JSON the driver saves: Gson wrote it before.
                implementation(libs.com.google.code.gson)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

dependencies {
    // Room writes the database's constructor for each target. A target without it still compiles and fails only when
    // the database is first opened.
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
    add("kspJvm", libs.androidx.room.compiler)
}

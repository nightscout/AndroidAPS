plugins {
    id("kmp-android-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    // Metro builds this module's classes into the graph.
    alias(libs.plugins.metro)
}

registerKeyStrings("omnipodDash")

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

// The Omnipod Dash driver. Its code moves from androidMain to commonMain step by step.
kotlin {
    android {
        namespace = "app.aaps.pump.omnipod.dash"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
        // The instrumented test of the history database. Its source set is src/androidDeviceTest.
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":core:utils"))
                implementation(project(":core:ui"))
                implementation(project(":pump:omnipod:common"))
                implementation(project(":pump:omnipod:emulator"))
                // The pod history. The entity, the DAO and the database class are common; each platform opens its own
                // file (Android: OmnipodDashHistoryBindings, iOS: DashHistoryIosBindings).
                api(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)

                implementation(libs.jetbrains.compose.ui.tooling.preview)
            }
        }
        androidMain {
            dependencies {
                // The in-tree pod emulator, picked by the `emulate_omnipod_dash` option (OmnipodDashBindings). An
                // Android library: the code that uses it stays in androidMain until that module is multiplatform.
                implementation(libs.jetbrains.compose.ui.tooling)
            }
        }
        iosMain {
            dependencies {
                // The history database is opened with the bundled SQLite, as the AAPS database is
                // (DashHistoryIosBindings).
                implementation(libs.androidx.sqlite.bundled)
            }
        }
        // The tests that run on the iOS simulator (ios-ci).
        iosTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        // Hand written rather than taken from test-module-dependencies, which applies com.android.library and so
        // cannot be used here.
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
                // Hex in the tests of the pod messages.
                implementation(libs.commons.codec)
                // RxDashBleManager: the Rx view of the BLE manager that OmnipodDashBleManagerTest still uses.
                implementation(libs.kotlinx.coroutines.rx3)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
        // Instrumented tests are JUnit 4.
        getByName("androidDeviceTest") {
            dependencies {
                implementation(project(":shared:tests"))
                implementation(libs.androidx.test.ext)
                implementation(libs.androidx.test.rules)
                implementation(libs.com.google.truth)
                implementation(libs.org.mockito.android)
                implementation(libs.org.mockito.kotlin)
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}

// :shared:tests brings JUnit 5, and JUnit 6 uses Java records, which the device test cannot dex.
configurations.named("androidDeviceTestImplementation") {
    exclude(group = "org.junit.jupiter")
    exclude(group = "org.junit.platform")
}

dependencies {
    // Room writes the database's constructor for each target. A target without it still compiles, and fails when the
    // database is first opened.
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
    add("kspJvm", libs.androidx.room.compiler)
}

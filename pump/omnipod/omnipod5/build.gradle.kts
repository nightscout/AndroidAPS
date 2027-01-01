plugins {
    id("kmp-android-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    // Metro builds this module's classes into the graph.
    alias(libs.plugins.metro)
    id("kotlinx-serialization")
}

registerKeyStrings("omnipod5")

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

// The Omnipod 5 driver. Its code is in commonMain. androidMain holds the Android ports: the Keystore, the web view
// of the certificate import, the history file and the Android registration (O5AndroidRegistration).
kotlin {
    android {
        namespace = "app.aaps.pump.omnipod.omnipod5"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
        // The instrumented test of the Android Keystore cipher. Its source set is src/androidDeviceTest.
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
                // file (Android: openO5HistoryDatabase).
                api(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)

                implementation(libs.jetbrains.compose.ui.tooling.preview)
            }
        }
        androidMain {
            dependencies {
                // The screens that get the certificates of the Insulet account.
                implementation(libs.androidx.webkit)
                implementation(libs.jetbrains.compose.ui.tooling)
            }
        }
        iosMain {
            dependencies {
                // The history database is opened with the bundled SQLite, as the AAPS database is
                // (O5HistoryIosBindings).
                implementation(libs.androidx.sqlite.bundled)
            }
        }
        // The tests that run on the iOS simulator (ios-ci).
        iosTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        // The tests that run on every target, also on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        // Hand written rather than taken from test-module-dependencies and compose-test-module-dependencies, which
        // apply com.android.library and so cannot be used here.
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
                // The tests of the certificate screens run on the JVM with Robolectric. They are JUnit 4 tests; the
                // vintage engine runs them next to the JUnit 5 ones.
                implementation(libs.jetbrains.compose.ui.test.junit4)
                implementation(libs.androidx.compose.ui.test.manifest)
                implementation(libs.org.robolectric)
                runtimeOnly(libs.org.junit.vintage.engine)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
        // Instrumented tests are JUnit 4.
        getByName("androidDeviceTest") {
            dependencies {
                implementation(libs.androidx.test.ext)
                implementation(libs.androidx.test.rules)
                implementation(libs.com.google.truth)
            }
        }
    }
}

dependencies {
    // Room writes the database's code for each target.
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
    add("kspJvm", libs.androidx.room.compiler)
}

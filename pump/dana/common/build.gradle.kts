plugins {
    id("kmp-android-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.metro)
    // HistoryEventStore is saved with the state of the Dana emulators, for the test that kills the app.
    id("kotlinx-serialization")
}

registerKeyStrings("dana")

compose.resources {
    packageOfResClass = "app.aaps.pump.dana.resources"
    publicResClass = false
}

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    android {
        namespace = "app.aaps.pump.dana"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":core:ui"))

                implementation(libs.kotlinx.datetime)
                // The history records. The entities, the DAO and the database class are common; each platform opens
                // its own file (Android: DanaHistoryBindings, iOS: DanaHistoryIosBindings).
                api(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)

                implementation(libs.jetbrains.compose.runtime)
                implementation(libs.jetbrains.compose.foundation)
                implementation(libs.jetbrains.compose.ui)
                implementation(libs.jetbrains.compose.material3)
                implementation(libs.jetbrains.compose.material.icons.extended)
                implementation(libs.jetbrains.compose.ui.tooling.preview)
                implementation(libs.jetbrains.lifecycle.viewmodel.compose)
                implementation(libs.jetbrains.lifecycle.runtime.compose)
                // The pump pictures of the overview (src/commonMain/composeResources).
                implementation(libs.jetbrains.compose.components.resources)
            }
        }

        androidMain {
            dependencies {
                implementation(libs.jetbrains.compose.ui.tooling)
            }
        }

        // The history database is opened with the bundled SQLite, as the AAPS database is (DanaHistoryIosBindings).
        iosMain {
            dependencies {
                implementation(libs.androidx.sqlite.bundled)
            }
        }

        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        // The history database opened on the simulator, with no pump.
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
                // A profile made from JSON
                implementation(project(":core:objects"))
                implementation(kotlin("test"))
                implementation(libs.org.junit.jupiter)
                implementation(libs.org.junit.jupiter.api)
                implementation(libs.org.mockito.junit.jupiter)
                implementation(libs.org.mockito.kotlin)
                implementation(libs.joda.time)
                implementation(libs.com.google.truth)
                implementation(libs.org.skyscreamer.jsonassert)
                implementation(libs.kotlinx.coroutines.test)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

dependencies {
    // Room writes the database's constructor for each target the class is compiled for. A target without the
    // processor still compiles, and fails only when the database is first opened (see database/impl).
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
    add("kspJvm", libs.androidx.room.compiler)
}

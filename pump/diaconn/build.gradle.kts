plugins {
    id("kmp-android-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    // Metro builds this module's classes into the graph.
    alias(libs.plugins.metro)
}

registerKeyStrings("diaconn")

ksp {
    arg("room.incremental", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

// The Diaconn G8 driver. Its code moves from androidMain to commonMain step by step.
kotlin {
    android {
        namespace = "app.aaps.pump.diaconn"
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
                implementation(project(":core:objects"))
                implementation(project(":core:utils"))
                implementation(project(":core:ui"))
                implementation(libs.jetbrains.compose.ui.tooling.preview)
                // The in-tree emulator, picked by the `emulate_diaconn` option (DiaconnTransportBindings).
                implementation(project(":pump:diaconn:emulator"))
                // The pump history. The entity, the DAO and the database class are common; each platform opens its own
                // file (Android: DiaconnHistoryBindings, iOS: DiaconnHistoryIosBindings).
                api(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)
                // The Diaconn cloud (DiaconnHttpCloud): Ktor, and the JSON it sends and reads. Each platform adds its
                // HTTP engine below.
                implementation(libs.io.ktor.client.core)
                implementation(project.dependencies.platform(libs.kotlinx.serialization.bom))
                implementation(libs.kotlinx.serialization.json)
            }
        }
        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(project(":shared:tests"))
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
                // The fake Diaconn cloud of DiaconnHttpCloudTest.
                implementation(libs.io.ktor.client.mock)
            }
        }
        androidMain {
            dependencies {
                implementation(libs.io.ktor.client.okhttp)
            }
        }
        jvmMain {
            dependencies {
                implementation(libs.io.ktor.client.okhttp)
            }
        }
        iosMain {
            dependencies {
                implementation(libs.io.ktor.client.darwin)
                // The history database is opened with the bundled SQLite, as the AAPS database is
                // (DiaconnHistoryIosBindings).
                implementation(libs.androidx.sqlite.bundled)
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

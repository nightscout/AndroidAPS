plugins {
    id("kmp-android-library")
    // The emulated pump is saved for a test that kills the app.
    id("kotlinx-serialization")
}

// The emulated Equil: the protocol answered as a real pump does, and its radio on the Bluetooth v2
// EmulatedBleCentral. On every platform, so the driver can be run without a pump on iOS too.
kotlin {
    android {
        namespace = "app.aaps.pump.equil.emulator"
        // Makes the androidHostTest compilation.
        withHostTest { }
    }
    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:interfaces"))
                implementation(project(":pump:equil:protocol"))
                implementation(libs.kotlinx.datetime)
            }
        }
        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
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
                implementation(libs.com.google.truth)
                implementation(libs.kotlinx.coroutines.test)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

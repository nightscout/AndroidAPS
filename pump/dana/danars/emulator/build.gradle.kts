plugins {
    id("kmp-android-library")
    // The emulated pump is saved for a test that kills the app.
    id("kotlinx-serialization")
}

// The emulated Dana RS and Dana-i: the protocol answered as a real pump does, and its radio on the Bluetooth v2
// EmulatedBleCentral. On every platform, so the driver can be run without a pump on iOS too.
kotlin {
    android {
        namespace = "app.aaps.pump.danars.emulator"
        // Creates the androidHostTest compilation.
        withHostTest { }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":pump:dana:common"))
            }
        }
        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        // Hand written rather than taken from test-module-dependencies, which applies com.android.library and so
        // cannot be used here.
        getByName("androidHostTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.org.junit.jupiter)
                implementation(libs.org.junit.jupiter.api)
                implementation(libs.com.google.truth)
                implementation(libs.kotlinx.coroutines.test)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

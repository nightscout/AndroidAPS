plugins {
    id("kmp-android-library")
    // The emulated patch is saved for a test that kills the app.
    id("kotlinx-serialization")
}

// The emulated Medtrum patch: the protocol answered as a real patch does, and its radio on the Bluetooth v2
// EmulatedBleCentral. On every platform, so the driver can be run without a patch on iOS too.
kotlin {
    android {
        namespace = "app.aaps.pump.medtrum.emulator"
        // Makes the androidHostTest compilation.
        withHostTest { }
    }
    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:interfaces"))
                implementation(project(":pump:medtrum:protocol"))
            }
        }
        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

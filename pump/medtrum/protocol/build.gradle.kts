plugins {
    id("kmp-android-library")
}

// The Medtrum wire protocol: packet framing, CRC, the login key and the codes of the patch. No Android and no driver
// internals, so the driver and the emulator both use it, and neither depends on the other.
kotlin {
    android {
        namespace = "app.aaps.pump.medtrum.protocol"
        // Makes the androidHostTest compilation.
        withHostTest { }
    }
    sourceSets {
        commonMain {
            dependencies {
                // The random session token.
                implementation(project(":core:utils"))
            }
        }
        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator.
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

plugins {
    id("kmp-android-library")
    // The emulated pod is saved, so it is the same after an app start.
    id("kotlinx-serialization")
}

// The emulated Omnipod pod (Dash and Omnipod 5): the pod side of the protocol, and its radio on the Bluetooth v2
// EmulatedBleCentral. Its code moves from androidMain to commonMain step by step.
kotlin {
    android {
        namespace = "app.aaps.pump.omnipod.emulator"
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:interfaces"))
                implementation(project(":core:utils"))
                // The wire format: packets, messages, the pairing and session maths. The emulator is the pod side of
                // the same code.
                implementation(project(":pump:omnipod:common"))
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

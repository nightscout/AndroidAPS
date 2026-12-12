plugins {
    id("kmp-android-library")
}

// The emulated Equil: the protocol answered as a real pump does, and its radio on the Bluetooth v2
// EmulatedBleCentral. The code is in androidMain until it moves to commonMain.
kotlin {
    android {
        namespace = "app.aaps.pump.equil.emulator"
        // Makes the androidHostTest compilation.
        withHostTest { }
    }
    sourceSets {
        androidMain {
            dependencies {
                implementation(project(":core:interfaces"))
                implementation(project(":pump:equil:protocol"))
                implementation(libs.kotlinx.datetime)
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

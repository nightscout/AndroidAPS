plugins {
    id("kmp-android-library")
}

// The Equil wire protocol: packet framing, the 0.00625 U/step encoding, CRC and AES pairing crypto.
// No Android and no driver internals, so both the real driver and the emulator use it, and neither depends on the
// other. The code is in androidMain until it moves to commonMain.
kotlin {
    android {
        namespace = "app.aaps.pump.equil.protocol"
        // Makes the androidHostTest compilation.
        withHostTest { }
    }
    sourceSets {
        // Written by hand: test-module-dependencies applies com.android.library, so this module cannot use it.
        getByName("androidHostTest") {
            dependencies {
                implementation(project(":core:interfaces"))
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

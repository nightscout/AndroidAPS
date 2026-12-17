plugins {
    id("kmp-test-defaults")
    kotlin("multiplatform")
    // NOT com.android.library. AGP 9 refuses that plugin together with the multiplatform plugin.
    // Same reason as :plugins:source:dexcomg7:driver.
    alias(libs.plugins.android.kmp.library)
    // The emulated sensors are saved, so they are the same after an app restart.
    id("kotlinx-serialization")
}

// The emulated Dexcom G7 sensors. A module of its own and not a package of the driver, because the watch app uses the
// driver too and must not get the emulator.
kotlin {
    android {
        namespace = "app.aaps.plugins.dexcomg7.emulator"
        compileSdk { version = release(Versions.compileSdk) { minorApiLevel = Versions.compileSdkMinor } }
        minSdk = Versions.minSdk
        withHostTest {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
        }
        compilerOptions { jvmTarget.set(Versions.jvmTarget) }
        // Restated from android-module-dependencies, which a multiplatform module cannot apply.
        lint {
            checkReleaseBuilds = false
            disable += "MissingTranslation"
            disable += "ExtraTranslation"
        }
    }

    // Android is the only target, as of the driver. The code is in commonMain and has no Android types.

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:interfaces"))
                implementation(project(":plugins:source:dexcomg7:driver"))
                // The sensor's side of the login.
                implementation(project(":plugins:source:dexcomg7:libkeks"))
            }
        }

        // Hand written: test-module-dependencies applies com.android.library, so this module cannot use it.
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.org.junit.jupiter)
                implementation(libs.org.junit.jupiter.api)
                implementation(libs.com.google.truth)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

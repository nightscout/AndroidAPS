plugins {
    id("kmp-android-library")
    id("kotlinx-serialization")
}

// Emulated Dexcom G7 sensors behind the shared Bluetooth layer. Not a part of the driver, so the watch app does not get them.
kotlin {
    android {
        namespace = "app.aaps.plugins.dexcomg7.emulator"
        withHostTest { isReturnDefaultValues = true; isIncludeAndroidResources = true }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:interfaces"))
            implementation(project(":plugins:source:dexcomg7:driver"))
            implementation(project(":plugins:source:dexcomg7:libkeks"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.org.junit.jupiter)
            implementation(libs.org.junit.jupiter.api)
            implementation(libs.com.google.truth)
            runtimeOnly(libs.org.junit.platform.launcher)
        }
    }
}

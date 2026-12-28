plugins {
    id("kmp-android-library")
    id("kotlinx-serialization")
    alias(libs.plugins.metro)
}

registerKeyStrings("pumpCommon")

// The code that the older pump drivers (Medtronic, Omnipod Eros) share, and the history groups of the pump history
// screens. Only the history groups are in commonMain: the rest is Android code, because the plugin base binds an
// Android service.
kotlin {
    android {
        namespace = "app.aaps.pump.common"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:keys"))
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:utils"))
                implementation(project(":core:ui"))
            }
        }

        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }

        androidMain {
            dependencies {
                implementation(libs.com.google.code.gson)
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
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

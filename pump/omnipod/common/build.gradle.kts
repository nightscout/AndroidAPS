plugins {
    id("kmp-android-library")
    id("kotlinx-serialization")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.metro)
}

registerKeyStrings("omnipodCommon")

compose.resources {
    packageOfResClass = "app.aaps.pump.omnipod.common.resources"
    publicResClass = false
}

// The code that Omnipod Dash and Omnipod 5 share, and that Eros uses in part. It moves from androidMain to commonMain
// step by step.
kotlin {
    android {
        namespace = "app.aaps.pump.omnipod.common"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":core:ui"))
                implementation(project(":core:utils"))
                implementation(project(":pump:common"))

                implementation(libs.jetbrains.compose.ui.tooling.preview)
                // The pod picture, one copy for every platform (src/commonMain/composeResources).
                implementation(libs.jetbrains.compose.components.resources)
            }
        }

        androidMain {
            dependencies {
                implementation(libs.jetbrains.compose.ui.tooling)
            }
        }

        // The tests that run on every platform: on the JVM (jvmTest) and on the iOS simulator (ios-ci).
        // The tests that run on the iOS simulator (ios-ci).
        iosTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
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
                implementation(libs.joda.time)
                implementation(libs.com.google.truth)
                implementation(libs.org.skyscreamer.jsonassert)
                implementation(libs.kotlinx.coroutines.test)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

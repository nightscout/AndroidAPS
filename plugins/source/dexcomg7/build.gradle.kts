plugins {
    id("kmp-android-library")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.metro)
}

registerKeyStrings("dexcomG7")

compose.resources {
    packageOfResClass = "app.aaps.plugins.dexcomg7.resources"
    publicResClass = false
}

// The Dexcom G7 / ONE+ source: the AAPS plugin with its screens, settings and alerts. :plugins:source does not depend
// on it; it depends on :plugins:source for the shared BG source base and the readings screen. The Bluetooth driver
// is a module of its own (:driver), because the watch app uses it too. Its code is in commonMain; androidMain and iosMain
// have the host, the camera and the registration of their platform. The desktop has no sensor: it builds, but it
// registers nothing.
kotlin {
    android {
        namespace = "app.aaps.plugins.dexcomg7"
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true; isReturnDefaultValues = true }
    }
    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:data"))
            implementation(project(":core:interfaces"))
            implementation(project(":core:keys"))
            implementation(project(":core:objects"))
            implementation(project(":core:ui"))
            implementation(project(":core:utils"))
            implementation(project(":plugins:source"))
            implementation(project(":plugins:source:dexcomg7:driver"))
            // Emulated sensors, switched on by an option file. Not part of the driver, so the watch app does not get them.
            implementation(project(":plugins:source:dexcomg7:emulator"))

            api(libs.jetbrains.compose.runtime)
            api(libs.jetbrains.compose.foundation)
            api(libs.jetbrains.compose.ui)
            api(libs.jetbrains.compose.material3)
            api(libs.jetbrains.lifecycle.viewmodel.compose)
            api(libs.jetbrains.lifecycle.runtime.compose)
            implementation(libs.jetbrains.compose.material.icons.extended)
            // The picture of the status screen (src/commonMain/composeResources)
            implementation(libs.jetbrains.compose.components.resources)
        }
        androidMain.dependencies {
            implementation(libs.androidx.appcompat)
            implementation(libs.jetbrains.compose.material3)
            implementation(libs.jetbrains.compose.runtime)
            implementation(libs.jetbrains.compose.ui.tooling.preview)
            implementation(libs.androidx.lifecycle.runtime.compose)

            // The camera that reads the applicator barcode on the start screen. The same CameraX and ZXing versions as
            // the client set-up QR scanner of :plugins:sync.
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            implementation(libs.com.google.zxing.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // Hand written: the test convention plugins apply com.android.library, which a multiplatform module cannot.
        getByName("androidHostTest").dependencies {
            implementation(project(":shared:tests"))
            implementation(kotlin("test"))
            implementation(libs.org.junit.jupiter)
            implementation(libs.org.junit.jupiter.api)
            implementation(libs.org.mockito.junit.jupiter)
            implementation(libs.org.mockito.kotlin)
            implementation(libs.com.google.truth)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.org.robolectric)
            // The real org.json: the platform stub answers null under isReturnDefaultValues
            implementation(libs.org.json.android)
            implementation(libs.jetbrains.compose.ui.test.junit4)
            implementation(libs.androidx.compose.ui.test.manifest)
            runtimeOnly(libs.org.junit.vintage.engine)
            runtimeOnly(libs.org.junit.platform.launcher)
        }
    }
}

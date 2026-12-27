import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    id("kmp-android-library")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.metro)
}

registerKeyStrings("libre2")

// The FreeStyle Libre 2 / 2 Plus driver in one module: the driver, its emulator, and the AAPS plugin with its screens.
// The code is in commonMain. androidMain has what it needs of the phone (NFC, files, the wake alarm) and the
// registration. No other platform registers it. `:app` links it only in the full and pumpcontrol flavours.
kotlin {
    android {
        namespace = "app.aaps.plugins.source.libre2"
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true; isReturnDefaultValues = true }
    }

    // Stated, because the dependsOn below switches the default hierarchy off, and iosMain with it.
    applyDefaultHierarchyTemplate()

    sourceSets {
        // The same on Android and the desktop: the log.
        val jvmSharedMain = create("jvmSharedMain") { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmSharedMain)
        jvmMain.get().dependsOn(jvmSharedMain)

        commonMain.dependencies {
            implementation(project(":core:data"))
            implementation(project(":core:interfaces"))
            implementation(project(":core:keys"))
            implementation(project(":core:objects"))
            implementation(project(":core:ui"))
            // The readings list that every BG source shows, as the Dexcom G7 and Eversense drivers
            implementation(project(":plugins:source"))

            api(libs.jetbrains.compose.runtime)
            api(libs.jetbrains.compose.foundation)
            api(libs.jetbrains.compose.ui)
            api(libs.jetbrains.compose.material3)
            api(libs.jetbrains.lifecycle.viewmodel.compose)
            api(libs.jetbrains.lifecycle.runtime.compose)
            implementation(libs.jetbrains.compose.material.icons.extended)
        }
        jvmSharedMain.dependencies {
            implementation(libs.org.slf4j.api)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.health.connect.client)
        }
        // Tests that run on every target, iOS too: kotlin.test and small fakes, no Truth, Mockito or JVM classes
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        // The golden files are on the class path of both
        val jvmSharedTest = create("jvmSharedTest") { dependsOn(commonTest.get()) }
        getByName("androidHostTest").dependsOn(jvmSharedTest)
        jvmTest.get().dependsOn(jvmSharedTest)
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
            implementation(libs.kotlinx.serialization.json)
            runtimeOnly(libs.org.junit.platform.launcher)
        }
    }
}

// An iOS test has no class path. The simulator gives a variable to the test without the first part of its name.
tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    environment("SIMCTL_CHILD_LIBRE2_GOLDEN_FILES", layout.projectDirectory.dir("src/commonTest/resources").asFile.path)
}

plugins {
    id("kmp-android-library")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.metro)
}

registerKeyStrings("sibionics")

kotlin {
    android {
        namespace = "app.aaps.plugins.source.sibionics"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    // P1 carries the ported JugglucoNG corpus: pure Kotlin, but it leans on java.io (Data
    // streams, RandomAccessFile), which the kmp-android-library targets only allow on the
    // JVM family. It lives in jvmSharedMain, shared by androidMain and jvmMain, exactly like
    // :implementation's JVM-only sources. The ios klibs stay empty: this source is android-only.
    applyDefaultHierarchyTemplate()

    sourceSets {
        val jvmSharedMain = create("jvmSharedMain") { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmSharedMain)
        jvmMain.get().dependsOn(jvmSharedMain)

        commonMain {
            dependencies {
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":core:objects"))
                implementation(project(":core:ui"))
                implementation(project(":core:utils"))
                implementation(libs.jetbrains.compose.runtime)
                implementation(libs.jetbrains.compose.material3)
                implementation(libs.jetbrains.compose.foundation)
            }
        }

        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }

        jvmTest {
            dependencies {
                implementation(kotlin("test"))
                // The ported JugglucoNG tests are JUnit4 (org.junit.Assert/Test) verbatim, so the
                // vintage engine bridges them onto the JUnit Platform this convention configures.
                implementation(libs.junit.junit)
                runtimeOnly(libs.org.junit.vintage.engine)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }

        // Hand written, as in :plugins:source: test-module-dependencies applies com.android.library
        // and cannot be used by a multiplatform module.
        androidMain {
            dependencies {
                implementation(libs.androidx.activity.compose)
                implementation(libs.com.google.zxing.core)
            }
        }

        getByName("androidHostTest") {
            dependencies {
                implementation(project(":shared:tests"))
                implementation(kotlin("test"))
                implementation(libs.org.junit.jupiter)
                implementation(libs.org.junit.jupiter.api)
                implementation(libs.org.mockito.junit.jupiter)
                implementation(libs.org.mockito.kotlin)
                implementation(libs.com.google.truth)
                implementation(libs.org.robolectric)
                implementation(libs.org.json.android)
                runtimeOnly(libs.org.junit.vintage.engine)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

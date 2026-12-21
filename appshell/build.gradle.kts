plugins {
    id("kmp-android-library")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.metro)
}

/**
 * Modules under `:plugins:` that are libraries, not feature plugins. They register nothing into the
 * plugin map, so this shell does not need them: the plugin that uses one depends on it directly.
 * They are also left out because they have no Apple targets, and listing one in commonMain would make
 * every iOS build of this module fail at dependency resolution.
 */
val PLUGIN_LIBRARIES = setOf(
    // KEKS authentication for Dexcom ONE+ / G7 (Android and JVM only).
    ":plugins:source:dexcomg7:libkeks",
    // The Dexcom ONE+ / G7 BLE driver (Android only). The plugin itself is in :plugins:source:dexcomg7.
    ":plugins:source:dexcomg7:driver",
    // Its emulated sensors (Android only, as the driver).
    ":plugins:source:dexcomg7:emulator",
)

/**
 * The shared part of every app: navigation, the composable root and the start sequence.
 *
 * `:app` cannot be multiplatform - it is `com.android.application`, and it owns the product flavours
 * and the Android entry points. So the part of it that is the same on every platform lives here
 * instead. Android, iOS and the desktop all build on it.
 *
 * The plugin dependencies moved here from `:app` rather than being copied: they are `api`, so `:app`
 * still sees them for its DI graph. That keeps the number of edges in the build graph the same bar
 * one, which matters because every plugin is on this list.
 *
 * `:implementation` is here for `AppStartSequence`, which runs its migrations and its schedulers. The
 * plugins already depend on it, so this adds no new step to the build order.
 */
kotlin {
    android {
        namespace = "app.aaps.appshell"
        androidResources { enable = true }
        withHostTest {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                api(project(":core:data"))
                api(project(":core:interfaces"))
                api(project(":core:keys"))
                api(project(":core:objects"))
                api(project(":core:ui"))
                api(project(":ui"))
                implementation(project(":implementation"))

                // Feature plugins self-register into the plugin map. This list moved here from `:app`
                // with the navigation graph that routes to them; `api` so `:app` still builds its
                // graph against them. Adding or removing a plugin stays an edit in settings.gradle.
                // Exception: :plugins:source:libre2 reads the sensor itself, so `:app` links it only in the
                // full and pumpcontrol flavours. A plugin listed here is in every flavour.
                val flavourPlugins = setOf(":plugins:source:libre2")
                rootProject.subprojects
                    .filter { it.path.startsWith(":plugins:") && it.path !in flavourPlugins && it.buildFile.exists() && it.path !in PLUGIN_LIBRARIES }
                    .forEach { api(project(it.path)) }

                api(libs.jetbrains.compose.runtime)
                api(libs.jetbrains.compose.foundation)
                api(libs.jetbrains.compose.ui)
                api(libs.jetbrains.compose.material3)
                api(libs.jetbrains.compose.material.icons.extended)
                // The JetBrains republishes, not the plain androidx ones: same package names, with
                // Apple targets. Same choice as :core:ui and :ui.
                api(libs.jetbrains.androidx.compose.navigation)
                api(libs.jetbrains.lifecycle.runtime.compose)
            }
        }

        androidMain {
            dependencies {
                implementation(libs.androidx.activity.compose)
            }
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.org.junit.jupiter)
                implementation(libs.org.junit.jupiter.api)
                implementation(libs.org.mockito.junit.jupiter)
                implementation(libs.org.mockito.kotlin)
                implementation(libs.com.google.truth)
                implementation(libs.kotlinx.coroutines.test)
                // Compose UI tests on the JVM via Robolectric. Declared here rather than through
                // `compose-test-module-dependencies`, because that convention plugin applies
                // com.android.library, which AGP 9 refuses next to the multiplatform plugin.
                // createComposeRule() is a JUnit4 rule, so the vintage engine bridges these onto the
                // JUnit Platform beside the Jupiter tests.
                implementation(libs.jetbrains.compose.ui.test.junit4)
                implementation(libs.org.robolectric)
                // Supplies the manifest holding the activity createComposeRule() launches.
                implementation(libs.androidx.compose.ui.test.manifest)
                runtimeOnly(libs.org.junit.vintage.engine)
                runtimeOnly(libs.org.junit.platform.launcher)
            }
        }
    }
}

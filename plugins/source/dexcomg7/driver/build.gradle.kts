plugins {
    id("kmp-android-library")
}

// The Dexcom ONE+ / G7 Bluetooth driver. A module of its own, because the watch app uses it too.
kotlin {
    android {
        namespace = "app.aaps.plugins.dexcomg7.driver"
        withHostTest { isReturnDefaultValues = true; isIncludeAndroidResources = true }
    }

    // Stated, because the dependsOn below switches the default hierarchy off, and iosMain with it.
    applyDefaultHierarchyTemplate()

    sourceSets {
        // The same on Android and the desktop: the executor, the sleep, the log and unzip.
        val jvmSharedMain = create("jvmSharedMain") { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmSharedMain)
        jvmMain.get().dependsOn(jvmSharedMain)

        commonMain.dependencies {
            implementation(project(":core:interfaces"))
            implementation(project(":plugins:source:dexcomg7:libkeks"))
        }
        jvmSharedMain.dependencies {
            implementation(libs.org.slf4j.api)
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

plugins {
    id("kmp-android-library")
}

// KEKS J-PAKE / certificate authentication for Dexcom ONE+ / G7, translated to Kotlin from xDrip. See NOTICE.
// It has no project dependencies on purpose.
kotlin {
    android {
        namespace = "jamorham.libkeks"
        withHostTest { isReturnDefaultValues = true }
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

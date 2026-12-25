plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.metro)
    id("android-module-dependencies")
    id("test-module-dependencies")
    id("jacoco-module-dependencies")
}

android {
    namespace = "app.aaps.plugins.source.libre2"
    ndkVersion = "27.1.12297006"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // What the C++ decoding gives, and the reader that compares a decoding with it (src/golden/README.md)
    sourceSets.getByName("androidTest") {
        kotlin.directories.add("src/golden/kotlin")
        assets.directories.add("src/golden/resources")
    }
    sourceSets.getByName("test") {
        kotlin.directories.add("src/golden/kotlin")
        resources.directories.add("src/golden/resources")
    }
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:interfaces"))
    implementation(project(":core:keys"))
    implementation(project(":core:objects"))
    implementation(project(":core:ui"))
    // The readings list that every BG source shows, as the Dexcom G7 and Eversense drivers
    implementation(project(":plugins:source"))

    implementation(libs.org.slf4j.api)
    implementation(libs.jetbrains.compose.ui.tooling.preview)
    debugImplementation(libs.jetbrains.compose.ui.tooling)

    testImplementation(project(":shared:tests"))
}

package app.aaps

import java.io.File

/** The folders that hold the modules of the pump and CGM drivers. */
private val DRIVER_FOLDERS = listOf("pump", "plugins/source")

internal fun repoRoot(): File {
    var dir: File? = File(System.getProperty("user.dir")!!)
    while (dir != null && !File(dir, "settings.gradle").exists() && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
    return checkNotNull(dir) { "Could not find the repository root above ${System.getProperty("user.dir")}" }
}

/** The folder of the module that defines [type], from the root of the repository: `pump/equil`. */
internal fun moduleOf(type: Class<*>): String {
    // The compiled classes of a module are in its build folder, so their place names the module.
    val root = repoRoot()
    val classes = File(type.protectionDomain.codeSource.location.toURI())
    val module = classes.relativeToOrNull(root)?.invariantSeparatorsPath.orEmpty().substringBefore("/build/", missingDelimiterValue = "")
    check(module.isNotEmpty() && File(root, module).isDirectory) { "Cannot tell the module of ${type.name}, its classes are in $classes" }
    return module
}

/**
 * The record [name] for what [type] defines: in the module of its driver, or the one of `:app` for every other module.
 * So a new driver brings its record with it and changes nothing in `:app`.
 */
internal fun recordOf(type: Class<*>, name: String): File {
    val module = moduleOf(type)
    return if (DRIVER_FOLDERS.any { module == it || module.startsWith("$it/") }) File(repoRoot(), "$module/$name") else appRecord(name)
}

/** The record [name] for everything that belongs to no driver. */
internal fun appRecord(name: String): File = File(repoRoot(), "app/src/testFull/resources/$name")

/** The records [name] of all drivers, also of one that is not in this build. */
internal fun driverRecords(name: String): List<File> = DRIVER_FOLDERS.flatMap { folder ->
    File(repoRoot(), folder).walkTopDown()
        .onEnter { it.name != "build" && it.name != "src" }
        .filter { it.name == name }
}

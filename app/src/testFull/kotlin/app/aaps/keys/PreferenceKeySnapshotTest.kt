package app.aaps.keys

import app.aaps.core.keys.interfaces.ComposedKey
import app.aaps.core.keys.interfaces.NonPreferenceKey
import app.aaps.di.metro.AppRootGraph
import app.aaps.shared.tests.aapsClassesOnClasspath
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import java.io.File

/**
 * A checked-in record of every preference key and whether it leaves the phone.
 *
 * ## Why this exists
 *
 * `exportable` decides whether a key is written into a settings export - and therefore whether
 * another phone's copy of it can arrive in an import. It is DEFAULTED to `true` on
 * [NonPreferenceKey], which is right about 91% of the time (25 of roughly 287 entries opt out), so
 * the default is kept rather than making 287 entries declare it by hand.
 *
 * That decision is only safe with this file. The three pump-runtime keys in `StringNonKey` were
 * exportable for a long time with nobody typing it: they sat in that enum beside fourteen neighbours
 * that carried the `exportable = false` they were missing, and nothing ever showed the difference.
 * A default is not the problem; an INVISIBLE default is. So the classification is written down here,
 * a new key lands in a reviewable diff, and flipping one cannot pass CI in silence.
 *
 * ## Where the record is
 *
 * The keys of a pump or CGM driver are in `prefs-schema.txt` in the folder of its module, so a new driver
 * changes nothing in `:app`. All other keys are in `app/src/testFull/resources/prefs-schema.txt`. There is
 * still one test for all of them, because only `:app` sees every key.
 *
 * ## How it works, and what to do when it fails
 *
 * Like Room's exported schema. A local run **rewrites** the files that differ and fails, so the change
 * shows up in `git status` and gets committed with the key that caused it. CI only compares. If this test
 * fails on your machine: read the diff, satisfy yourself the change is what you meant - especially
 * any line whose `exportable` flipped to `true` - then commit the files.
 *
 * A driver that leaves the build leaves its file behind. The test names that file and does not delete it.
 *
 * ## What it deliberately does NOT do yet
 *
 * 3.3 asks for migration-step cross-checks and tombstones. Those belong with 4.2 steps 2 and 4, and they
 * need `kind`, which does not exist. This is the part that unblocks step 2 on its own.
 *
 * When `kind` lands, add it as a third column. The mechanism is the same.
 */
class PreferenceKeySnapshotTest {

    /**
     * Compiled classes rather than the graph: reading the live registry would mean constructing every
     * plugin, and `PreferencesImpl` only learns a plugin's keys when that plugin is built. The scan
     * sees them all without Android.
     */
    private fun allKeys(): List<NonPreferenceKey> =
        aapsClassesOnClasspath(listOf(AppRootGraph::class.java))
            .filter { NonPreferenceKey::class.java.isAssignableFrom(it) && it.isEnum }
            .flatMap { it.enumConstants.orEmpty().toList() }
            .filterIsInstance<NonPreferenceKey>()

    /** `<stored key>|<kotlin type>|<exportable>`, sorted, one per line. */
    private fun render(keys: List<NonPreferenceKey>): String =
        keys.map { key ->
            // A composed key stores many values under one prefix, so record the format it composes
            // with - the prefix alone would not say which stored strings belong to it.
            val stored = if (key is ComposedKey) key.key + key.format else key.key
            val type = key::class.java.simpleName
            "$stored|$type|${key.exportable}"
        }.distinct().sorted().joinToString("\n")

    @Test
    fun `every preference key and its exportable flag is recorded`() {
        val keys = allKeys()
        check(keys.size > 200) { "Found only ${keys.size} keys - the classpath scan broke, and an empty scan would rewrite the snapshot to nothing" }

        val root = repoRoot()
        val rewritten = keys.groupBy { snapshotOf(it, root) }.filter { (snapshot, itsKeys) ->
            val rendered = render(itsKeys) + "\n"
            // Compared with the line endings normalised. Git checks this file out with CRLF on Windows
            // while the text built above always uses LF, so a byte comparison fails after every checkout,
            // rewrites the file, and fails again after the next one - committing the rewrite does not
            // help, because git re-normalises it on the way back out. Only the content is the record.
            val onDisk = snapshot.takeIf { it.exists() }?.readText()?.replace("\r\n", "\n")
            (onDisk != rendered).also { if (it) snapshot.writeText(rendered) }
        }.keys

        // Fail on purpose: a rewritten snapshot that passed would be committed by accident, or
        // not committed at all, and CI would then be comparing against a file nobody read.
        assertWithMessage("snapshots rewritten - read the diff and commit them").that(rewritten).isEmpty()
    }

    @Test
    fun `every driver snapshot belongs to a driver with settings`() {
        val root = repoRoot()
        val inUse = allKeys().map { snapshotOf(it, root) }.toSet()
        val left = DRIVER_FOLDERS.flatMap { folder ->
            File(root, folder).walkTopDown()
                .onEnter { it.name != "build" && it.name != "src" }
                .filter { it.name == SNAPSHOT_NAME && it !in inUse }
        }

        assertWithMessage("no module in the build has settings for these files - delete them").that(left).isEmpty()
    }

    /** The file that records [key]: in the module of its driver, or the one of `:app` for every other module. */
    private fun snapshotOf(key: NonPreferenceKey, root: File): File {
        // The compiled classes of a module are in its build folder, so their place names the module.
        val classes = File(key::class.java.protectionDomain.codeSource.location.toURI())
        val path = classes.relativeToOrNull(root)?.invariantSeparatorsPath.orEmpty()
        val module = path.substringBefore("/build/", missingDelimiterValue = "")
        check(module.isNotEmpty() && File(root, module).isDirectory) { "Cannot tell the module of ${key::class.java.name}.$key, its classes are in $classes" }

        return if (DRIVER_FOLDERS.any { module == it || module.startsWith("$it/") }) File(root, "$module/$SNAPSHOT_NAME")
        else File(root, "app/src/testFull/resources/$SNAPSHOT_NAME")
    }

    /**
     * The stored key is the only thing connecting a user's saved value to the code that reads it, so
     * two keys sharing one string means one of them reads the other's value.
     */
    @Test
    fun `no two keys share a stored key string`() {
        val duplicates = allKeys()
            .groupBy { if (it is ComposedKey) it.key + it.format else it.key }
            .filter { (_, sharing) -> sharing.map { it::class.java.name + "." + it }.distinct().size > 1 }
            .keys

        assertThat(duplicates).isEmpty()
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")!!)
        while (dir != null && !File(dir, "settings.gradle").exists() && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return checkNotNull(dir) { "Could not find the repository root above ${System.getProperty("user.dir")}" }
    }

    private companion object {

        const val SNAPSHOT_NAME = "prefs-schema.txt"

        /** The folders that hold the modules of the pump and CGM drivers. */
        val DRIVER_FOLDERS = listOf("pump", "plugins/source")
    }
}

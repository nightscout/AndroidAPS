package app.aaps.wear.watchfaces

import app.aaps.wear.complications.InsulinNowRenderer
import app.aaps.wear.complications.OverviewFace
import app.aaps.wear.complications.circle.GlucoseCircleComplication
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The Overview watchface template and the wear app have to agree, and nothing else compares them: the template
 * is XML written by a Python tool, and it names the wear app's classes and sizes as text.
 *
 * - A complication class that is renamed or moved leaves the slot empty on the watch.
 * - A slot of another size than the picture the wear app draws for it gives a scaled, soft picture.
 */
class OverviewFaceTemplateTest {

    private val wearDir by lazy { findWearDir() }
    private val template by lazy { parse(File(wearDir, "watchfacepush/src/overview/template/watchface.xml")) }
    private val manifest by lazy { parse(File(wearDir, "src/main/AndroidManifest.xml")) }

    @Test
    fun `every complication the face names is a service of the wear app`() {
        val services = elements(manifest, "service").map { it.getAttribute("android:name").let { name -> if (name.startsWith(".")) "app.aaps.wear$name" else name } }.toSet()
        val named = elements(template, "DefaultProviderPolicy").map { it.getAttribute("primaryProvider").substringAfter("/") }

        // A template that names no provider at all would pass the check below
        assertThat(named).isNotEmpty()
        named.forEach { assertThat(services).contains(it) }
    }

    @Test
    fun `the face is as wide as the wear app takes it to be`() {
        assertThat(template.documentElement.getAttribute("width").toFloat()).isEqualTo(OverviewFace.WIDTH)
    }

    @Test
    fun `the circle slot has the size of the circle picture`() {
        val slot = slot("GlucoseCircle")

        assertThat(slot.getAttribute("width").toFloat()).isEqualTo(GlucoseCircleComplication.SLOT_WIDTH)
        assertThat(slot.getAttribute("height").toFloat()).isEqualTo(GlucoseCircleComplication.SLOT_WIDTH)
    }

    @Test
    fun `the insulin now slot has the size of the insulin now picture`() {
        val slot = slot("InsulinNow")

        assertThat(slot.getAttribute("width").toFloat()).isEqualTo(InsulinNowRenderer.WIDTH)
        assertThat(slot.getAttribute("height").toFloat()).isEqualTo(InsulinNowRenderer.HEIGHT)
    }

    private fun slot(name: String): Element = elements(template, "ComplicationSlot").single { it.getAttribute("name") == name }

    private fun elements(document: Document, tag: String): List<Element> =
        document.getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }

    private fun parse(file: File): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

    /** Test working directories differ between Gradle and IDE runs, so walk up to find the module. */
    private fun findWearDir(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "src/main/AndroidManifest.xml").isFile && File(dir, "watchfacepush").isDirectory) return dir
            File(dir, "wear").takeIf { File(it, "src/main/AndroidManifest.xml").isFile }?.let { return it }
            dir = dir.parentFile
        }
        error("Cannot locate the wear module from ${File("").absolutePath}")
    }
}

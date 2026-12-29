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
    fun `the screen that a tap on the time opens is an exported activity of the wear app`() {
        // The face names the activity as text, and the face is another package than the wear app. An activity that
        // is renamed, moved or not exported any more leaves a tap on the time that does nothing.
        val target = elements(template, "Launch").single().getAttribute("target").substringAfter("/")
        val activity = elements(manifest, "activity").single { it.getAttribute("android:name").let { name -> if (name.startsWith(".")) "app.aaps.wear$name" else name } == target }

        assertThat(activity.getAttribute("android:exported")).isEqualTo("true")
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

    @Test
    fun `the always-on reading is written where the wear app draws the line through an old one`() {
        val readings = elements(slot("GlucoseCircleAmbient"), "PartText").mapNotNull { part ->
            val size = elements(part, "Font").single().getAttribute("size").toFloat()
            if (size == OverviewFace.AMBIENT_READING_SHORT_SIZE || size == OverviewFace.AMBIENT_READING_LONG_SIZE) part else null
        }

        // One PartText for the short reading and one for the long one
        assertThat(readings).hasSize(2)
        readings.forEach { part ->
            val middle = part.getAttribute("y").toFloat() + part.getAttribute("height").toFloat() / 2
            assertThat(middle).isWithin(1f).of(OverviewFace.AMBIENT_READING_MIDDLE_Y)
        }
        val shortRule = elements(slot("GlucoseCircleAmbient"), "Expression").single { it.getAttribute("name") == "shortReading" }.textContent
        assertThat(shortRule).contains("<= ${OverviewFace.AMBIENT_READING_SHORT_MAX_LENGTH}")
    }

    @Test
    fun `the target complication gives the side bars the form that draws a bar`() {
        // A side bar takes the first of its forms that the complication has. Without this form in the manifest the
        // target would be a text without the bar of the temp target's time.
        val service = elements(manifest, "service").single { it.getAttribute("android:name") == ".complications.TargetComplication" }
        val forms = elements(service, "meta-data").single { it.getAttribute("android:name").endsWith("SUPPORTED_TYPES") }.getAttribute("android:value").split(",")

        listOf("SideLeft", "SideRight").forEach { name ->
            assertThat(forms).contains(slot(name).getAttribute("supportedTypes").split(" ").first())
        }
    }

    @Test
    fun `the tap area of a side bar is a box beside the circle slot`() {
        // A side slot covers the whole face, so only its tap area keeps the taps on the BG circle and on the
        // running mode with their own slots. The box is as wide as the free room beside the circle, and no wider.
        val circle = slot("GlucoseCircle")
        val circleLeft = circle.getAttribute("x").toFloat()
        val circleRight = circleLeft + circle.getAttribute("width").toFloat()
        val left = elements(slot("SideLeft"), "BoundingRoundBox").single()
        val right = elements(slot("SideRight"), "BoundingRoundBox").single()
        val width = left.getAttribute("width").toFloat()

        assertThat(left.getAttribute("x").toFloat()).isEqualTo(0f)
        assertThat(width).isLessThan(circleLeft)
        // The same box on the other side
        assertThat(right.getAttribute("width").toFloat()).isEqualTo(width)
        assertThat(right.getAttribute("x").toFloat()).isGreaterThan(circleRight)
        assertThat(right.getAttribute("x").toFloat() + width).isEqualTo(OverviewFace.WIDTH)
        listOf("y", "height", "cornerRadius").forEach { assertThat(right.getAttribute(it)).isEqualTo(left.getAttribute(it)) }
    }

    @Test
    fun `the face writes the age of the reading in both modes`() {
        // The age is the title of the ambient complication, counted by the watch. The ring and the reading of
        // that slot are only for ambient mode, in a group that is hidden while awake. The age must not be in it:
        // the awake circle picture has no age of its own.
        val slot = slot("GlucoseCircleAmbient")
        assertThat(slot.hasAttribute("alpha")).isFalse()
        val ages = elements(slot, "PartText").filter { part -> elements(part, "Parameter").any { it.getAttribute("expression") == "[COMPLICATION.TITLE]" } }
        // One PartText for each font size: a long age, as "15 min. siden", has a smaller font to stay in the ring
        assertThat(ages).hasSize(3)
        val ambientOnly = elements(slot, "Group").single { it.getAttribute("alpha") == "0" }
        assertThat(elements(ambientOnly, "PartText")).containsNoneIn(ages)
        // The reading is in that group
        assertThat(elements(ambientOnly, "PartText")).hasSize(2)
    }

    @Test
    fun `a longer age of the reading has a smaller font`() {
        // The rules for the length are in a list of their own, inside the rule that asks for an age at all. The
        // face takes the first rule that is true, so the rule for the longest age must be first, and each rule
        // after it must be for a shorter age with a larger font. The usual size is the default of the list: a
        // Galaxy Watch5 showed no age when the usual size was one more rule in one list with "hasAge".
        val conditions = elements(slot("GlucoseCircleAmbient"), "Condition")
        val hasAge = conditions.single { condition -> expressionNames(condition).contains("hasAge") }
        val sizes = conditions.single { condition -> expressionNames(condition).let { names -> names.isNotEmpty() && names.all { it.startsWith("ageOver") } } }
        assertThat(elements(hasAge, "Condition")).contains(sizes)

        val rules = elements(sizes, "Expression").associate { it.getAttribute("name") to it.textContent }
        val steps = elements(sizes, "Compare").map { compare ->
            val longerThan = Regex("""textLength\(\[COMPLICATION\.TITLE]\) > (\d+)""").find(rules.getValue(compare.getAttribute("expression")))!!.groupValues[1].toInt()
            longerThan to elements(compare, "Font").single().getAttribute("size").toInt()
        }
        val usualSize = elements(elements(sizes, "Default").single(), "Font").single().getAttribute("size").toInt()

        assertThat(steps).isNotEmpty()
        assertThat(steps.map { it.first }).isInStrictOrder(reverseOrder<Int>())
        assertThat(steps.map { it.second } + usualSize).isInStrictOrder()
        // Every size is written at the same place
        assertThat(elements(sizes, "PartText").map { "${it.getAttribute("x")} ${it.getAttribute("y")} ${it.getAttribute("width")} ${it.getAttribute("height")}" }.distinct()).hasSize(1)
    }

    /** The names of the rules of this list only, not of a list inside it. */
    private fun expressionNames(condition: Element): List<String> =
        (0 until condition.childNodes.length).map { condition.childNodes.item(it) }.filterIsInstance<Element>()
            .filter { it.tagName == "Expressions" }
            .flatMap { elements(it, "Expression") }.map { it.getAttribute("name") }

    private fun slot(name: String): Element = elements(template, "ComplicationSlot").single { it.getAttribute("name") == name }

    private fun elements(document: Document, tag: String): List<Element> =
        document.getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }

    private fun elements(parent: Element, tag: String): List<Element> =
        parent.getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }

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

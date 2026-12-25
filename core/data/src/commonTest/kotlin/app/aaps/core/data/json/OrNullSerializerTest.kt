package app.aaps.core.data.json

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class OrNullSerializerTest {

    @Serializable
    private data class Part(val a: Int)

    private object PartOrNull : OrNullSerializer<Part>(Part.serializer())

    @Serializable
    private data class Whole(val name: String, @Serializable(with = PartOrNull::class) val part: Part? = null)

    @Test
    fun aPartThatCannotBeReadIsNullAndTheRestIsRead() {
        assertEquals(Whole("x", null), Json.decodeFromString(Whole.serializer(), """{"name":"x","part":{"a":"not a number"}}"""))
        assertEquals(Whole("x", null), Json.decodeFromString(Whole.serializer(), """{"name":"x","part":{}}"""))
    }

    @Test
    fun aGoodPartIsRead() {
        assertEquals(Whole("x", Part(1)), Json.decodeFromString(Whole.serializer(), """{"name":"x","part":{"a":1}}"""))
        assertEquals(Whole("x", null), Json.decodeFromString(Whole.serializer(), """{"name":"x","part":null}"""))
    }

    @Test
    fun aPartIsWrittenAsItIs() {
        assertEquals("""{"name":"x","part":{"a":1}}""", Json.encodeToString(Whole.serializer(), Whole("x", Part(1))))
    }

    @Test
    fun aWholeThatCannotBeReadStillFails() {
        val failed = runCatching { Json.decodeFromString(Whole.serializer(), """{"part":{"a":1}}""") }
        assertEquals(true, failed.isFailure)
    }
}

package app.aaps.core.nssdk.localmodel.clientcontrol

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

/**
 * A change of the running scene on the wire. The type names are the contract with the other phone: a master reads
 * them by name, so they must not change.
 */
class SceneChangeMessageTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a change keeps its fields and its name on the wire`() {
        val message: ClientControlMessage = ClientControlMessage.SceneChangePrepare(endsAt = 1_000L, profilePercentage = 70, targetMgdl = 150.0, smb = false)

        val text = json.encodeToString(ClientControlMessage.serializer(), message)

        assertThat(json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.content).isEqualTo("scene_change_prepare")
        assertThat(json.decodeFromString(ClientControlMessage.serializer(), text)).isEqualTo(message)
    }

    /** Only what changes is sent: the rest is null and stays as it is */
    @Test
    fun `a change of one part leaves the others null`() {
        val text = """{"type":"scene_change_prepare","smb":true}"""

        assertThat(json.decodeFromString(ClientControlMessage.serializer(), text)).isEqualTo(ClientControlMessage.SceneChangePrepare(smb = true))
    }

    @Test
    fun `the commit has its own name`() {
        val text = json.encodeToString(ClientControlMessage.serializer(), ClientControlMessage.SceneChangeCommit(bolusId = 88L))

        assertThat(json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.content).isEqualTo("scene_change_commit")
    }
}

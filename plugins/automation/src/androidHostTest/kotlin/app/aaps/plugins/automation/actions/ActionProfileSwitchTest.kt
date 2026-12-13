package app.aaps.plugins.automation.actions

import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.PS
import app.aaps.plugins.automation.AutomationStrings
import app.aaps.plugins.automation.elements.InputProfileName
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.skyscreamer.jsonassert.JSONAssert

private const val STRING_JSON = """{"data":{"profileToSwitchTo":"Test"},"type":"ActionProfileSwitch"}"""

class ActionProfileSwitchTest : ActionsTestBase() {

    private val iCfg = ICfg(insulinLabel = "Fake", insulinEndTime = 9 * 3600 * 1000, insulinPeakTime = 60 * 60 * 1000, concentration = 1.0)
    private lateinit var sut: ActionProfileSwitch

    @BeforeEach fun setUp() {
        // Automation keeps whatever insulin is in force; it never picks one from the catalogue.
        runBlocking { whenever(profileFunction.getRunningOrRequestedICfg()).thenReturn(iCfg) }

        sut = ActionProfileSwitch(aapsLogger, text, { pumpEnactResultProvider() }, profileRepository, profileFunction, dateUtil, triggerDeps, sceneApi)
    }

    @Test fun friendlyName() = runTest {
        assertThat(sut.friendlyName()).isEqualTo(AutomationStrings.profilename)
    }

    @Test fun shortDescriptionTest() = runTest {
        assertThat(sut.shortDescription()).isEqualTo("Change profile to ")
    }

    @Test fun doAction() = runTest {
        //Empty input
        whenever(profileFunction.getProfileName()).thenReturn("Test")
        sut.inputProfileName = InputProfileName("")
        assertThat(sut.doAction().success).isFalse()

        //Not initialized profileStore
        whenever(profileFunction.getProfile()).thenReturn(null)
        sut.inputProfileName = InputProfileName("someProfile")
        assertThat(sut.doAction().success).isFalse()

        //profile already set
        whenever(profileFunction.getProfile()).thenReturn(effectiveProfile)
        whenever(profileFunction.getProfileName()).thenReturn("Test")
        sut.inputProfileName = InputProfileName("Test")
        sut.doAction().let {
            assertThat(it.success).isTrue()
            assertThat(it.comment).isEqualTo("Already set")
        }

        // profile doesn't exists
        whenever(profileFunction.getProfileName()).thenReturn("Active")
        sut.inputProfileName = InputProfileName("Test")
        sut.doAction().let {
            assertThat(it.success).isFalse()
            assertThat(it.comment).isEqualTo("does not exist")
        }

        // do profile switch
        whenever(profileFunction.getProfileName()).thenReturn("Test")
        whenever(profileFunction.createProfileSwitch(anyOrNull(), anyString(), anyInt(), anyInt(), anyInt(), anyLong(), any(), any(), any(), any(), any())).thenReturn(mock<PS>())
        sut.inputProfileName = InputProfileName(TESTPROFILENAME)
        sut.doAction().let {
            assertThat(it.success).isTrue()
            assertThat(it.comment).isEqualTo("OK")
        }
        verify(profileFunction, times(1)).createProfileSwitch(anyOrNull(), anyString(), anyInt(), anyInt(), anyInt(), anyLong(), any(), any(), any(), any(), any())
    }

    /** A refused switch says why in the automation log, not "OK" next to a failure. */
    @Test fun aRefusedSwitchSaysWhy() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(effectiveProfile)
        whenever(profileFunction.getProfileName()).thenReturn("Active")
        // createProfileSwitch is not stubbed, so it refuses (null).
        whenever(profileFunction.profileSwitchRefusal(any(), eq(TESTPROFILENAME), eq(0), eq(100), eq(0), any())).thenReturn("The pump cannot take it")
        sut.inputProfileName = InputProfileName(TESTPROFILENAME)

        sut.doAction().let {
            assertThat(it.success).isFalse()
            assertThat(it.comment).isEqualTo("The pump cannot take it")
        }
    }

    @Test fun hasDialogTest() = runTest {
        assertThat(sut.hasDialog()).isTrue()
    }

    @Test fun toJSONTest() = runTest {
        sut.inputProfileName = InputProfileName("Test")
        JSONAssert.assertEquals(STRING_JSON, sut.toJSON(), true)
    }

    @Test fun fromJSONTest() = runTest {
        sut.fromJSON("""{"profileToSwitchTo":"Test"}""")
        assertThat(sut.inputProfileName.value).isEqualTo("Test")
    }
}

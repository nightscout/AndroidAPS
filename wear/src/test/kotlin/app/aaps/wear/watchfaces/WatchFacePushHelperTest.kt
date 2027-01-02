package app.aaps.wear.watchfaces

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.keys.PushedWatchfaceId
import app.aaps.wear.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Covers the safety contract of [WatchFacePushHelper] below Wear OS 6 (API 36): every CWF user on
 * an older watch runs [WatchFacePushHelper.syncOnStartup] on each app start, so on unsupported
 * devices the helper must be a complete no-op — never binding the Watch Face Push service, never
 * touching state, and above all never throwing.
 *
 * The one exception is the face selection: the phone's choice is stored on every watch, so a watch
 * that gets Wear OS 6 later installs the chosen face on its next start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class WatchFacePushHelperTest {

    private val sp: SP = mock()
    private val rxBus: RxBus = mock()
    private val aapsLogger: AAPSLogger = AAPSLoggerTest()

    private fun sut(): WatchFacePushHelper =
        WatchFacePushHelper(RuntimeEnvironment.getApplication(), sp, rxBus, aapsLogger)

    @Test
    fun `below API 36 the feature reports unsupported`() {
        assertThat(sut().isSupported()).isFalse()
    }

    @Test
    fun `below API 36 the install state is not installed and SP is untouched`() = runTest {
        assertThat(sut().isFaceInstalled()).isFalse()
        verifyNoInteractions(sp)
    }

    @Test
    fun `below API 36 install does nothing and reports failure`() = runTest {
        assertThat(sut().installOrUpdate(activate = true)).isFalse()
        verifyNoInteractions(sp)
    }

    @Test
    fun `below API 36 the face is never reported active`() = runTest {
        assertThat(sut().isFaceActive()).isFalse()
    }

    @Test
    fun `below API 36 the startup sync completes quietly`() = runTest {
        sut().syncOnStartup()
        verifyNoInteractions(sp)
    }

    @Test
    fun `below API 36 the watch still tells the phone that Watch Face Push is missing`() = runTest {
        // Without this the phone would show the face choice to a watch that cannot act on it
        sut().syncOnStartup()
        verify(rxBus).send(EventWearToMobile(EventData.WatchFacePushStatus(supported = false)))
    }

    /** An SP that hands back the default it is asked for, like the real one */
    private fun spWithDefaults(): SP = spWith()

    /** An SP that holds [stored] and hands back the default it is asked for when a key is not there */
    private fun spWith(vararg stored: Pair<String, String>): SP = mock<SP>().also {
        val values = stored.toMap()
        whenever(it.getString(any<String>(), any())).thenAnswer { call -> values[call.arguments[0]] ?: call.arguments[1] }
    }

    /** A watch that pushed a face before: the token of that face is stored */
    private fun spOfWatchWithFace(vararg stored: Pair<String, String>): SP = spWith(SYNCED_FACE to "token-of-the-pushed-face", *stored)

    private fun sut(sp: SP): WatchFacePushHelper =
        WatchFacePushHelper(RuntimeEnvironment.getApplication(), sp, rxBus, aapsLogger)

    @Test
    fun `a new watch has the Overview watchface until the phone chooses`() {
        assertThat(sut(spWithDefaults()).selectedFace).isEqualTo(PushedFace.OVERVIEW)
    }

    @Test
    fun `a watch that pushed a face before and holds no choice has the Custom watchface`() {
        // The Custom watchface was the default, and a choice was stored only when it was another face
        assertThat(sut(spOfWatchWithFace()).selectedFace).isEqualTo(PushedFace.CWF)
    }

    @Test
    fun `a stored choice wins on a new watch and on a watch that pushed a face before`() {
        assertThat(sut(spWith(SELECTED_FACE to PushedWatchfaceId.WFS)).selectedFace).isEqualTo(PushedFace.WFS)
        assertThat(sut(spOfWatchWithFace(SELECTED_FACE to PushedWatchfaceId.OVERVIEW)).selectedFace).isEqualTo(PushedFace.OVERVIEW)
    }

    @Test
    fun `the phone is told every face this wear app has`() {
        assertThat(PushedFace.ids).containsExactlyElementsIn(PushedWatchfaceId.ALL)
    }

    @Test
    fun `an unknown face id falls back to the Custom watchface`() {
        assertThat(PushedFace.fromId("something-newer")).isEqualTo(PushedFace.CWF)
        assertThat(PushedFace.fromId(null)).isEqualTo(PushedFace.CWF)
    }

    @Test
    fun `selecting the other face is stored below API 36 too and reports the change`() {
        val sp = spWithDefaults()
        assertThat(sut(sp).selectFace(PushedWatchfaceId.WFS)).isTrue()
        verify(sp).putString(any<String>(), eq(PushedWatchfaceId.WFS))
    }

    @Test
    fun `selecting the face already selected changes nothing`() {
        // A new watch and the default of the phone: no second install when the phone answers late
        val newWatch = spWithDefaults()
        assertThat(sut(newWatch).selectFace(PushedWatchfaceId.OVERVIEW)).isFalse()
        verify(newWatch, never()).putString(any<String>(), any())

        val watchWithFace = spOfWatchWithFace()
        assertThat(sut(watchWithFace).selectFace(PushedWatchfaceId.CWF)).isFalse()
        verify(watchWithFace, never()).putString(any<String>(), any())
    }

    @Test
    fun `the Custom watchface from the phone is a change on a new watch`() {
        val sp = spWithDefaults()
        assertThat(sut(sp).selectFace(PushedWatchfaceId.CWF)).isTrue()
        verify(sp).putString(SELECTED_FACE, PushedWatchfaceId.CWF)
    }

    @Test
    fun `the Overview watchface from the phone is a change on a watch that holds the Custom watchface`() {
        val sp = spOfWatchWithFace()
        assertThat(sut(sp).selectFace(PushedWatchfaceId.OVERVIEW)).isTrue()
        verify(sp).putString(SELECTED_FACE, PushedWatchfaceId.OVERVIEW)
    }

    // The first push makes a new watch a watch with a face. Without the stored choice its face would then
    // read as the Custom watchface, and the next start would replace the Overview watchface.
    @Test
    fun `an install stores the Overview watchface as the choice of a new watch`() {
        val sp = spWithDefaults()
        sut(sp).keepFaceBeforeChoice()
        verify(sp).putString(SELECTED_FACE, PushedWatchfaceId.OVERVIEW)
    }

    @Test
    fun `an install stores the Custom watchface as the choice of a watch that pushed a face before`() {
        val sp = spOfWatchWithFace()
        sut(sp).keepFaceBeforeChoice()
        verify(sp).putString(SELECTED_FACE, PushedWatchfaceId.CWF)
    }

    @Test
    fun `an install does not replace a stored choice`() {
        val sp = spOfWatchWithFace(SELECTED_FACE to PushedWatchfaceId.WFS)
        sut(sp).keepFaceBeforeChoice()
        verify(sp, never()).putString(any<String>(), any())
    }

    // The Overview watchface and the Complications watchface read no setting of the Custom watchface
    @Test
    fun `with Watch Face Push the settings menu has the Custom watchface row only for the Custom watchface`() {
        assertThat(customFaceSettingsInMenu(pushSupported = true, selected = PushedFace.CWF)).isTrue()
        assertThat(customFaceSettingsInMenu(pushSupported = true, selected = PushedFace.OVERVIEW)).isFalse()
        assertThat(customFaceSettingsInMenu(pushSupported = true, selected = PushedFace.WFS)).isFalse()
    }

    // Such a watch can run the code-based Custom watchface, whatever the phone has as its choice
    @Test
    fun `without Watch Face Push the settings menu has the Custom watchface row for each choice`() {
        PushedFace.entries.forEach { assertThat(customFaceSettingsInMenu(pushSupported = false, selected = it)).isTrue() }
    }

    @Test
    fun `below API 36 the row is there and the Custom watchface does not count as pushed`() {
        val helper = sut(spOfWatchWithFace(SELECTED_FACE to PushedWatchfaceId.OVERVIEW))
        assertThat(helper.offersCustomFaceSettings).isTrue()
        assertThat(sut(spOfWatchWithFace(SELECTED_FACE to PushedWatchfaceId.CWF)).customFaceIsPushed).isFalse()
    }

    private companion object {

        /** The names `WatchFacePushHelper` stores under: the choice, and the token of the face it pushed last */
        const val SELECTED_FACE = "wfpush_selected_face"
        const val SYNCED_FACE = "wfpush_synced_face"
    }
}

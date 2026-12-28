package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class BackgroundActionActivityTest {

    @Test
    fun `actions sent by tiles and the running mode picker are forwarded`() {
        listOf(
            EventData.ActionQuickWizardPreCheck("guid"),
            EventData.ActionTempTargetPreCheck(TempTargetCommand.PRESET_EATING),
            EventData.ActionScenePreCheck("id", "title"),
            EventData.ActionSceneStopPreCheck(triggerChain = true),
            EventData.ActionUserActionPreCheck("id", "title"),
            EventData.ActionProfileSwitchSendInitialData(1L),
            EventData.RunningModeSelected(1L, 0)
        ).forEach { assertThat(BackgroundActionActivity.isAllowed(it)).isTrue() }
    }

    @Test
    fun `actions that act without a confirmation on the phone are refused`() {
        listOf(
            EventData.ActionFillConfirmed(10.0),
            EventData.ActionBolusConfirmed(1L),
            EventData.CancelBolus(1L),
            EventData.DismissAlert(1L),
            EventData.MuteAlert(1L, 1440)
        ).forEach { assertThat(BackgroundActionActivity.isAllowed(it)).isFalse() }
    }
}

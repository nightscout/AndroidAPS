package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepRepetitionType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import kotlin.test.Test
import kotlin.test.assertContentEquals

class ProgramAlertsCommandTest {

    @Test fun testExpirationAlerts() {
        val configurations: MutableList<AlertConfiguration> = ArrayList()
        configurations.add(
            AlertConfiguration(
                AlertType.EXPIRATION,
                true,
                420.toShort(),
                false,
                AlertTrigger.TimerTrigger(4305.toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX3
            )
        )
        configurations.add(
            AlertConfiguration(
                AlertType.EXPIRATION_IMMINENT,
                true,
                0.toShort(),
                false,
                AlertTrigger.TimerTrigger(4725.toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX4
            )
        )

        val encoded = ProgramAlertsCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(3.toShort())
            .setMultiCommandFlag(true)
            .setNonce(1229869870)
            .setAlertConfigurations(configurations)
            .build()
            .encoded

        assertContentEquals("024200038C121910494E532E79A410D1050228001275060280F5".hexToByteArray(), encoded)
    }

    @Test fun testLowReservoirAlert() {
        val configurations: MutableList<AlertConfiguration> = ArrayList()
        configurations.add(
            AlertConfiguration(
                AlertType.LOW_RESERVOIR,
                true,
                0.toShort(),
                false,
                AlertTrigger.ReservoirVolumeTrigger(200.toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX
            )
        )

        val encoded = ProgramAlertsCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(8.toShort())
            .setNonce(1229869870)
            .setAlertConfigurations(configurations)
            .build()
            .encoded

        assertContentEquals("02420003200C190A494E532E4C0000C801020149".hexToByteArray(), encoded)
    }

    @Test fun testUserExpirationAlert() {
        val configurations: MutableList<AlertConfiguration> = ArrayList()
        configurations.add(
            AlertConfiguration(
                AlertType.USER_SET_EXPIRATION,
                true,
                0.toShort(),
                false,
                AlertTrigger.TimerTrigger(4079.toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.EVERY_MINUTE_AND_EVERY_15_MIN
            )
        )

        val encoded = ProgramAlertsCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(15.toShort())
            .setNonce(1229869870)
            .setAlertConfigurations(configurations)
            .build()
            .encoded

        assertContentEquals("024200033C0C190A494E532E38000FEF030203E2".hexToByteArray(), encoded)
    }

    @Test fun testLumpOfCoalAlert() {
        val configurations: MutableList<AlertConfiguration> = ArrayList()
        configurations.add(
            AlertConfiguration(
                AlertType.EXPIRATION,
                true,
                55.toShort(),
                false,
                AlertTrigger.TimerTrigger(5.toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX5
            )
        )

        val encoded = ProgramAlertsCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(10.toShort())
            .setMultiCommandFlag(false)
            .setNonce(1229869870)
            .setAlertConfigurations(configurations)
            .build()
            .encoded

        assertContentEquals("02420003280C190A494E532E7837000508020356".hexToByteArray(), encoded)
    }
}

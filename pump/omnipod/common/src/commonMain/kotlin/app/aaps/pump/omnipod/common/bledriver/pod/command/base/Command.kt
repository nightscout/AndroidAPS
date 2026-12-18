package app.aaps.pump.omnipod.common.bledriver.pod.command.base

import app.aaps.pump.omnipod.common.bledriver.pod.definition.Encodable

interface Command : Encodable {

    val commandType: CommandType
    val sequenceNumber: Short
}

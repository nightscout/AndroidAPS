package app.aaps.pump.tandem.common.driver.connector.response

import app.aaps.pump.common.driver.connector.commands.data.AdditionalResponseDataInterface

/** The malfunction of the pump: its [code] as the pump shows it (`12-0x2071`), or null when there is none. */
class MalfunctionStatusDto(val code: String?) : AdditionalResponseDataInterface {

    fun hasMalfunction(): Boolean = code != null
}

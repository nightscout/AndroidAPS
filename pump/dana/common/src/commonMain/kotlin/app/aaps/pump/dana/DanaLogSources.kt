package app.aaps.pump.dana

import app.aaps.core.data.ue.DriverLogSource

/** The names of the Dana pumps in the user log. */
object DanaLogSources {

    /** Any Dana pump: the screens that all of them share write it. */
    val Dana = DriverLogSource("Dana")
    val DanaR = DriverLogSource("DanaR")
    val DanaRC = DriverLogSource("DanaRC")
    val DanaRv2 = DriverLogSource("DanaRv2")
    val DanaRS = DriverLogSource("DanaRS")
    val DanaI = DriverLogSource("DanaI")
    val DanaI2 = DriverLogSource("DanaI2")
}

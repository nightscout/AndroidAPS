package app.aaps.core.interfaces.source

interface NSClientSource {

    fun isEnabled(): Boolean

    /**
     * On a client: takes what the BG source of the master tells about its sensors, and shows it as its own
     * [BgSource.sensorState]. Nightscout carries only the readings, so without it a client shows no reason when none come.
     */
    fun showMasterSensorState(state: CgmSensorState)
}

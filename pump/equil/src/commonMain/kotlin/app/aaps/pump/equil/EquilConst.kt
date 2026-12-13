package app.aaps.pump.equil

object EquilConst {

    const val EQUIL_CMD_TIME_OUT: Long = 300000
    const val EQUIL_BLE_WRITE_TIME_OUT: Long = 20
    const val EQUIL_BLE_NEXT_CMD: Long = 500

    /**
     * Standard bolus duration: 40 s per unit = 1.5 U/min. The user can choose a faster one
     * (EquilIntPreferenceKey.EquilBolusSpeed). Measured on a real pump: 12 U in 477 s.
     */
    const val EQUIL_BOLUS_SECONDS_PER_UNIT_STANDARD = 40

    /** How long the scan for the pump's advertisement may run when the pump address is known. */
    const val EQUIL_ADVERT_SCAN_TIME_OUT: Long = 30000
    const val EQUIL_BOLUS_THRESHOLD_STEP = 1600
    const val EQUIL_BASAL_THRESHOLD_STEP = 240
    const val EQUIL_STEP_MAX = 32000
    /**
     * Steps of one move of the fill: 2 U of piston travel (160 steps are 1 U). After each move the wizard reads the
     * resistance to find the piston of the reservoir, so the pin can go up to one move past it. That insulin goes into
     * the air: the pump is off the base during the fill. On a real Equil (5.4, 2026-12-13) a move of 320 steps took
     * about as long as a move of 160 (0.50 s against 0.46 s), and a fill took 37 s in place of 65 s (#5321).
     */
    const val EQUIL_STEP_FILL = 320
    const val EQUIL_STEP_AIR = 120
}

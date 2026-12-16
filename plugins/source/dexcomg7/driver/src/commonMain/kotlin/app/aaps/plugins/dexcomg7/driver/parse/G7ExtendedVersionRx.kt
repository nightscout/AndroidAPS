package app.aaps.plugins.dexcomg7.driver.parse

/**
 * What the sensor says about its own session (opcode 0x52): how long it lasts and how long it warms up.
 *
 * A G7 15-day sensor runs 15 days and warms up about 1 hour. A 10-day G7 or a ONE+ runs 10 days and
 * warms up about 27 minutes. Both lengths include the 12 hour grace period at the end.
 *
 * Layout (at least 15 bytes): opcode | status | session length u32 LE @2 (seconds) |
 * warm-up u16 LE @6 (seconds) | algorithm version u32 LE @8 | hardware @12 | max days u16 LE @13.
 *
 * Seen answers:
 * - 10-day: `52 00 c0d70d00 5406 00020404 ff 0c00` (907200 s = 10.5 days, 1620 s = 27 min)
 * - 15-day: `52 00 406f1400 880e 00010a04 ff 1100` (1339200 s = 15.5 days, 3720 s = 62 min)
 *
 * Provenance: AAPS PR 5397 (`ExtendedVersionMessage`, ported from Trio G7SensorKit, MIT), tested on
 * G7 sensors.
 */
data class G7ExtendedVersionRx(
    /** Whole session, grace period included, in seconds. */
    val sessionLengthSeconds: Long,
    val warmupSeconds: Int,
) {

    val sessionLengthMs: Long get() = sessionLengthSeconds * 1000L
    val warmupMs: Long get() = warmupSeconds * 1000L

    companion object {

        const val OPCODE: Byte = 0x52
        const val MIN_LENGTH: Int = 15

        /** A session shorter or longer than this is a misread, not a sensor. */
        private const val MIN_SESSION_SECONDS = 5L * 24L * 3600L
        private const val MAX_SESSION_SECONDS = 20L * 24L * 3600L

        /** A warm-up outside this range is a misread. */
        private const val MIN_WARMUP_SECONDS = 10 * 60
        private const val MAX_WARMUP_SECONDS = 3 * 3600

        /** What a G7 15-day sensor says about itself (the 15-day answer above). */
        val FIFTEEN_DAY = G7ExtendedVersionRx(sessionLengthSeconds = 1_339_200L, warmupSeconds = 3_720)

        /**
         * A 10-day sensor warms up for about 27 minutes, a 15-day sensor for about 62. A sensor that still warms up
         * after this time is a 15-day sensor.
         */
        const val LONG_WARMUP_SECONDS = 45 * 60

        /**
         * [FIFTEEN_DAY] when a reading shows a warm-up longer than [LONG_WARMUP_SECONDS], else null. For a sensor
         * that did not answer 0x52. Only an EGV2 reading (0x4e) gives the age of the session; in 0x4f the same field
         * is the transmitter clock (see [G7SensorStart.fromEgv]).
         */
        fun fromWarmup(opcode: Int, calibration: G7CalibrationState, sessionAgeSeconds: Int?): G7ExtendedVersionRx? =
            FIFTEEN_DAY.takeIf {
                opcode == G7GlucoseParser.OPCODE_EGV2 && calibration.warmingUp() && (sessionAgeSeconds ?: 0) >= LONG_WARMUP_SECONDS
            }

        /** The request is the opcode alone. */
        fun request(): ByteArray = byteArrayOf(OPCODE)

        /** Null when this is not a 0x52 answer, or when its values make no sense. */
        fun parse(packet: ByteArray): G7ExtendedVersionRx? {
            if (packet.size < MIN_LENGTH || packet[0] != OPCODE) return null
            val data = G7ByteReader(packet, position = 2)
            val session = data.int().toLong() and 0xffffffffL
            val warmup = data.short().toInt() and 0xffff
            if (session !in MIN_SESSION_SECONDS..MAX_SESSION_SECONDS) return null
            if (warmup !in MIN_WARMUP_SECONDS..MAX_WARMUP_SECONDS) return null
            return G7ExtendedVersionRx(sessionLengthSeconds = session, warmupSeconds = warmup)
        }
    }
}

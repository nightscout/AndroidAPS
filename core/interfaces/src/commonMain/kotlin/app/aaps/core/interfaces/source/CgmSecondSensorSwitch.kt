package app.aaps.core.interfaces.source

/**
 * Which logical sensor a reading belongs to when a CGM source can overlap a new sensor
 * over the outgoing one (pre-soak / staging).
 *
 * [PRODUCTION] feeds the loop. [STAGING] is warmed in parallel and is never published
 * until the user promotes it.
 */
enum class SensorSlot { PRODUCTION, STAGING }

/** Why a promote-staging-to-production request was refused. */
enum class PromotionRejectReason {
    STAGING_ABSENT,
    STAGING_NOT_SETTLED,
    STAGING_NO_VALID_GLUCOSE,

    /** Early promotion asked, but the staging sensor has not sent a recent reading. */
    STAGING_NO_RECENT_GLUCOSE,

    /** The staging sensor says it has failed, or that its session is over. It cannot come back. */
    STAGING_SENSOR_FAILED,
}

/**
 * Result of a promote-staging-to-production request.
 *
 * [OkFollowUpFailed] says that the sensors were swapped but a later step failed. It is not a
 * silent [Ok], so the user can be told.
 */
sealed interface PromotionResult {
    /** Promotion succeeded: the staging sensor now feeds the loop. */
    data object Ok : PromotionResult

    /**
     * The exchange already happened and is kept, and a later step (loading or resuming the session) threw.
     * [productionIdentityPresent] is read from the production store after that throw.
     */
    data class OkFollowUpFailed(val productionIdentityPresent: Boolean) : PromotionResult

    /** Promotion refused; [reason] says why (no state changed). */
    data class Rejected(val reason: PromotionRejectReason) : PromotionResult
}

/**
 * Implemented by a [BgSource] whose second (staging) sensor is taken into use by the user. The source shows that sensor
 * in [BgSource.sensorState], with [CgmSecondSensor.switchedByUser].
 *
 * The STAGING slot is collect-only until [promoteStagingToProduction].
 */
interface CgmSecondSensorSwitch {

    /**
     * Promote the staging sensor to production. This is the only action that changes
     * the loop glucose source.
     *
     * @param allowEarly the user promotes a sensor that has not finished its soak,
     *   because production stopped early. Soak is skipped, but evidence gates are not:
     *   staging must have enough valid readings and one recent reading.
     */
    suspend fun promoteStagingToProduction(allowEarly: Boolean = false): PromotionResult
}

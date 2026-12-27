package app.aaps.core.interfaces.source

import app.aaps.core.data.ui.ConfirmationLine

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

/** What a switch to the second sensor would do right now. */
sealed interface SwitchPreview {

    /** The switch can be done. [confirmation] is what the user has to agree to, with the warning of an early switch. */
    data class Offered(val offer: CgmSecondSensor.SwitchOffer, val confirmation: List<ConfirmationLine>) : SwitchPreview

    /** The switch would be refused; [reason] says why. */
    data class Refused(val reason: PromotionRejectReason) : SwitchPreview
}

/**
 * Implemented by a [BgSource] whose second (staging) sensor is taken into use by the user. The source shows that sensor
 * in [BgSource.sensorState], with [CgmSecondSensor.switchedByUser].
 *
 * The overview asks for the switch with [app.aaps.core.interfaces.bolus.BatchAction.SecondSensorSwitch], on the master and
 * on a client: the master asks its source, so the rules and the texts of the source hold for every phone.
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

    /**
     * Whether and how the user can switch right now, with the text to confirm. It changes nothing. The rules are checked
     * again by [promoteStagingToProduction], because time passes until the user confirms.
     */
    suspend fun previewSwitch(): SwitchPreview

    /** What to tell the user about [result]: done, done with a problem, or why it was refused. */
    fun switchResultText(result: PromotionResult): String
}

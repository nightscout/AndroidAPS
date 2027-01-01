package app.aaps.pump.tandem.common.data.defs

import androidx.annotation.StringRes
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.ui.R as Rco
import app.aaps.pump.tandem.common.defs.NotificationTypeInterface
import app.aaps.pump.tandem.R

enum class TandemNotificationType(override var notificationType: NotificationId,
                                  @StringRes override val resourceId: Int,
                                  override val notificationUrgency: NotificationLevel,
                                  override val validMinutes: Int? = null) : NotificationTypeInterface {

    InvalidPairingCodeReconfigure(notificationType = NotificationId.TANDEM_PAIRING_CODE_ISSUE,
                                  resourceId = R.string.tandem_notification_wrong_pairing_code,
                                  notificationUrgency = NotificationLevel.URGENT),

    SiteReminder(notificationType = NotificationId.TANDEM_SITE_REMINDER,
                 resourceId = R.string.tandem_notification_site_reminder,
                 notificationUrgency = NotificationLevel.NORMAL),

    DateTimeUpdated(notificationType = NotificationId.INSIGHT_DATE_TIME_UPDATED,
                    resourceId = Rco.string.pump_time_updated,
                    notificationUrgency = NotificationLevel.NORMAL,
                    validMinutes = 60),

    TimeDifferenceTooBig(notificationType = NotificationId.OMNIPOD_TIME_OUT_OF_SYNC,
                         resourceId = R.string.pump_time_difference_too_big,
                         notificationUrgency = NotificationLevel.NORMAL,
                         validMinutes = 60),

    TandemPumpSettingsUpdated(notificationType = NotificationId.TANDEM_PUMP_SETTINGS_UPDATED,
                              resourceId =  R.string.tandem_notification_pump_settings_changed,
                              notificationUrgency = NotificationLevel.NORMAL,
                              validMinutes = 60),

    TandemPumpSettingsFailedToUpdate(notificationType = NotificationId.TANDEM_PUMP_SETTINGS_NOT_UPDATED,
                              resourceId =  R.string.tandem_notification_pump_settings_failed_to_change,
                              notificationUrgency = NotificationLevel.IMPORTANT,
                              validMinutes = 60),

    TandemBasalProfileError(notificationType = NotificationId.TANDEM_BASAL_PROFILE_ERROR,
                            resourceId = R.string.tandem_error_profile_only_16_segments,
                            notificationUrgency = NotificationLevel.URGENT,
                            validMinutes = 24*60
    ),

    TandemBolusNotConfirmed(notificationType = NotificationId.TANDEM_BOLUS_NOT_CONFIRMED,
                            resourceId = R.string.tandem_notification_bolus_not_confirmed,
                            notificationUrgency = NotificationLevel.URGENT,
                            validMinutes = 60),

    TandemPumpAlarmOcclusion(notificationType = NotificationId.TANDEM_PUMP_ALARM_OCCLUSION,
                              resourceId =  R.string.tandem_pump_alarm_occlusion,
                              notificationUrgency = NotificationLevel.URGENT),

    TandemPumpAlarmNoCartridge(notificationType = NotificationId.TANDEM_PUMP_ALARM_CARTRIDGE,
                              resourceId =  R.string.tandem_pump_alarm_no_cartridge,
                              notificationUrgency = NotificationLevel.URGENT),

    TandemPumpAlarmEmptyCartridge(notificationType = NotificationId.TANDEM_PUMP_ALARM_CARTRIDGE,
                               resourceId =  R.string.tandem_pump_alarm_empty_cartridge,
                               notificationUrgency = NotificationLevel.URGENT),

    TandemPumpAlarmLowPower(notificationType = NotificationId.TANDEM_PUMP_ALARM_LOW_BATTERY,
                              resourceId =  R.string.tandem_pump_alarm_low_power,
                              notificationUrgency = NotificationLevel.URGENT),

    TandemPumpAlarmCartridgeIssue(notificationType = NotificationId.TANDEM_PUMP_ALARM_CARTRIDGE,
                              resourceId =  R.string.tandem_pump_alarm_cartridge_issue,
                              notificationUrgency = NotificationLevel.URGENT),

    TandemPumpAlarmEnvironmentIssue(notificationType = NotificationId.TANDEM_PUMP_ALARM_ENV_ISSUE,
                                  resourceId =  R.string.tandem_pump_alarm_environment_issue,
                                  notificationUrgency = NotificationLevel.URGENT),

    TandemPumpAlarmInsulinDeliveryOff(notificationType = NotificationId.TANDEM_PUMP_ALARM_DELIVERY_OFF,
                                  resourceId =  R.string.tandem_pump_alarm_delivery_off,
                                  notificationUrgency = NotificationLevel.URGENT),

    ;

    // constructor(resourceId: Int, notificationUrgency: NotificationLevel) :
    //     this(NotificationId.TANDEM_PUMP_ALARM, resourceId, notificationUrgency, -1)
}
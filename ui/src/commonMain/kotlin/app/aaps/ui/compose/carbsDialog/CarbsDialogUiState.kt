package app.aaps.ui.compose.carbsDialog

import androidx.compose.runtime.Immutable
import app.aaps.core.data.model.GlucoseUnit

@Immutable
data class CarbsDialogUiState(
    val initialized: Boolean = false,
    // User input
    val carbs: Int = 0,
    val timeOffsetMinutes: Int = 0,
    val durationHours: Int = 0,
    val hypoTtChecked: Boolean = false,
    val eatingSoonTtChecked: Boolean = false,
    val activityTtChecked: Boolean = false,
    /**
     * False on a client whose role may enter carbs but not set a temp target. The switches are not offered and the
     * hypo target is not ticked by itself, or the master would refuse the carbs together with the target.
     */
    val canSetTempTarget: Boolean = true,
    val alarmChecked: Boolean = false,
    /** The user has set the alarm switch, so the time no longer changes it. */
    val alarmSetByUser: Boolean = false,
    val bolusReminderChecked: Boolean = false,
    val notes: String = "",
    val eventTime: Long = 0L,
    val eventTimeOriginal: Long = 0L,

    // Config (set once during init)
    val maxCarbs: Int = 0,
    // Current COB snapshot (floored, ≥0): the magnitude limit for a negative entry (COB removal). 0 ⇒ negative unavailable.
    val cobLimit: Int = 0,
    val carbsButtonIncrement1: Int = 5,
    val carbsButtonIncrement2: Int = 10,
    val carbsButtonIncrement3: Int = 20,
    val units: GlucoseUnit = GlucoseUnit.MGDL,
    val showNotesFromPreferences: Boolean = false,
    val showBolusReminder: Boolean = false,
    val hypoTtTarget: Double = 0.0,
    val hypoTtDuration: Int = 0,
    val eatingSoonTtTarget: Double = 0.0,
    val eatingSoonTtDuration: Int = 0,
    val activityTtTarget: Double = 0.0,
    val activityTtDuration: Int = 0,
    val maxCarbsDurationHours: Long = 10,
    val simpleMode: Boolean = true
)

val CarbsDialogUiState.eventTimeChanged: Boolean
    get() = eventTime != eventTimeOriginal

val CarbsDialogUiState.alarmEnabled: Boolean
    get() = carbs > 0 && timeOffsetMinutes > 0

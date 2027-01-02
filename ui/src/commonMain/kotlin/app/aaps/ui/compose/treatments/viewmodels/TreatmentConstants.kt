package app.aaps.ui.compose.treatments.viewmodels

/**
 * Constants used across treatment ViewModels
 */
object TreatmentConstants {

    /** Default time range for treatment history in days */
    const val TREATMENT_HISTORY_DAYS = 30L

    /** Time range for the BG tab in days. The sensor can give a value every minute, so it is short. */
    const val BG_HISTORY_DAYS = 3L

    /** Time range for UserEntry filtered view in days */
    const val USER_ENTRY_FILTERED_DAYS = 30L

    /** Time range for UserEntry unfiltered view in days */
    const val USER_ENTRY_UNFILTERED_DAYS = 3L
}
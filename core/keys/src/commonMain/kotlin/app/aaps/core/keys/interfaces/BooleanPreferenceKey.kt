package app.aaps.core.keys.interfaces

interface BooleanPreferenceKey : PreferenceKey, BooleanNonPreferenceKey {

    /**
     * Default value if not changed from preferences
     */
    override val defaultValue: Boolean

    /**
     * Default value is calculated instead of `defaultValue`
     */
    val calculatedDefaultValue: Boolean
        get() = false

    /**
     * Visible in engineering mode only, otherwise `defaultValue`
     */
    val engineeringModeOnly: Boolean
        get() = false
}

/**
 * Wrapper that attaches a change guard to a BooleanPreferenceKey.
 * The guard is called before the value changes. If it returns a non-null string,
 * the change is blocked and the string is shown as a message to the user.
 *
 * @param delegate The original key
 * @param guard Called with the proposed new value. Return null to allow, or an error message to block.
 */
class BooleanKeyWithChangeGuard(
    private val delegate: BooleanPreferenceKey,
    val guard: (newValue: Boolean) -> String?
) : BooleanPreferenceKey by delegate

/**
 * Creates a new BooleanPreferenceKey with a change guard attached.
 * The guard is called when the user tries to change the preference.
 * Return null to allow, or an error message string to block the change.
 *
 * @param guard Called with the proposed new value (true = turning on, false = turning off).
 */
fun BooleanPreferenceKey.withChangeGuard(
    guard: (newValue: Boolean) -> String?
): BooleanKeyWithChangeGuard =
    BooleanKeyWithChangeGuard(this, guard)

/**
 * Wrapper that attaches a note to a BooleanPreferenceKey: a line under its summary about the setting now, for example
 * that a running scene decides it for a while. The setting itself is not changed or blocked.
 *
 * @param delegate The original key
 * @param note The note now, or null for none. Read each time the row is drawn.
 */
class BooleanKeyWithNote(
    private val delegate: BooleanPreferenceKey,
    val note: () -> String?
) : BooleanPreferenceKey by delegate

/** Creates a new BooleanPreferenceKey with [note] shown under its summary when it is not null. */
fun BooleanPreferenceKey.withNote(note: () -> String?): BooleanKeyWithNote = BooleanKeyWithNote(this, note)

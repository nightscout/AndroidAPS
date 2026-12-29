package app.aaps.core.data.model

/**
 * Runtime state of the currently active scene.
 *
 * Two distinct flavors of state, kept apart now that the field used to mash them together:
 * - [priorSmb]: only for a scene started by a version that still wrote the "Enable SMB" checkbox,
 *   so its value from before can be put back once. A scene does not write it any more: while it
 *   runs, its SMB setting is the switch in force (`SmbSwitch`).
 * - [scopedRecords]: records this scene **created**. Used for chip detection
 *   ("is this TT scene-managed?") and revert detection of manual overrides. TT/PS/RM
 *   revert itself works by shortening the scene-created record so the resolver naturally
 *   falls back to the underlying state — no prior value needed.
 */
data class ActiveSceneState(
    /** The scene that is currently active */
    val scene: Scene,
    /** Timestamp when the scene was activated (epoch millis) */
    val activatedAt: Long,
    /** Duration in milliseconds (0 = indefinite, manual end only) */
    val durationMs: Long,
    /**
     * Lifecycle phase. Owned by master, synced to client. Distinct from [isExpired]
     * which is a clock-based predicate (duration elapsed by wall time). Lifecycle
     * transitions to [SceneLifecycle.EXPIRED] only after master runs its expiry
     * side effects (revert SMB, chain scheduling) — so a client seeing EXPIRED can
     * confidently render the "Close" affordance.
     */
    val lifecycle: SceneLifecycle = SceneLifecycle.ACTIVE,
    /** The checkbox before a scene of an older version wrote it, or null; see the class comment */
    val priorSmb: Boolean? = null,
    /** Records created by this scene at activation */
    val scopedRecords: ScopedRecords = ScopedRecords(),
    /**
     * Why the follow-up scene did not start, already in the user's words, or null when there was no
     * follow-up or it started. The expired banner shows it: without it the follow-up would be lost
     * with nothing to see. Set by the master when the scene ends.
     */
    val chainSkipReason: String? = null
) {

    /** Calculated end time (null if indefinite) */
    val endsAt: Long?
        get() = if (durationMs > 0) activatedAt + durationMs else null

    /** Whether the scene has expired based on current time */
    fun isExpired(now: Long): Boolean = endsAt?.let { now >= it } ?: false

    /**
     * Whether the scene still runs at [now]: not ended, and its time not over. The master marks the end a moment
     * after the time is over, and in that moment the scene must not decide anything any more.
     */
    fun isRunning(now: Long): Boolean = lifecycle == SceneLifecycle.ACTIVE && !isExpired(now)

    /** Remaining time in milliseconds (null if indefinite, 0 if expired) */
    fun remainingMs(now: Long): Long? = endsAt?.let { maxOf(0L, it - now) }

    /**
     * Records this scene created at activation, paired by their local Room ID and NS
     * identifier. The Room ID drives chip detection on the host that owns the DB record;
     * the NS id is the cross-device key so a client can look up its local Room ID for the
     * same logical record. Either field of a pair may be null transiently — Room ID is set
     * at activation, NS id fills in once the record is uploaded; on the receiving side it
     * inverts.
     */
    data class ScopedRecords(
        val ttId: Long? = null, val ttNsId: String? = null,
        val psId: Long? = null, val psNsId: String? = null,
        val rmId: Long? = null, val rmNsId: String? = null,
        val teId: Long? = null, val teNsId: String? = null
    )
}

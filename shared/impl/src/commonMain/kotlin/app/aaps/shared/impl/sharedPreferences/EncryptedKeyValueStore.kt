package app.aaps.shared.impl.sharedPreferences

import androidx.datastore.core.DataStore
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.interfaces.utils.SafeParse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Where [EncryptedKeyValueStore] keeps its values on disk: [DataStoreBackend] in the app.
 *
 * An interface only because `DataStore` is an `expect` interface, which common test code cannot
 * safely implement. The tests use a map in memory instead.
 */
internal interface StoreBackend {

    suspend fun read(): Map<String, Any>
    suspend fun write(values: Map<String, Any>)
}

internal class DataStoreBackend(private val dataStore: DataStore<Map<String, Any>>) : StoreBackend {

    override suspend fun read(): Map<String, Any> = dataStore.data.first()

    // DataStore writes only when the value differs from what it holds, so saving an unchanged map
    // costs nothing.
    override suspend fun write(values: Map<String, Any>) {
        dataStore.updateData { values }
    }
}

/**
 * The preference store, kept in one encrypted file (see [StoreCodec]). Replaces `DesktopSp`, `IosSp`
 * and, on the phone, `SPImpl`, which only wear still uses.
 *
 * ## Reads and writes
 *
 * `Preferences.get()` is synchronous and called everywhere, so every value is held in memory and a read
 * never touches the disk. A write changes the memory at once and asks a background saver to write the
 * whole map. Requests are merged: ten writes in a row may become one save, and the order cannot go
 * wrong because a save always writes what is in memory at that moment. [editAndSave] saves
 * before it returns, for values that must be on the disk before the caller goes on.
 *
 * ## A save that fails
 *
 * It is tried again, three times with a short wait. On Windows the virus scanner or the search indexer
 * often holds a file that was just written, and the move that replaces it fails for a few milliseconds
 * (`DesktopSp` hit this on 2026-10-14). A save that still fails is reported through [onSaveFailure] and
 * tried again with the next change, or after [RETRY_LATER]. The memory is right either way, and each save
 * writes everything.
 *
 * Nothing may stop the saves without a word: a store that only works in memory looks healthy until the next
 * start, which then reads old settings and an old pump state (issue #5828). So a write that ends with a
 * cancellation, while the owner of the store did not cancel it, counts as a failure like any other, and so
 * does a write that takes longer than [WRITE_LIMIT]. [saveFailingSince] tells since when nothing was saved.
 *
 * ## A file that cannot be read
 *
 * [open] throws, and nothing is written. A store that started empty instead would overwrite the file
 * on its first save, and every setting would be gone without a word.
 */
@OptIn(ExperimentalAtomicApi::class)
class EncryptedKeyValueStore internal constructor(
    private val backend: StoreBackend,
    initial: Map<String, Any>,
    scope: CoroutineScope,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val onSaveFailure: (Throwable) -> Unit
) : KeyValueStore {

    private val values = AtomicReference(initial)
    private val saveRequests = Channel<Unit>(Channel.CONFLATED)
    private val saveMutex = Mutex()
    private val failingSince = AtomicReference<TimeMark?>(null)

    /** When the first save began that failed after the last good one. Null while the saves work. */
    val saveFailingSince: TimeMark? get() = failingSince.load()

    init {
        scope.launch {
            for (request in saveRequests) while (!save()) withTimeoutOrNull(RETRY_LATER) { saveRequests.receive() }
        }
    }

    /** Writes what is in memory now and returns when it is on the disk, or the save has failed. */
    suspend fun flush() {
        val _ = save()
    }

    /** Returns whether what was in memory is on the disk. Throws only when the caller is cancelled. */
    private suspend fun save(): Boolean = saveMutex.withLock { writeAll() }

    private suspend fun writeAll(): Boolean {
        val started = timeSource.markNow()
        var attempt = 0
        while (true) {
            val failure = try {
                withTimeout(WRITE_LIMIT) { backend.write(values.load()) }
                failingSince.store(null)
                return true
            } catch (e: Exception) {
                // Also a CancellationException: only a cancelled caller ends the save, see the class description.
                currentCoroutineContext().ensureActive()
                e
            }
            // After a write that hangs, more attempts at once would only wait behind it.
            if (++attempt >= SAVE_ATTEMPTS || failure is TimeoutCancellationException) {
                if (failingSince.load() == null) failingSince.store(started)
                onSaveFailure(failure)
                return false
            }
            // Doubling, and only between attempts, so the worst case stays about 60 ms.
            delay(RETRY_DELAY_MS shl (attempt - 1))
        }
    }

    private fun change(transform: (Map<String, Any>) -> Map<String, Any>) {
        // A compare-and-set loop rather than a lock: `synchronized` is JVM only. Two writers racing on
        // the same moment both land; the one that lost the race recomputes from the winner's map.
        while (true) {
            val old = values.load()
            if (values.compareAndSet(old, transform(old))) break
        }
        saveRequests.trySend(Unit)
    }

    private fun raw(key: String): Any? = values.load()[key]

    override fun edit(block: KeyValueStore.Editor.() -> Unit) {
        // Collected first and applied as one change, so a reader never sees half of an edit.
        val operations = mutableListOf<(MutableMap<String, Any>) -> Unit>()
        object : KeyValueStore.Editor {
            override fun clear() { operations += { it.clear() } }
            override fun remove(key: String) { operations += { it.remove(key) } }
            override fun putBoolean(key: String, value: Boolean) { operations += { it[key] = value } }
            override fun putDouble(key: String, value: Double) { operations += { it[key] = value } }
            override fun putLong(key: String, value: Long) { operations += { it[key] = value } }
            override fun putInt(key: String, value: Int) { operations += { it[key] = value } }
            override fun putString(key: String, value: String) { operations += { it[key] = value } }
        }.block()
        change { old -> old.toMutableMap().also { map -> operations.forEach { it(map) } } }
    }

    // A cancelled caller waits for the save too: its values are changed already, and it finishes what it started.
    override suspend fun editAndSave(block: KeyValueStore.Editor.() -> Unit) {
        edit(block)
        withContext(NonCancellable) { flush() }
    }

    override fun getAll(): Map<String, *> = values.load().toMap()
    override fun clear() = change { emptyMap() }
    override fun contains(key: String): Boolean = values.load().containsKey(key)
    override fun remove(key: String) = change { it - key }

    // Lenient on purpose, the way `DesktopSp` and `SPImpl` were: a value stored as text (every value a
    // properties file migrated, and every decimal the phone's old settings screens saved) still reads as
    // the type asked for, and a value that will not convert answers the caller's default instead of zero.
    // Text goes through SafeParse like in `SPImpl`, which also takes a decimal comma ("0,5") and the
    // Unicode minus sign: a phone with a comma keyboard saved max bolus and max basal that way.
    override fun getString(key: String, defaultValue: String): String = raw(key)?.toString() ?: defaultValue
    override fun getStringOrNull(key: String, defaultValue: String?): String? = raw(key)?.toString() ?: defaultValue

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = when (val value = raw(key)) {
        is Boolean -> value
        is String  -> value.toBooleanStrictOrNull() ?: defaultValue
        else       -> defaultValue
    }

    override fun getDouble(key: String, defaultValue: Double): Double = when (val value = raw(key)) {
        is Number -> value.toDouble()
        is String -> SafeParse.stringToDouble(value, defaultValue)
        else      -> defaultValue
    }

    /**
     * A whole number is read as it is. A decimal one is rounded, not dropped: a setting that used to be
     * a decimal and is a whole number now arrived here as a Double, because the move from the old file
     * turns a Float into a Double. The default would lose what the user set, without saying so.
     */
    override fun getInt(key: String, defaultValue: Int): Int = when (val value = raw(key)) {
        is Int    -> value
        is Long   -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else defaultValue
        is Number -> value.toDouble().let { if (it.isFinite() && it >= Int.MIN_VALUE.toDouble() && it <= Int.MAX_VALUE.toDouble()) it.roundToInt() else defaultValue }
        is String -> SafeParse.stringToInt(value, defaultValue)
        else      -> defaultValue
    }

    override fun getLong(key: String, defaultValue: Long): Long = when (val value = raw(key)) {
        is Long   -> value
        is Int    -> value.toLong()
        is Number -> value.toDouble().let { if (it.isFinite()) it.roundToLong() else defaultValue }
        is String -> SafeParse.stringToLong(value, defaultValue)
        else      -> defaultValue
    }

    override fun putString(key: String, value: String) = change { it + (key to value) }
    override fun putBoolean(key: String, value: Boolean) = change { it + (key to value) }
    override fun putDouble(key: String, value: Double) = change { it + (key to value) }
    override fun putInt(key: String, value: Int) = change { it + (key to value) }
    override fun putLong(key: String, value: Long) = change { it + (key to value) }

    // Read and write in one change, so two increments at the same moment both count.
    override fun incInt(key: String) = change { it + (key to (intOf(it[key]) + 1)) }
    override fun incLong(key: String) = change { it + (key to (longOf(it[key]) + 1L)) }

    private fun intOf(value: Any?): Int = when (value) {
        is Int    -> value
        is String -> SafeParse.stringToInt(value, 0)
        else      -> 0
    }

    private fun longOf(value: Any?): Long = when (value) {
        is Long   -> value
        is Int    -> value.toLong()
        is String -> SafeParse.stringToLong(value, 0L)
        else      -> 0L
    }

    companion object {

        /** How many times a save is tried before it is reported as failed. */
        const val SAVE_ATTEMPTS = 3

        /** The wait before the second attempt, doubled for each one after it. */
        const val RETRY_DELAY_MS = 20L

        /** After this time a failed save is tried again, when no change asks for it earlier. */
        val RETRY_LATER = 1.minutes

        /**
         * A write that takes longer counts as failed. Far above a slow phone, and above the time that
         * `KeystoreStoreCipher` gives the Keystore for its attempts.
         */
        val WRITE_LIMIT = 1.minutes

        /**
         * Reads [dataStore] once and returns the store over it.
         *
         * Throws what the read throws: a `CorruptionException` when the file cannot be read with this
         * device's key (see [StoreCodec.decode]), anything else when the key could not be reached.
         */
        suspend fun open(dataStore: DataStore<Map<String, Any>>, scope: CoroutineScope, onSaveFailure: (Throwable) -> Unit): EncryptedKeyValueStore =
            open(DataStoreBackend(dataStore), scope, onSaveFailure = onSaveFailure)

        internal suspend fun open(
            backend: StoreBackend,
            scope: CoroutineScope,
            timeSource: TimeSource = TimeSource.Monotonic,
            onSaveFailure: (Throwable) -> Unit
        ): EncryptedKeyValueStore = EncryptedKeyValueStore(backend, backend.read(), scope, timeSource, onSaveFailure)

        /**
         * An empty store that keeps its values in memory only and never writes a file.
         *
         * For a start whose real store could not be opened: the app can still run, and nothing it writes
         * can replace the file that could not be read.
         */
        fun inMemory(scope: CoroutineScope): EncryptedKeyValueStore = EncryptedKeyValueStore(MemoryOnly, emptyMap(), scope) {}
    }

    /** Holds nothing: the values stay in the store's own memory. */
    private object MemoryOnly : StoreBackend {

        override suspend fun read(): Map<String, Any> = emptyMap()
        override suspend fun write(values: Map<String, Any>) {}
    }
}

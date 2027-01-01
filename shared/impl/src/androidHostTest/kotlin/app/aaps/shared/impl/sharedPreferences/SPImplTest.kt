package app.aaps.shared.impl.sharedPreferences

import android.content.Context
import app.aaps.shared.impl.SharedPreferencesMock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SPImplTest {

    @Mock lateinit var context: Context

    private lateinit var sut: SPImpl

    private val someResource = 1
    private val someResource2 = 2

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        sut = SPImpl(SharedPreferencesMock(), context)
        whenever(context.getString(someResource)).thenReturn("some_resource")
        whenever(context.getString(someResource2)).thenReturn("some_resource_2")
    }

    @Test
    fun edit() {
        sut.edit { putBoolean("test", true) }
        assertThat(sut.getBoolean("test", false)).isTrue()
        sut.edit { remove("test") }
        assertThat(sut.contains("test")).isFalse()

        runBlocking { sut.editAndSave { putDouble("test", 1.0) } }
        assertThat(sut.getDouble("test", 2.0)).isEqualTo(1.0)
        sut.edit { clear() }
        assertThat(sut.contains(someResource2)).isFalse()

        sut.edit { putInt("test", 1) }
        assertThat(sut.getInt("test", 2)).isEqualTo(1)
        sut.edit { clear() }

        sut.edit { putLong("test", 1L) }
        assertThat(sut.getLong("test", 2L)).isEqualTo(1L)
        sut.edit { clear() }

        sut.edit { putString("test", "string") }
        assertThat(sut.getString("test", "a")).isEqualTo("string")
        sut.edit { clear() }
    }

    @Test
    fun clear() {
        sut.putBoolean("test", true)
        assertThat(sut.getAll()).containsKey("test")
        sut.clear()
        assertThat(sut.getAll()).doesNotContainKey("test")
    }

    @Test
    fun contains() {
        sut.putBoolean("test", true)
        assertThat(sut.contains("test")).isTrue()
        sut.putBoolean(someResource, true)
        assertThat(sut.contains(someResource)).isTrue()
    }

    @Test
    fun remove() {
        sut.putBoolean("test", true)
        sut.remove("test")
        assertThat(sut.contains("test")).isFalse()
        sut.putBoolean(someResource, true)
        sut.remove(someResource)
        assertThat(sut.contains(someResource)).isFalse()
    }

    @Test
    fun getString() {
        sut.putString("test", "string")
        assertThat(sut.getString("test", "")).isEqualTo("string")
        assertThat(sut.getString("test1", "")).isEmpty()
        sut.putString(someResource, "string")
        assertThat(sut.getString(someResource, "")).isEqualTo("string")
        assertThat(sut.getString(someResource2, "")).isEmpty()
    }

    @Test
    fun getStringOrNull() {
        sut.putString("test", "string")
        assertThat(sut.getStringOrNull("test", "")).isEqualTo("string")
        assertThat(sut.getStringOrNull("test1", null)).isNull()
        sut.putString(someResource, "string")
        assertThat(sut.getStringOrNull(someResource, null)).isEqualTo("string")
        assertThat(sut.getStringOrNull(someResource2, null)).isNull()
    }

    @Test
    fun getBoolean() {
        sut.putBoolean("test", true)
        assertThat(sut.getBoolean("test", false)).isTrue()
        sut.putBoolean(someResource, true)
        assertThat(sut.getBoolean(someResource, false)).isTrue()
    }

    @Test
    fun getDouble() {
        sut.putDouble("test", 1.0)
        assertThat(sut.getDouble("test", 2.0)).isEqualTo(1.0)
        assertThat(sut.getDouble("test1", 2.0)).isEqualTo(2.0)
        sut.putDouble(someResource, 1.0)
        assertThat(sut.getDouble(someResource, 2.0)).isEqualTo(1.0)
        assertThat(sut.getDouble(someResource2, 2.0)).isEqualTo(2.0)
        sut.putString("string_key", "a")
        assertThat(sut.getDouble("string_key", 1.0)).isEqualTo(1.0)
        sut.putString(someResource, "a")
        assertThat(sut.getDouble(someResource, 1.0)).isEqualTo(1.0)
    }

    /**
     * The crash in 4.0.0 (Crashlytics `SPImpl.getDouble`): an older file held an Int under a decimal
     * setting. The read as a Float threw, and the fallback read it as text, which threw again inside
     * the catch, where nothing caught it. Opening the settings killed the app.
     */
    @Test
    fun aValueStoredAsAnotherTypeIsStillRead() {
        sut.putInt("int_under_double", 7)
        assertThat(sut.getDouble("int_under_double", 2.0)).isEqualTo(7.0)

        sut.putLong("long_under_double", 7L)
        assertThat(sut.getDouble("long_under_double", 2.0)).isEqualTo(7.0)

        sut.putString("text_under_double", "7.5")
        assertThat(sut.getDouble("text_under_double", 2.0)).isEqualTo(7.5)

        sut.putInt("int_under_long", 7)
        assertThat(sut.getLong("int_under_long", 2L)).isEqualTo(7L)

        sut.putLong("long_under_int", 7L)
        assertThat(sut.getInt("long_under_int", 2)).isEqualTo(7)

        sut.putInt("int_under_string", 7)
        assertThat(sut.getString("int_under_string", "x")).isEqualTo("7")
    }

    /**
     * The second crash of the same kind (Crashlytics `SPImpl.getInt`): a Float under a whole-number
     * setting. `putDouble` writes a Float, so every setting that was a decimal before and is a whole
     * number now looks like this.
     */
    @Test
    fun aDecimalUnderAWholeNumberIsRounded() {
        sut.putDouble("float_under_int", 7.0)
        assertThat(sut.getInt("float_under_int", 2)).isEqualTo(7)

        sut.putDouble("rounded_under_int", 7.6)
        assertThat(sut.getInt("rounded_under_int", 2)).isEqualTo(8)

        sut.putDouble("float_under_long", 7.4)
        assertThat(sut.getLong("float_under_long", 2L)).isEqualTo(7L)
    }

    @Test
    fun aValueThatIsNoNumberGivesTheDefault() {
        sut.putBoolean("flag", true)
        assertThat(sut.getDouble("flag", 2.0)).isEqualTo(2.0)
        assertThat(sut.getInt("flag", 2)).isEqualTo(2)
        assertThat(sut.getLong("flag", 2L)).isEqualTo(2L)

        // Too big for an Int, so the default is safer than a wrapped number.
        sut.putLong("too_big_for_int", Long.MAX_VALUE)
        assertThat(sut.getInt("too_big_for_int", 2)).isEqualTo(2)
    }

    @Test
    fun getInt() {
        sut.putInt("test", 1)
        assertThat(sut.getInt("test", 2)).isEqualTo(1)
        assertThat(sut.getInt("test1", 2)).isEqualTo(2)
        sut.putInt(someResource, 1)
        assertThat(sut.getInt(someResource, 2)).isEqualTo(1)
        assertThat(sut.getInt(someResource2, 2)).isEqualTo(2)
        sut.putString("string_key", "a")
        assertThat(sut.getInt("string_key", 1)).isEqualTo(1)
        sut.putString(someResource, "a")
        assertThat(sut.getInt(someResource, 1)).isEqualTo(1)
    }

    @Test
    fun getLong() {
        sut.putLong("test", 1L)
        assertThat(sut.getLong("test", 2L)).isEqualTo(1L)
        assertThat(sut.getLong("test1", 2L)).isEqualTo(2L)
        sut.putLong(someResource, 1L)
        assertThat(sut.getLong(someResource, 2L)).isEqualTo(1L)
        assertThat(sut.getLong(someResource2, 2L)).isEqualTo(2L)
        sut.putString("string_key", "a")
        assertThat(sut.getLong("string_key", 1L)).isEqualTo(1L)
        sut.putString(someResource, "a")
        assertThat(sut.getLong(someResource, 1L)).isEqualTo(1L)
    }
}

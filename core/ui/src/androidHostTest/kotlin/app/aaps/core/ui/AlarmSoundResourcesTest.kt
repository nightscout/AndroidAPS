package app.aaps.core.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.notifications.AlarmSound
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Each sound opens its own file. A wrong file here would ring as a different alarm. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmSoundResourcesTest {

    private val resources = ApplicationProvider.getApplicationContext<Application>().resources

    @Test
    fun `each sound has the resource of its name`() {
        AlarmSound.entries.forEach { assertThat(resources.getResourceEntryName(it.rawRes)).isEqualTo(it.baseName) }
    }

    /** The iOS build copies the files, and the iOS player opens them by this name. */
    @Test
    fun `each sound has a file with its name and extension`() {
        val files = File("src/androidMain/res/raw").list().orEmpty().toList()

        assertThat(files).containsAtLeastElementsIn(AlarmSound.entries.map { it.fileName })
    }
}

package app.aaps.plugins.source.libre2.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.plugins.source.libre2.logs.Libre2LogReader
import app.aaps.plugins.source.libre2.ports.Libre2AppLog
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.withContext

/** Gives the sensor log screen the Libre 2 lines of the app log. */
@Stable
@Inject
class Libre2LogViewModel(
    private val log: Libre2AppLog
) : ViewModel() {

    /** Reads the lines again from the file, oldest first. */
    suspend fun read(): List<String> = withContext(aapsIoDispatcher) {
        Libre2LogReader.read(log)
    }
}

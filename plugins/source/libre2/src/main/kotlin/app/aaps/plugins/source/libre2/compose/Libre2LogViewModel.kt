package app.aaps.plugins.source.libre2.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.plugins.source.libre2.logs.Libre2LogReader
import app.aaps.core.interfaces.logging.LoggerUtils
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Gives the sensor log screen the Libre 2 lines of `AndroidAPS.log`. */
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class Libre2LogViewModel(
    private val loggerUtils: LoggerUtils
) : ViewModel() {

    /** Reads the lines again from the file, oldest first. */
    suspend fun read(): List<String> = withContext(Dispatchers.IO) {
        Libre2LogReader.read(loggerUtils.logDirectory)
    }
}

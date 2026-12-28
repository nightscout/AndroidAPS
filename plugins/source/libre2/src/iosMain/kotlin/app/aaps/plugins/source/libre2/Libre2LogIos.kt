package app.aaps.plugins.source.libre2

/** The iOS app has no Libre 2 (see `Libre2Registration`), so only the tests write lines here. */
internal actual fun libre2LogWrite(level: Libre2LogLevel, message: String, cause: Throwable?) =
    println("${Libre2LogMarkers.TAG} $level $message ${cause?.stackTraceToString().orEmpty()}")

package app.aaps.pump.diaconn.api

import io.ktor.client.engine.HttpClientEngineFactory

/** The HTTP engine of the platform for the Diaconn cloud: OkHttp on Android and the desktop, NSURLSession on iOS. */
internal expect val diaconnHttpEngine: HttpClientEngineFactory<*>

package app.aaps.pump.diaconn.api

import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp

internal actual val diaconnHttpEngine: HttpClientEngineFactory<*> = OkHttp

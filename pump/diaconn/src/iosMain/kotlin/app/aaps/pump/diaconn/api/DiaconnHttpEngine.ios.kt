package app.aaps.pump.diaconn.api

import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin

internal actual val diaconnHttpEngine: HttpClientEngineFactory<*> = Darwin

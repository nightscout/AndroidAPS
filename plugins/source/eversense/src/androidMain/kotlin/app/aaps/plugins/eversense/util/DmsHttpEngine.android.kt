package app.aaps.plugins.eversense.util

import android.os.Build
import java.util.Locale
import java.util.TimeZone
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp

internal actual val dmsHttpEngine: HttpClientEngineFactory<*> = OkHttp


internal actual fun dmsAppValues(appVersion: String): String? {
    val zone = TimeZone.getDefault()
    val offsetMinutes = zone.getOffset(System.currentTimeMillis()) / 60_000
    return buildJsonObject {
        put("Active", true)
        put("AppOS", "Android")
        put("AppOSVersion", Build.VERSION.RELEASE)
        put("AppName", "AndroidAPS")
        put("AppVersion", appVersion)
        put("AppReserveField1", "${Locale.getDefault().toLanguageTag()}|${zone.id}|$offsetMinutes")
        put("DeviceType", Build.MODEL)
        put("AutoSync", 0)
    }.toString()
}

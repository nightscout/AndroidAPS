package app.aaps.pump.diaconn.api

import android.content.Context
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.shared.impl.extensions.safeGetPackageInfo
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import java.util.UUID

/** The Diaconn cloud on Android, through Retrofit. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DiaconnRetrofitCloud(
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val context: Context,
    private val diaconnLogUploader: DiaconnLogUploader
) : DiaconnCloud {

    private fun api(): DiaconnApiService? = diaconnLogUploader.getRetrofitInstance()?.create(DiaconnApiService::class.java)

    override fun lastLogNumber(pumpUid: String, pumpVersion: String, incarnation: Int): Long? {
        val body = api()?.getPumpLastNo(pumpUid, pumpVersion, incarnation)?.execute()?.body()
        return if (body?.ok == true) body.info.pumplog_no else null
    }

    override fun upload(pumpUid: String, pumpVersion: String, incarnation: Int, logs: List<DiaconnCloudLog>, onFailed: () -> Unit) {
        val pumpLogDto = PumpLogDto(
            app_uid = appUid(),
            app_version = context.packageManager.safeGetPackageInfo(context.packageName, 0).versionName ?: "",
            pump_uid = pumpUid,
            pump_version = pumpVersion,
            incarnation_num = incarnation,
            pumplog_info = logs.map { PumpLog(pumplog_no = it.number, pumplog_wrapping_count = it.wrappingCount, pumplog_data = it.data, act_type = it.actType) }
        )
        try {
            api()?.uploadPumpLogs(pumpLogDto)?.enqueue(
                object : Callback<ApiResponse> {
                    override fun onResponse(call: Call<ApiResponse>, response: Response<ApiResponse>) {
                        if (response.body()?.ok == true) aapsLogger.debug(LTag.PUMPCOMM, "logs upload Success")
                    }

                    override fun onFailure(call: Call<ApiResponse>, t: Throwable) {
                        aapsLogger.error(LTag.PUMPCOMM, "api uploadPumpLogs failed", t)
                        onFailed()
                    }
                }
            )
        } catch (e: Exception) {
            aapsLogger.error("Unhandled exception", e)
        }
    }

    /** This app's id at the cloud, made at the first upload and kept. */
    private fun appUid(): String =
        preferences.get(DiaconnStringNonKey.AppUuid).ifEmpty { UUID.randomUUID().toString().also { preferences.put(DiaconnStringNonKey.AppUuid, it) } }
}

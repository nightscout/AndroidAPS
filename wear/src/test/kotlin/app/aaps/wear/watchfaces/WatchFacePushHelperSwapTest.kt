package app.aaps.wear.watchfaces

import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.wear.watchfacepush.WatchFacePushManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.keys.PushedWatchfaceId
import app.aaps.wear.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.atomic.AtomicInteger

/**
 * A change of the pushed face and a question to the Watch Face Push service at the same time.
 *
 * An update with another face puts the new package on the watch some seconds before the old one goes. A listing
 * in that time makes the service of a Galaxy Watch 5 remove the new face, and the update fails. So a listing must
 * wait until the update is done.
 *
 * The helper works only from API 36. The test runs on the SDK of the other wear tests and sets the API level of
 * the watch by hand, so it needs no other SDK. The embedded faces are in the assets of the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class WatchFacePushHelperSwapTest {

    private val rxBus: RxBus = mock()
    private val aapsLogger: AAPSLogger = AAPSLoggerTest()

    /** A watch that holds the Overview watchface and got the Custom watchface as the choice of the phone */
    private val sp: SP = mock<SP>().also {
        val stored = mapOf("wfpush_selected_face" to PushedWatchfaceId.CWF, "wfpush_synced_face" to "token-of-the-overview-face")
        whenever(it.getString(any<String>(), any())).thenAnswer { call -> stored[call.arguments[0]] ?: call.arguments[1] }
    }

    /** The service of the watch: it counts the listings, and an update goes on until the test lets it end */
    private class ServiceOfTheWatch : WatchFacePushManager {

        val listings = AtomicInteger()
        val updateStarted = CompletableDeferred<Unit>()
        val updateMayEnd = CompletableDeferred<Unit>()

        private val faceInSlot = WatchFacePushManager.WatchFaceDetails("slot", 1L, "app.watchfacepush.overview") { emptyList() }

        override suspend fun listWatchFaces(): WatchFacePushManager.ListWatchFacesResponse {
            listings.incrementAndGet()
            return WatchFacePushManager.ListWatchFacesResponse(listOf(faceInSlot), 0)
        }

        override suspend fun updateWatchFace(slotId: String, apkFd: ParcelFileDescriptor, validationToken: String): WatchFacePushManager.WatchFaceDetails {
            updateStarted.complete(Unit)
            updateMayEnd.await()
            return faceInSlot
        }

        override suspend fun addWatchFace(apkFd: ParcelFileDescriptor, validationToken: String): WatchFacePushManager.WatchFaceDetails = faceInSlot
        override suspend fun removeWatchFace(slotId: String) = Unit
        override suspend fun isWatchFaceActive(watchfacePackageName: String): Boolean = false
        override suspend fun setWatchFaceAsActive(slotId: String) = Unit
    }

    private val service = ServiceOfTheWatch()

    private fun sut(): WatchFacePushHelper =
        WatchFacePushHelper(RuntimeEnvironment.getApplication(), sp, rxBus, aapsLogger).also { it.managerFactory = { service } }

    @Before
    fun aWatchWithWatchFacePush() = ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 36)

    @After
    fun backToTheSdkOfTheTest() = ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 35)

    // Real threads and real time: the helper does its work on the IO dispatcher
    @Test
    fun `the status for the phone waits until a running face swap is done`() = runBlocking(Dispatchers.Default) {
        val helper = sut()
        assertThat(helper.isSupported()).isTrue()

        val swap = async { helper.installOrUpdate() }
        withTimeout(10_000) { service.updateStarted.await() }
        // The swap listed the faces one time, to find its slot, before it started the update
        assertThat(service.listings.get()).isEqualTo(1)

        // The preferences of a resend come in the middle of the swap
        val status = async { helper.reportStatusIfChanged() }
        val menu = async { helper.isFaceInstalled() }
        delay(500)
        assertThat(service.listings.get()).isEqualTo(1)
        assertThat(status.isCompleted).isFalse()
        assertThat(menu.isCompleted).isFalse()

        service.updateMayEnd.complete(Unit)
        withTimeout(10_000) {
            assertThat(swap.await()).isTrue()
            status.await()
            menu.await()
        }
        // After the swap: its own report to the phone, and the two that waited
        assertThat(service.listings.get()).isEqualTo(4)
    }
}

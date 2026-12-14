package app.aaps.plugins.sync.nsclientV3.services

import android.content.Intent
import android.os.IBinder
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringKey
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.NsIncomingDataProcessor
import app.aaps.plugins.sync.nsclientV3.NsWorkCounter
import app.aaps.plugins.sync.nsclientV3.compose.NSClientRepositoryImpl
import app.aaps.plugins.sync.nsclientV3.data.NSDeviceStatusHandler
import app.aaps.plugins.sync.nsclientV3.keys.NsclientBooleanKey
import app.aaps.plugins.sync.nsclientV3.ws.NsFrameHandler
import app.aaps.plugins.sync.nsclientV3.ws.NsSocket
import app.aaps.plugins.sync.nsclientV3.ws.NsSocketFactory
import app.aaps.plugins.sync.nsclientV3.ws.ServiceNsConnection
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class NSClientV3ServiceTest : TestBaseWithProfile() {

    @Mock lateinit var nsIncomingDataProcessor: NsIncomingDataProcessor
    @Mock lateinit var storeDataForDb: StoreDataForDb

    // notificationManager from TestBaseWithProfile
    @Mock lateinit var nsDeviceStatusHandler: NSDeviceStatusHandler
    @Mock lateinit var nsClientV3Plugin: NSClientV3Plugin

    @Mock lateinit var nsSocketFactory: NsSocketFactory
    @Mock lateinit var nsFrameHandler: NsFrameHandler

    private val nsWorkCounter = NsWorkCounter()

    private lateinit var nsClientMvvmRepository: NSClientRepositoryImpl
    private lateinit var sut: NSClientV3Service

    /** Every namespace URL the service asked for a socket, in order. */
    private val requestedUrls = mutableListOf<String>()

    // Service`s `wsConnected` property is a pass-through to ServiceNsConnection. A real one, not a
    // mock: it is a small object and the getter/setter round trip is the thing under test here.
    private lateinit var nsConnection: ServiceNsConnection

    @BeforeEach
    fun init() {
        nsClientMvvmRepository = NSClientRepositoryImpl(rxBus, aapsLogger)
        nsConnection = ServiceNsConnection(mock(), aapsLogger) { nsClientV3Plugin }
        // A fresh socket per call, the way the real factory behaves: the service closes a socket and
        // never reuses it.
        requestedUrls.clear()
        whenever(nsSocketFactory.create(any())).thenAnswer { invocation ->
            requestedUrls.add(invocation.arguments[0] as String)
            mock<NsSocket>()
        }
        sut = NSClientV3Service().also {
            it.aapsLogger = aapsLogger
            it.preferences = preferences
            it.fabricPrivacy = fabricPrivacy
            it.nsClientV3Plugin = nsClientV3Plugin
            it.config = config
            it.nsIncomingDataProcessor = nsIncomingDataProcessor
            it.storeDataForDb = storeDataForDb
            it.notificationManager = notificationManager
            it.nsDeviceStatusHandler = nsDeviceStatusHandler
            it.nsClientRepository = nsClientMvvmRepository
            it.nsSocketFactory = nsSocketFactory
            it.nsConnection = nsConnection
            it.nsFrameHandler = nsFrameHandler
            it.nsWorkCounter = nsWorkCounter
        }
    }

    @Test
    fun `initializeWebSockets does not create sockets when URL is empty`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("")

        sut.initializeWebSockets("Test")

        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
        assertThat(sut.wsConnected).isFalse()
    }

    @Test
    fun `initializeWebSockets creates storage socket when URL is valid and allowed`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(false)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")

        assertThat(sut.storageSocket).isNotNull()
        assertThat(sut.alarmSocket).isNull()
        sut.shutdownWebsockets()
    }

    @Test
    fun `initializeWebSockets creates both sockets when notifications enabled`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(false)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")

        assertThat(sut.storageSocket).isNotNull()
        assertThat(sut.alarmSocket).isNotNull()
        sut.shutdownWebsockets()
    }

    @Test
    fun `initializeWebSockets creates alarm socket when alarms enabled`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")

        assertThat(sut.storageSocket).isNotNull()
        assertThat(sut.alarmSocket).isNotNull()
        sut.shutdownWebsockets()
    }

    @Test
    fun `initializeWebSockets does nothing when no websocket is needed`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(false)

        sut.initializeWebSockets("Test")

        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
        assertThat(requestedUrls).isEmpty()
    }

    /** Client control turned off while the sockets are up: the next check must close them. */
    @Test
    fun `initializeWebSockets closes open sockets when no websocket is needed any more`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)
        sut.initializeWebSockets("First")
        val storage = sut.storageSocket
        val alarm = sut.alarmSocket
        assertThat(storage).isNotNull()
        assertThat(alarm).isNotNull()

        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(false)
        sut.initializeWebSockets("Second")

        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
        verify(storage!!).close()
        verify(alarm!!).close()
    }

    @Test
    fun `initializeWebSockets skips when storage socket already initialized`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(false)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("First")
        val firstSocket = sut.storageSocket
        assertThat(firstSocket).isNotNull()

        sut.initializeWebSockets("Second")

        assertThat(sut.storageSocket).isSameInstanceAs(firstSocket)
        val logs = nsClientMvvmRepository.logList.value
        assertThat(logs.any { it.action == "● WS" && it.text?.contains("already initialized, skip Second") ?: false }).isTrue()
        sut.shutdownWebsockets()
    }

    @Test
    fun `initializeWebSockets sends paused event when paused`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(true)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")

        val logs = nsClientMvvmRepository.logList.value
        assertThat(logs.any { it.action == "● WS" && it.text == "paused" }).isTrue()
        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
    }

    @Test
    fun `initializeWebSockets sends blocking reason when not allowed`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(false)
        whenever(nsClientV3Plugin.blockingReason).thenReturn("No network connection")

        sut.initializeWebSockets("Test")

        val logs = nsClientMvvmRepository.logList.value
        assertThat(logs.any { it.action == "● WS" && it.text == "No network connection" }).isTrue()
        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
    }

    @Test
    fun `initializeWebSockets normalizes URL by removing trailing slash`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("HTTP://SOMETHING/")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(false)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")

        assertThat(sut.storageSocket).isNotNull()
        // The URL the socket was actually asked for: lower cased, trailing slash gone, namespace
        // appended. Before the socket came from a factory this could only be checked as "not null".
        assertThat(requestedUrls).containsExactly("http://something/storage")
        sut.shutdownWebsockets()
    }

    @Test
    fun `shutdownWebsockets clears sockets and sets wsConnected to false`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")
        assertThat(sut.storageSocket).isNotNull()
        assertThat(sut.alarmSocket).isNotNull()

        sut.shutdownWebsockets()

        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
        assertThat(sut.wsConnected).isFalse()
    }

    @Test
    fun `shutdownWebsockets handles null sockets gracefully`() {
        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()

        sut.shutdownWebsockets()

        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
        assertThat(sut.wsConnected).isFalse()
    }

    @Test
    fun `shutdownWebsockets is idempotent when called twice after init`() {
        // stopService() now calls shutdownWebsockets() before unbind, and the service's
        // onDestroy will call it again — verify the second call is a safe no-op.
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("Test")
        assertThat(sut.storageSocket).isNotNull()
        assertThat(sut.alarmSocket).isNotNull()

        sut.shutdownWebsockets()
        sut.shutdownWebsockets()

        assertThat(sut.storageSocket).isNull()
        assertThat(sut.alarmSocket).isNull()
        assertThat(sut.wsConnected).isFalse()
    }

    @Test
    fun `initializeWebSockets after shutdown creates fresh socket with new URL`() {
        // Simulates the restartOnChange cycle: init → URL change → shutdown → init.
        // The "already initialized" guard must not block re-creation after a clean shutdown.
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(false)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://first")
        sut.initializeWebSockets("First")
        val firstSocket = sut.storageSocket
        assertThat(firstSocket).isNotNull()

        sut.shutdownWebsockets()
        assertThat(sut.storageSocket).isNull()

        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://second")
        sut.initializeWebSockets("Restart")

        assertThat(sut.storageSocket).isNotNull()
        assertThat(sut.storageSocket).isNotSameInstanceAs(firstSocket)
        sut.shutdownWebsockets()
    }

    @Test
    fun `initializeWebSockets called with serviceConnected reason skips when socket already up`() {
        // Mirrors the new safety-net call in NSClientV3Plugin.onServiceConnected:
        // when Android reuses an already-alive service on rebind, onCreate doesn't fire,
        // but onServiceConnected does. The guard must prevent a duplicate subscribe.
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAlarms)).thenReturn(false)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("onCreate")
        val originalSocket = sut.storageSocket
        assertThat(originalSocket).isNotNull()

        sut.initializeWebSockets("serviceConnected")

        assertThat(sut.storageSocket).isSameInstanceAs(originalSocket)
        val logs = nsClientMvvmRepository.logList.value
        assertThat(logs.any { it.action == "● WS" && it.text?.contains("already initialized, skip serviceConnected") ?: false }).isTrue()
        sut.shutdownWebsockets()
    }

    @Test
    fun `onBind returns LocalBinder`() {
        val intent = Intent()

        val binder = sut.onBind(intent)

        assertThat(binder).isNotNull()
        assertThat(binder).isInstanceOf(IBinder::class.java)
    }

    @Test
    fun `LocalBinder returns service instance`() {
        val intent = Intent()
        val binder = sut.onBind(intent) as NSClientV3Service.LocalBinder

        val serviceInstance = binder.serviceInstance

        assertThat(serviceInstance).isEqualTo(sut)
    }

    @Test
    fun `wsConnected is initially false`() {
        assertThat(sut.wsConnected).isFalse()
    }

    @Test
    fun `initializeWebSockets sends connect events`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)

        sut.initializeWebSockets("TestReason")

        val logs = nsClientMvvmRepository.logList.value
        assertThat(logs.any { it.action == "► WS" && it.text?.contains("do connect storage TestReason") ?: false }).isTrue()
        assertThat(logs.any { it.action == "► WS" && it.text?.contains("do connect alarm TestReason") ?: false }).isTrue()
        sut.shutdownWebsockets()
    }

    /**
     * The service holds its wake lock only while Nightscout work runs. A socket event is such work for as
     * long as its listener runs, and the count must be zero again after it.
     */
    @Test
    fun `a socket event counts as work while its listener runs`() {
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("http://something")
        whenever(nsClientV3Plugin.websocketNeeded).thenReturn(true)
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(false)
        whenever(nsClientV3Plugin.isAllowed).thenReturn(true)
        val socket = mock<NsSocket>()
        whenever(nsSocketFactory.create(any())).thenReturn(socket)
        var countInListener = -1
        doAnswer { countInListener = nsWorkCounter.count }.whenever(nsFrameHandler).onDataCreateUpdate(any())
        sut.initializeWebSockets("Test")
        val listener = argumentCaptor<(String) -> Unit>()
        verify(socket).on(eq("create"), listener.capture())

        listener.firstValue("{}")

        assertThat(countInListener).isEqualTo(1)
        assertThat(nsWorkCounter.count).isEqualTo(0)
        sut.shutdownWebsockets()
    }
}
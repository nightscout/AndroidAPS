package app.aaps.plugins.sync.nfcCommands

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class NfcControlActivityTest : TestBaseWithProfile() {
    private lateinit var pluginUnderTest: NfcCommandsPlugin
    private lateinit var nfcTagStore: NfcTagStore

    @BeforeEach
    fun setup() {
        nfcTagStore = NfcTagStore(TestNfcPreferences().preferences, aapsLogger)
        nfcTagStore.clearJustWrittenForTest()
        
        pluginUnderTest = NfcCommandsPlugin(
            aapsLogger = aapsLogger,
            rh = rh,
            preferences = preferences,
            nfcTagStore = nfcTagStore,
            constraintChecker = constraintsChecker,
            profileFunction = profileFunction,
            profileUtil = profileUtil,
            profileRepository = profileRepository,
            activePlugin = activePlugin,
            commandQueue = mock(),
            loop = mock(),
            dateUtil = dateUtil,
            persistenceLayer = mock(),
            decimalFormatter = decimalFormatter,
            configBuilder = mock(),
            rxBus = mock(),
            uel = mock(),
            masterActionExecutor = mock(),
            iobCobCalculator = iobCobCalculator,
            bolusProgressData = mock(),
            glucoseStatusProvider = mock(),
            sceneAutomationApi = mock(),
            sceneIconResolver = mock(),
            notificationManager = mock(),
            runtimeState = runtimeState,
            actionFactory = NfcActionFactory(
                aapsLogger = mock(),
                activePlugin = mock(),
                bolusProgressData = mock(),
                commandQueue = mock(),
                config = mock(),
                constraintChecker = mock(),
                dateUtil = mock(),
                decimalFormatter = mock(),
                glucoseStatusProvider = mock(),
                loop = mock(),
                persistenceLayer = mock(),
                preferences = mock(),
                profileFunction = mock(),
                profileRepository = mock(),
                profileUtil = mock(),
                rh = mock(),
                runtimeState = runtimeState,
                sceneAutomationApi = mock(),
                sceneIconResolver = mock(),
                smbSwitch = mock(),
                uel = mock(),
                masterActionExecutor = mock()
            ),
        )
        // The base class resolves the plugin name through the mocked rh when the plugin is enabled.
        // Since dev made an unresolved TextRef throw instead of answering with its own name, this
        // has to be stubbed or every test in this class dies in setup.
        doReturn("NFC Commands").whenever(rh).gs(CoreUiStrings.nfccommands)
        pluginUnderTest.setPluginEnabledBlocking(app.aaps.core.data.plugin.PluginType.SYNC, true)
        whenever(rh.gs(any<TextRef>())).thenReturn("Mock String")
        whenever(rh.gsNotLocalised(any<TextRef>())).thenReturn("Mock String")
    }

    private val runtimeState = NfcRuntimeState()

    private val fakeUid = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte())

    private fun process(intent: Intent?) = runBlocking { pluginUnderTest.processIntent(intent) }

    @Test
    fun `processIntent prepares execution when plugin enabled and tag registered`() {
        val uid = NfcTagStore.tagUidHex(fakeUid) ?: ""
        nfcTagStore.saveCreatedTag(NfcCreatedTag(uid, "My Tag", listOf("{\"code\":\"LOOP_STOP\"}"), 0L))
        val intent = createNfcIntent(mockNfcTag(fakeUid))

        val result = process(intent)

        assertThat(result).isInstanceOf(NfcPrepareResult.Ready::class.java)
        val ready = result as NfcPrepareResult.Ready
        assertThat(ready.tagUid).isEqualTo(uid)
    }

    @Test
    fun `processIntent does nothing when plugin disabled`() {
        pluginUnderTest.setPluginEnabledBlocking(app.aaps.core.data.plugin.PluginType.SYNC, false)
        whenever(rh.gs(any<TextRef>())).thenReturn("Disabled")

        val result = process(createNfcIntent(mockNfcTag(fakeUid)))

        assertThat(result).isInstanceOf(NfcPrepareResult.Error::class.java)
    }

    @Test
    fun `processIntent returns error when tag not registered`() {
        val intent = createNfcIntent(mockNfcTag(fakeUid))

        val result = process(intent)

        assertThat(result).isInstanceOf(NfcPrepareResult.Error::class.java)
    }

    @Test
    fun `processIntent returns error when intent is null`() {
        val result = process(null)

        assertThat(result).isInstanceOf(NfcPrepareResult.Error::class.java)
    }

    @Test
    fun `processIntent returns error when intent has no NFC Tag extra`() {
        val intent = createNfcIntent(nfcTag = null)

        val result = process(intent)

        assertThat(result).isInstanceOf(NfcPrepareResult.Error::class.java)
    }

    @Test
    fun `processIntent returns error when NDEF record MIME type does not match`() {
        val nfcTag = mockNfcTag(fakeUid)
        val record = mock<NdefRecord>()
        whenever(record.tnf).thenReturn(NdefRecord.TNF_MIME_MEDIA)
        whenever(record.type).thenReturn("text/plain".toByteArray(StandardCharsets.US_ASCII))
        whenever(record.payload).thenReturn(ByteArray(0))
        val message = mock<NdefMessage>()
        whenever(message.records).thenReturn(arrayOf(record))
        val intent = mock<Intent>()
        whenever(intent.action).thenReturn(NfcAdapter.ACTION_NDEF_DISCOVERED)
        @Suppress("DEPRECATION")
        whenever(intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)).thenReturn(arrayOf(message))
        @Suppress("DEPRECATION")
        whenever(intent.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG)).thenReturn(nfcTag)

        val result = process(intent)

        assertThat(result).isInstanceOf(NfcPrepareResult.Error::class.java)
    }

    @Test
    fun `processIntent works on TAG_DISCOVERED for registered UID`() {
        val uid = NfcTagStore.tagUidHex(fakeUid) ?: ""
        nfcTagStore.saveCreatedTag(NfcCreatedTag(uid, "My Tag", listOf("{\"code\":\"LOOP_STOP\"}"), 0L))

        val result = process(createTagDiscoveredIntent(mockNfcTag(fakeUid)))

        assertThat(result).isInstanceOf(NfcPrepareResult.Ready::class.java)
    }

    @Test
    fun `processIntent ignores just-written tag`() {
        val uid = NfcTagStore.tagUidHex(fakeUid) ?: ""
        nfcTagStore.markJustWritten(uid)

        val result = process(createNfcIntent(mockNfcTag(fakeUid)))

        assertThat(result).isInstanceOf(NfcPrepareResult.Error::class.java)
    }

    @Test
    fun `processIntent ignores an unregistered Libre sensor without a message`() {
        val result = process(createTagDiscoveredIntent(mockNfcTag(libreUid)))

        assertThat(result).isEqualTo(NfcPrepareResult.Error(""))
    }

    @Test
    fun `processIntent runs a registered old Libre sensor`() {
        val uid = NfcTagStore.tagUidHex(libreUid) ?: ""
        nfcTagStore.saveCreatedTag(NfcCreatedTag(uid, "Old sensor", listOf("{\"code\":\"LOOP_STOP\"}"), 0L))

        val result = process(createTagDiscoveredIntent(mockNfcTag(libreUid)))

        assertThat(result).isInstanceOf(NfcPrepareResult.Ready::class.java)
    }

    @Test
    fun `processIntent still reports an unregistered tag that is not a Libre sensor`() {
        val result = process(createTagDiscoveredIntent(mockNfcTag(fakeUid)))

        assertThat(result).isEqualTo(NfcPrepareResult.Error("Mock String"))
    }

    // ── helpers ────────────────────────────────────────────────────────────

    /** An ISO 15693 UID with the maker code of Libre 2 Plus and Libre 3, lowest byte first. */
    private val libreUid = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x7A, 0xE0.toByte())

    private fun mockNfcTag(uid: ByteArray): Tag {
        val tag = mock<Tag>()
        whenever(tag.id).thenReturn(uid)
        return tag
    }

    private fun createNfcIntent(nfcTag: Tag? = mockNfcTag(fakeUid)): Intent {
        val record = mock<NdefRecord>()
        whenever(record.tnf).thenReturn(NdefRecord.TNF_MIME_MEDIA)
        whenever(record.type).thenReturn(NfcTagStore.MIME_TYPE.toByteArray(StandardCharsets.US_ASCII))
        whenever(record.payload).thenReturn(ByteArray(0))
        val message = mock<NdefMessage>()
        whenever(message.records).thenReturn(arrayOf(record))
        val intent = mock<Intent>()
        whenever(intent.action).thenReturn(NfcAdapter.ACTION_NDEF_DISCOVERED)
        @Suppress("DEPRECATION")
        whenever(intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES))
            .thenReturn(arrayOf(message))
        @Suppress("DEPRECATION")
        whenever(intent.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG)).thenReturn(nfcTag)
        return intent
    }

    @Suppress("DEPRECATION")
    private fun createTagDiscoveredIntent(nfcTag: Tag? = mockNfcTag(fakeUid)): Intent {
        val intent = mock<Intent>()
        whenever(intent.action).thenReturn(NfcAdapter.ACTION_TAG_DISCOVERED)
        whenever(intent.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG)).thenReturn(nfcTag)
        return intent
    }
}

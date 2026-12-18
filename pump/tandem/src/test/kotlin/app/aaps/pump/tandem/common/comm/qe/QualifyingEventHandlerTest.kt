package app.aaps.pump.tandem.common.comm.qe

import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.data.defs.QualifyingEventsFilter
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.events.EventDatabaseAddQEData
import app.aaps.pump.tandem.common.events.EventHandleQualifyingEvent
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QualifyingEventHandlerTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var aapsSchedulers: AapsSchedulers
    @Mock lateinit var preferences: Preferences

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var handler: QualifyingEventHandler

    @BeforeEach
    fun setUp() {
        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL
        handler = QualifyingEventHandler(pumpStatus, rxBus, aapsLogger, aapsSchedulers, preferences)
        useFilter(QualifyingEventsFilter.ALL)
    }

    private fun useFilter(filter: QualifyingEventsFilter) {
        whenever(preferences.get(TandemStringPreferenceKey.QualifyingEventsFilterPref)).thenReturn(filter.name)
    }

    private fun entity(name: String, time: Long = 1000L) = TandemQualifyingEventEntity(pumpSerial = SERIAL.toInt(), dateTime = time, name = name)

    @Test
    fun `events from the pump are sent to the database with serial and time`() {
        handler.handleEventReceivedFromPump(
            EventHandleQualifyingEvent(events = linkedSetOf(QualifyingEvent.BOLUS_CHANGE, QualifyingEvent.BATTERY), dateTime = 5555L)
        )

        val captor = argumentCaptor<Event>()
        verify(rxBus).send(captor.capture())
        val stored = (captor.firstValue as EventDatabaseAddQEData).eventEntities
        assertThat(stored.map { it.name }).containsExactly("BOLUS_CHANGE", "BATTERY")
        assertThat(stored.map { it.pumpSerial }.toSet()).containsExactly(SERIAL.toInt())
        assertThat(stored.map { it.dateTime }.toSet()).containsExactly(5555L)
        assertThat(pumpStatus.semaphoreEvents).isTrue()
    }

    @Test
    fun `an empty event set sends an empty list`() {
        handler.handleEventReceivedFromPump(EventHandleQualifyingEvent(events = emptySet(), dateTime = 1L))

        val captor = argumentCaptor<Event>()
        verify(rxBus).send(captor.capture())
        assertThat((captor.firstValue as EventDatabaseAddQEData).eventEntities).isEmpty()
    }

    @Test
    fun `the filter ALL keeps every event`() {
        val items = listOf(entity("BG"), entity("HEARTBEAT"), entity("ALARM"), entity("NOT_AN_EVENT"))
        assertThat(handler.filterQualifyingEvents(items)).isEqualTo(items)
    }

    @Test
    fun `the AAPS filter keeps only relevant events`() {
        useFilter(QualifyingEventsFilter.AAPS_RELEVANT)
        val alarm = entity("ALARM")
        val basal = entity("BASAL_CHANGE")
        val items = listOf(entity("BG"), alarm, entity("HEARTBEAT"), basal, entity("CONTROL_IQ_INFO"))

        assertThat(handler.filterQualifyingEvents(items)).containsExactly(alarm, basal).inOrder()
    }

    @Test
    fun `old event names from the database are still known`() {
        val suspend = entity("SUSPEND_COMM")
        val segment = entity("ACTIVE_SEGMENT_CHANGE")
        assertThat(handler.filterEvents(listOf(suspend, segment))).containsExactly(suspend, segment)
    }

    @Test
    fun `unknown event names are dropped by the AAPS filter`() {
        assertThat(handler.filterEvents(listOf(entity("NOT_AN_EVENT")))).isEmpty()
    }

    @Test
    fun `delivery, alarm and settings events are relevant`() {
        listOf(
            QualifyingEvent.ALERT, QualifyingEvent.ALARM, QualifyingEvent.REMINDER, QualifyingEvent.MALFUNCTION,
            QualifyingEvent.PUMP_SUSPEND, QualifyingEvent.PUMP_RESUME, QualifyingEvent.PUMP_RESET,
            QualifyingEvent.PUMP_COMMUNICATIONS_SUSPENDED, QualifyingEvent.BASAL_CHANGE, QualifyingEvent.BOLUS_CHANGE,
            QualifyingEvent.PROFILE_CHANGE, QualifyingEvent.ACTIVE_PROFILE_SEGMENT_CHANGE, QualifyingEvent.BOLUS_PERMISSION_REVOKED,
            QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.TIME_CHANGE, QualifyingEvent.BATTERY,
            QualifyingEvent.REMAINING_INSULIN, QualifyingEvent.GLOBAL_PUMP_SETTINGS
        ).forEach { assertWithMessage(it.name).that(handler.isAapsRelevant(it)).isTrue() }
    }

    @Test
    fun `CGM, Control-IQ and status events are not relevant`() {
        listOf(
            QualifyingEvent.CGM_ALERT, QualifyingEvent.BG, QualifyingEvent.CGM_CHANGE, QualifyingEvent.BASAL_IQ_STATUS,
            QualifyingEvent.BASAL_IQ, QualifyingEvent.CONTROL_IQ_INFO, QualifyingEvent.CONTROL_IQ_SLEEP,
            QualifyingEvent.IOB_CHANGE, QualifyingEvent.EXTENDED_BOLUS_CHANGE, QualifyingEvent.SNOOZE_STATUS,
            QualifyingEvent.PUMPING_STATUS, QualifyingEvent.HEARTBEAT
        ).forEach { assertWithMessage(it.name).that(handler.isAapsRelevant(it)).isFalse() }
    }

    @Test
    fun `a limit of 0 gives all events`() {
        val items = (1..20).map { entity("ALARM", it.toLong()) }
        assertThat(handler.filterQualifyingEventsAndLimit(items, 0)).hasSize(20)
    }

    @Test
    fun `a limit with less events than 15 gives all events`() {
        val items = (1..15).map { entity("ALARM", it.toLong()) }
        assertThat(handler.filterQualifyingEventsAndLimit(items, 15)).hasSize(15)
    }

    @Test
    fun `a limit gives at most that number of events`() {
        val items = (1..20).map { entity("ALARM", it.toLong()) }
        assertThat(handler.filterQualifyingEventsAndLimit(items, 15)).hasSize(15)
        assertThat(handler.filterQualifyingEventsAndLimit(items, 5)).hasSize(5)
    }

    companion object {

        private const val SERIAL = 1234567L
    }
}

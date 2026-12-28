package app.aaps.pump.tandem.common.comm.history

import android.content.Context
import android.icu.util.GregorianCalendar
import androidx.annotation.VisibleForTesting
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.tandem.common.comm.ui.TandemUICommunication
import app.aaps.pump.tandem.common.data.history.HistoryRange
import app.aaps.pump.tandem.common.data.history.HistoryRequestInfo
import app.aaps.pump.tandem.common.data.history.HistorySummaryDto
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnector
import app.aaps.pump.tandem.common.driver.tandemUiDataStore
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.TandemMobiPluginVersion
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.UnknownHistoryLog
import dev.zacsweers.metro.AppScope
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.stream.Collectors
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.runBlocking
import kotlin.collections.mutableListOf

/*
    How this works:
    FIRST READ
    - on first read we get min, max (HistoryLogStatusRequest) and create HistorySummary and save it
    - we start retreiving data: we will retrieve 5 x 200 = 1000 records per reading
                                            (reading will be done together with status every 5 minutes)
    - once reading is done we create HistoryRange and add it to missed range

    MAIN RULE
    - when we get data that surpasses 44 days we modify missedRanges and modifiedStartRecord

    SUBSEQUENT READS
    - read min, max (HistoryLogStatusRequest) and check if new records there
    - NO: read missedRanges and read next 1000 items
    - YES: read new data, and remaining range is used to read old data, if there is more than
            1000 new records add new missedRange or modify the current one

    - missedRanges need to be updated regularly...

 */

@SingleIn(AppScope::class)
@Inject
class HistoryRetriever(
    val pumpStatus: TandemPumpStatus,
    val tandemPumpConnector: TandemPumpConnector,
    val aapsLogger: AAPSLogger,
    val pumpUtil: TandemPumpUtil,
    val preferences: Preferences,
    val rxBus: RxBus,
    var context: Context,
    val dbDataHandler: DbDataHandler,
    val uiInteraction: UiInteraction,
    val notificationManager: NotificationManager,
    val historyPostProcessor: HistoryPostProcessor
) {

    var historyPrefix = ""


    companion object  {
        const val RECORDS_RETRIEVAL_AMOUNT = 1000  // how many record we retrieve in one go
        const val CHUNK_SIZE = 200 // how many records on each call
        const val HISTORY_LIMIT_IN_DAYS = 44 // how many day of history we are getting
        const val SHORT_RECORDS_RETRIEVAL_AMOUNT = 20 // for short readings we get last x entries only
        const val WATCHDOG_TIMEOUT_MS = 30_000L // abort if no history progress/messages for this long
        val TAG = LTag.PUMPCOMM
        const val DEBUG_HISTORY = false // keep this to false, unless there is some history issue
    }

    private var maxDateTimeInSec: Int = 0
    @Volatile private var historySummaryDto : HistorySummaryDto? = null
    @Volatile private var currentRequest: HistoryRequestInfo?  = null
    private var listOfRequests = ArrayDeque<HistoryRequestInfo>()
    private var listOfMissingItemsInChunk = ArrayDeque<HistoryRequestInfo>()
    @Volatile private var downloadRunning = false
    private var listOfReturnedItems = mutableListOf<HistoryLog>()

    // added
    lateinit var communication: TandemUICommunication

    var progressAllItems = 1000  // how many items we will retrieve
    var progressPreviousChunksItems = 0 // how many were retrieved in previous chunk run
    var progressCurrentChunk = 0 // how many were retrieved in current chunk run
    var knownLogItemsCount = 0 // how many of log items were not of Unknown type

    var silentDownload = false // silent download is for retrieval of last 40 items (for bolus and TBR actions)


    init {
        historyPrefix = if (DEBUG_HISTORY) "HST: " else ""
        historyPostProcessor.setupHistoryPostProcessor(DEBUG_HISTORY)
    }

    fun downloadHistory(): Boolean {

        communication = TandemUICommunication(dataStore = tandemUiDataStore,
                                              pumpStatus = pumpStatus,
                                              aapsLogger= aapsLogger,
                                              uiInteraction = uiInteraction,
                                              preferences = preferences,
                                              notificationManager = notificationManager)

        communication.historyRetriever = this
        this.communication.tandemPumpCommunicationManager = tandemPumpConnector.getCommunicationManager()

        this.silentDownload = false
        val startTime = System.currentTimeMillis()
        val timeoutTime = startTime + ( 60 * 60 * 1000 )
        resetProgress(1000)
        downloadRunning = true
        startDataRetrieval()

        // Progress watchdog: every message the per-download TandemUICommunication receives counts
        // as progress. A stalled stream (RF drop mid-chunk, or a misrouted response that a stale
        // listener instance dropped - both observed 2026-08-31/09-01) previously wedged this loop,
        // and with it the whole CommandExecutor, for the full 60-min timeout. Un-wedge after
        // WATCHDOG_TIMEOUT_MS of no messages instead.
        var lastMessageCount = -1
        var lastProgressMs = System.currentTimeMillis()
        var firstMessageAtMs = -1L
        var loopCount = 0
        aapsLogger.info(TAG, "${historyPrefix}history watchdog: ${WATCHDOG_TIMEOUT_MS / 1000}s without messages aborts, overall timeout ${(timeoutTime - startTime) / 60_000}min")

        while (downloadRunning) {
            aapsLogger.debug("${historyPrefix}download running")
            pumpUtil.sleepSeconds(5)
            loopCount++

            if (communication.messageCount != lastMessageCount) {
                if (firstMessageAtMs < 0L) {
                    firstMessageAtMs = System.currentTimeMillis()
                    aapsLogger.info(TAG, "${historyPrefix}first message after ${firstMessageAtMs - startTime}ms (count=${communication.messageCount})")
                }
                lastMessageCount = communication.messageCount
                lastProgressMs = System.currentTimeMillis()
                if (loopCount % 12 == 0) {
                    aapsLogger.info(TAG, "${historyPrefix}progress: messages=$lastMessageCount, elapsed=${System.currentTimeMillis() - startTime}ms")
                }
            } else if (System.currentTimeMillis() - lastProgressMs > WATCHDOG_TIMEOUT_MS) {
                aapsLogger.error(TAG, "${historyPrefix}No messages received for ${WATCHDOG_TIMEOUT_MS / 1000}s (messages=$lastMessageCount) - aborting history download.")
                downloadRunning = false
                this.communication.tandemPumpCommunicationManager = null
                currentRequest = null
                setSemaphore()
                endProgress()
                return false
            }

            if (timeoutTime < System.currentTimeMillis()) {
                if (communication.messageCount==0) {
                    aapsLogger.error(TAG, "[History] Timeout reached while trying to read history, with no messages read.")
                    this.communication.tandemPumpCommunicationManager = null
                    return false
                } else {
                    aapsLogger.error(TAG, "[History] Timeout reached while trying to read history, with ${communication.messageCount} messages read.")
                    downloadRunning = false
                    this.communication.tandemPumpCommunicationManager = null
                    return false
                }
            }
        }

        this.communication.tandemPumpCommunicationManager = null

        setSemaphore()
        endProgress()

        var diffTime = System.currentTimeMillis() - startTime
        diffTime /= 1000

        aapsLogger.info(TAG, "${historyPrefix}Download finished in $diffTime seconds.")

        if (DEBUG_HISTORY)
            dbDataHandler.databaseStatistics() 

        return true
    }


    private fun setSemaphore() {
        aapsLogger.debug("setSemaphore: knownItems=$knownLogItemsCount")

        if (knownLogItemsCount>0) {
            if (!pumpStatus.semaphoreHistory) {
                pumpStatus.semaphoreHistory = true
            }
        }
    }

    // this is not used at the moment, but might be needed in the future
    // fun downloadHistoryRecentItems(): MutableList<HistoryLog> {
    //
    //     communication = TandemUICommunication(dataStore = tandemUiDataStore,
    //                                           pumpStatus = pumpStatus,
    //                                           aapsLogger= aapsLogger,
    //                                           uiInteraction = uiInteraction,
    //                                           preferences = preferences,
    //                                           notificationManager = notificationManager)
    //
    //     communication.historyRetriever = this
    //     this.communication.tandemPumpCommunicationManager = tandemPumpConnector.getCommunicationManager()
    //
    //     this.silentDownload = true
    //     val startTime = System.currentTimeMillis()
    //     resetProgress(1000)
    //     downloadRunning = true
    //     startDataRetrieval()
    //
    //     // Same progress watchdog as downloadHistory(): this loop previously had NO timeout at
    //     // all, so a stalled silent download wedged the CommandExecutor indefinitely.
    //     var lastMessageCount = -1
    //     var lastProgressMs = System.currentTimeMillis()
    //     var firstMessageAtMs = -1L
    //     var loopCount = 0
    //     aapsLogger.info(TAG, "${historyPrefix}silent download watchdog: ${WATCHDOG_TIMEOUT_MS / 1000}s without messages aborts")
    //
    //     while(downloadRunning) {
    //         aapsLogger.debug("${historyPrefix}download running")
    //         pumpUtil.sleepSeconds(5)
    //         loopCount++
    //
    //         if (communication.messageCount != lastMessageCount) {
    //             if (firstMessageAtMs < 0L) {
    //                 firstMessageAtMs = System.currentTimeMillis()
    //                 aapsLogger.info(TAG, "${historyPrefix}silent download first message after ${firstMessageAtMs - startTime}ms (count=${communication.messageCount})")
    //             }
    //             lastMessageCount = communication.messageCount
    //             lastProgressMs = System.currentTimeMillis()
    //             if (loopCount % 12 == 0) {
    //                 aapsLogger.info(TAG, "${historyPrefix}silent download progress: messages=$lastMessageCount, elapsed=${System.currentTimeMillis() - startTime}ms")
    //             }
    //         } else if (System.currentTimeMillis() - lastProgressMs > WATCHDOG_TIMEOUT_MS) {
    //             aapsLogger.error(TAG, "${historyPrefix}Silent download: no messages received for ${WATCHDOG_TIMEOUT_MS / 1000}s (messages=$lastMessageCount) - aborting.")
    //             downloadRunning = false
    //             this.communication.tandemPumpCommunicationManager = null
    //             currentRequest = null
    //             setSemaphore()
    //             endProgress()
    //             return mutableListOf()
    //         }
    //     }
    //
    //     this.communication.tandemPumpCommunicationManager = null
    //
    //     setSemaphore()
    //     endProgress()
    //
    //     var diffTime = System.currentTimeMillis() - startTime
    //     diffTime /= 1000
    //
    //     aapsLogger.info(TAG, "${historyPrefix}Short Download finished in $diffTime seconds.")
    //
    //
    //     return listOfReturnedItems
    // }


    private fun resetProgress(itemsToRetrive: Int?) {
        if (itemsToRetrive!=null) {
            progressAllItems = itemsToRetrive
        }
        progressPreviousChunksItems = 0
        progressCurrentChunk = 0
        knownLogItemsCount = 0
    }

    private fun startProgress() {
        if (!silentDownload) {
            pumpUtil.currentCommand = PumpCommandType.GetHistoryWithParameters
        }
    }

    private fun endProgress() {
        pumpUtil.currentCommand = null
        pumpUtil.driverStatus = PumpDriverState.Connected
        resetProgress(1000)
        pumpUtil.historyProgress = null
    }

    private fun updateRetrievalProgress() {
        val currentProgress = this.progressCurrentChunk + progressPreviousChunksItems
        val currentProgressString = "${currentProgress}/${this.progressAllItems}"

        if (!silentDownload) {
            pumpUtil.historyProgress = "($currentProgressString)"
        }
    }

    private fun startDataRetrieval()  {
        listOfRequests.clear()
        listOfMissingItemsInChunk.clear()
        currentRequest = null

        val summaryData = preferences.get(TandemStringNonPreferenceKey.HistorySummaryData)
        if (summaryData.isNotBlank()) {
            historySummaryDto = pumpUtil.gsonRegular.fromJson(summaryData, HistorySummaryDto::class.java)
            if (historySummaryDto!=null && historySummaryDto!!.serialNumber==0) {
                historySummaryDto!!.serialNumber = pumpStatus.serialNumber.toInt()
            }
            aapsLogger.debug(TAG, "${historyPrefix}Loaded Summary: $historySummaryDto")
        }

        val gc = GregorianCalendar()
        gc.add(GregorianCalendar.DAY_OF_YEAR, -1*HISTORY_LIMIT_IN_DAYS)

        // pump stores time in seconds from 1st Jan 2008
        val timeFromDate =  gc.timeInMillis/1000 - Dates.JANUARY_1_2008_UNIX_EPOCH

        maxDateTimeInSec = timeFromDate.toInt()

        startProgress()

        communication.sendCommand(HistoryLogStatusRequest())

    }


    fun receivedStatus(message: HistoryLogStatusResponse) {

        aapsLogger.debug(TAG, "${historyPrefix}Got LogStatusResponse: $message")

        if (historySummaryDto==null) {

            aapsLogger.debug(TAG, "${historyPrefix}First read, creating DTO")

            val remainingRange = HistoryRange(message.firstSequenceNum,
                                              message.lastSequenceNum-RECORDS_RETRIEVAL_AMOUNT)

            historySummaryDto = HistorySummaryDto(serialNumber = pumpStatus.serialNumber.toInt(),
                                                  startRecord = message.firstSequenceNum,
                                                  lastRecord = message.lastSequenceNum,
                                                  modifiedStartRecord = message.firstSequenceNum,
                                                  missedRanges = arrayListOf(remainingRange)
            )

            var firstRec = message.lastSequenceNum-RECORDS_RETRIEVAL_AMOUNT

            if (firstRec<0) {
                firstRec = 0
            }

            // get last 1000 records
            listOfRequests.addAll(prepareChunks(startRange = firstRec, endRange = message.lastSequenceNum,
                                                newHistory = true))

            // - on first read we get min, max (HistoryLogStatusRequest) and create HistorySummary and save it
            // - we start retreiving data: we will retrieve 5 x 200 = 1000 records per reading
            //     (reading will be done together with status every 5 minutes)
            // - once reading is done we create HistoryRange and add it to missed range

        } else {

            // if (silentDownload) {
            //     prepareForShortHistoryReading(message)
            // } else {
            //     prepareForFullHistoryReading(message)
            // }
            prepareForFullHistoryReading(message)

            historySummaryDto!!.lastRecord = message.lastSequenceNum

            // SUBSEQUENT READS
            //     - read min, max (HistoryLogStatusRequest) and check if new records there
            // - NO: read missedRanges and read next 1000 items
            // - YES: read new data, and remaining range is used to read old data, if there is more than
            // 1000 new records add new missedRange or modify the current one

        }

        historySummaryDto!!.activeProcessing.addAll(listOfRequests)
        saveSummary()

        resetProgress(howManyItemsInNextChunks(listOfRequests))

        aapsLogger.info(TAG, "${historyPrefix}List Of Requests: ${pumpUtil.gsonRegular.toJson(listOfRequests)}")

        if (listOfRequests.isEmpty()) {
            aapsLogger.info(TAG, "${historyPrefix}There is no new records to retrieve")
            this.downloadRunning = false
        } else {
            aapsLogger.info(TAG, "${historyPrefix}Start first retrieval (listOfRequests=${listOfRequests.size})")
            // start reading
            executeNextLogGet(listOfRequests)
        }
    }


    private fun prepareForFullHistoryReading(message: HistoryLogStatusResponse) {
        aapsLogger.debug(TAG, "${historyPrefix}Non-First read - Full Reading")

        val diff = message.lastSequenceNum - historySummaryDto!!.lastRecord

        if (diff==0L) {
            aapsLogger.debug(TAG, "${historyPrefix}Non-First read: No new records.")
            // no new records
            listOfRequests.addAll(getNextChunks(RECORDS_RETRIEVAL_AMOUNT))
        } else if (diff<RECORDS_RETRIEVAL_AMOUNT) {
            aapsLogger.debug(TAG, "${historyPrefix}Non-First read: Less than $RECORDS_RETRIEVAL_AMOUNT new records.")
            // less than 1000 new records
            listOfRequests.addAll(prepareChunks(startRange = historySummaryDto!!.lastRecord+1,
                                                endRange = message.lastSequenceNum,
                                                newHistory = true))

            val howMuchToGet = RECORDS_RETRIEVAL_AMOUNT - diff

            // take something from missedRanges and update missed Ranger
            listOfRequests.addAll(getNextChunks(howMuchToGet.toInt()))

        } else {
            aapsLogger.debug(TAG, "${historyPrefix}Non-First read: We have more than $RECORDS_RETRIEVAL_AMOUNT new records.")
            listOfRequests.addAll(prepareChunks(message.lastSequenceNum-RECORDS_RETRIEVAL_AMOUNT,
                                                message.lastSequenceNum, true))

            val remainingRange = HistoryRange(historySummaryDto!!.lastRecord+1,
                                              message.lastSequenceNum-RECORDS_RETRIEVAL_AMOUNT, true)

            // set remaining into missedRanges
            historySummaryDto!!.missedRanges.add(remainingRange)
        }
    }


    // private fun prepareForShortHistoryReading(message: HistoryLogStatusResponse) {
    //
    //     aapsLogger.debug(TAG, "${historyPrefix}Non-First read - Short Reading")
    //
    //     val diff = message.lastSequenceNum - historySummaryDto!!.lastRecord
    //
    //     if (diff==0L) {
    //         aapsLogger.debug(TAG, "${historyPrefix}Non-First Short read: No new records.")
    //         // no new records
    //     } else if (diff<SHORT_RECORDS_RETRIEVAL_AMOUNT) {
    //         aapsLogger.debug(TAG, "${historyPrefix}Non-First Short read: Less than $SHORT_RECORDS_RETRIEVAL_AMOUNT new records.")
    //         // less than 1000 new records
    //         listOfRequests.addAll(prepareChunks(startRange = historySummaryDto!!.lastRecord+1,
    //                                             endRange = message.lastSequenceNum,
    //                                             newHistory = true))
    //     } else {
    //         aapsLogger.debug(TAG, "${historyPrefix}Non-First Short read: We have more than $SHORT_RECORDS_RETRIEVAL_AMOUNT new records.")
    //         listOfRequests.addAll(prepareChunks(startRange = message.lastSequenceNum-SHORT_RECORDS_RETRIEVAL_AMOUNT,
    //                                             endRange = message.lastSequenceNum,
    //                                             newHistory = true))
    //
    //         val remainingRange = HistoryRange(historySummaryDto!!.lastRecord+1,
    //                                           message.lastSequenceNum-SHORT_RECORDS_RETRIEVAL_AMOUNT, newHistory = true)
    //
    //         // set remaining into missedRanges
    //         historySummaryDto!!.missedRanges.add(remainingRange)
    //     }
    // }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun getNextChunks(howManyEntriesDoWeNeed: Int): MutableList<HistoryRequestInfo> {

        aapsLogger.debug(TAG, "${historyPrefix}getNextChunks (howManyEntriesDoWeNeed=$howManyEntriesDoWeNeed)")

        val newChunks: MutableList<HistoryRequestInfo> = mutableListOf()

        if (historySummaryDto!!.missedRanges.isEmpty() && historySummaryDto!!.activeProcessing.isEmpty()) {
            aapsLogger.debug(TAG, "${historyPrefix}getNextChunks: No missed ranges found.")
            return newChunks
        }

        // if we have some activeProcessing records we need to re-add them into missed ranges
        if (historySummaryDto!!.activeProcessing.isNotEmpty()) {
            val missedRangesFromActiveProcessing = getMissedRangesFromActiveProcessing()
            historySummaryDto!!.missedRanges.addAll(missedRangesFromActiveProcessing)
        }

        var finished = false

        while(!finished) {

            val newestRange: HistoryRange? = getNewestRange()

            if (newestRange==null) {
                finished = true
            } else {

                val itemsCount = howManyItemsInNextChunks(newChunks)

                aapsLogger.debug(TAG, "${historyPrefix}How Many Items In Next Chunks: $itemsCount")

                if (itemsCount<howManyEntriesDoWeNeed) {

                    val needed = howManyEntriesDoWeNeed - itemsCount

                    val newestChuckAmount: Int = newestRange.getItemAmount()

                    aapsLogger.debug(TAG, "${historyPrefix}Newest Range: $newestRange")

                    if (newestChuckAmount<needed) {
                        newChunks.addAll(prepareChunksFromRange(newestRange))
                        //finished = true
                    } else if (newestChuckAmount==needed) {
                        newChunks.addAll(prepareChunksFromRange(newestRange))
                        finished = true
                    } else {
                        val usePartOfChunk = usePartOfChunk(needed, newestRange)
                        aapsLogger.debug(TAG, "${historyPrefix}Too big chunk found. Use Part of Chunk: $usePartOfChunk")
                        newChunks.addAll(prepareChunksFromRange(usePartOfChunk))
                        finished = true
                    }

                } else if (itemsCount==howManyEntriesDoWeNeed) {
                    finished = true
                }
            }
        }

        aapsLogger.debug(TAG, "${historyPrefix}getNextChunks: New Chunks Found: $newChunks")

        return newChunks

    }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun usePartOfChunk(needed: Int, inputRange: HistoryRange): HistoryRange {
        val newMissedRange = HistoryRange(start = inputRange.start,
                                          end = inputRange.end-needed,
                                          newHistory = inputRange.newHistory)
        this.historySummaryDto!!.missedRanges.add(newMissedRange)

        aapsLogger.debug(TAG, "${historyPrefix}New Missed Range: $newMissedRange")

        val newSelectedRange = HistoryRange(start = inputRange.end-needed+1,
                                            end = inputRange.end,
                                            newHistory = inputRange.newHistory)

        aapsLogger.debug(TAG, "${historyPrefix}Returned Range: $newSelectedRange")

        return newSelectedRange
    }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun getMissedRangesFromActiveProcessing(): List<HistoryRange> {
        val historyRangeList = this.historySummaryDto!!.activeProcessing.stream()
            .map { item -> HistoryRange(start = item.startSequence,
                                        end = item.endSequence,
                                        newHistory = item.newHistory) }
            .collect(Collectors.toList())

        this.historySummaryDto!!.activeProcessing.clear()

        return historyRangeList
    }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun howManyItemsInNextChunks(list: MutableList<HistoryRequestInfo>) : Int {
        var countItems = 0
        list.stream().forEach{item -> countItems += item.numberOfLogs }
        aapsLogger.debug(TAG, "${historyPrefix}howManyItemsInNextChunks: $countItems")
        return countItems
    }

    private fun debugSummary() {
        //aapsLogger.debug(TAG, "${historyPrefix}Summary: active=${historySummaryDto!!.activeProcessing.size}, missed=${historySummaryDto!!.missedRanges.size}")
    }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun getNewestRange(): HistoryRange? {
        if (this.historySummaryDto!!.missedRanges.isEmpty()) {
            aapsLogger.debug(TAG, "${historyPrefix}getNewestChunk: No missed ranges found.")
            return null
        } else if (this.historySummaryDto!!.missedRanges.size==1) {
            aapsLogger.debug(TAG, "${historyPrefix}getNewestChunk: One missed range found.")
            val selectedRange = this.historySummaryDto!!.missedRanges[0]
            this.historySummaryDto!!.missedRanges.removeAt(0)
            return selectedRange
        } else {
            var selectedRange : HistoryRange? = null
            for (missedRange in this.historySummaryDto!!.missedRanges) {
                if (selectedRange==null) {
                    selectedRange = missedRange
                } else {
                    if (missedRange.end > selectedRange.end) {
                        selectedRange = missedRange
                    }
                }
            }
            this.historySummaryDto!!.missedRanges.remove(selectedRange)
            aapsLogger.debug(TAG, "${historyPrefix}getNewestChunk: One of many missed ranges found: $selectedRange")
            return selectedRange
        }
    }


    private fun prepareChunksFromRange(historyRange: HistoryRange): MutableList<HistoryRequestInfo> {
        return prepareChunks(startRange = historyRange.start,
                             endRange = historyRange.end,
                             newHistory = historyRange.newHistory)
    }


    private fun prepareChunks(startRange: Long, endRange: Long, newHistory: Boolean): MutableList<HistoryRequestInfo> {
        aapsLogger.debug(TAG, "${historyPrefix}prepareChunks: Start range: $startRange and End range : $endRange")

        var currentEnd = endRange
        val chunksList: MutableList<HistoryRequestInfo> = mutableListOf()

        // >= : a range of one record (start == end) is one chunk too, or that record is never read
        while (currentEnd >= startRange) {
            var currentStart = currentEnd - CHUNK_SIZE +1

            if (currentStart<startRange) {
                currentStart = startRange
            }

            chunksList.add(HistoryRequestInfo(startSequence=currentStart,
                                              endSequence = currentEnd,
                                              newHistory = newHistory))

            currentEnd -= CHUNK_SIZE
        }

        return chunksList
    }


    private fun saveSummary() {
        //aapsLogger.debug(TAG, "${historyPrefix}Save Summary: $historySummaryDto")
        preferences.put(TandemStringNonPreferenceKey.HistorySummaryData, this.pumpUtil.gsonRegular.toJson(this.historySummaryDto))
        debugSummary()
    }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun executeNextLogGet(queue: ArrayDeque<HistoryRequestInfo>) {
        currentRequest = queue.removeFirst()
        aapsLogger.info(TAG, "${historyPrefix}executeNextLogGet (start=${currentRequest!!.startSequence}, end=${currentRequest!!.endSequence}, count=${currentRequest!!.numberOfLogs})")
        val req = HistoryLogRequest(currentRequest!!.endSequence, currentRequest!!.numberOfLogs)
        this.communication.sendCommand(req)
    }


    fun receivedLogStreamResponse(message: HistoryLogStreamResponse) {

        aapsLogger.debug(TAG, "${historyPrefix}Received from Stream: numberOfHistoryLogs=${message.numberOfHistoryLogs}, streamId=${message.streamId}, historyLogsSize=${message.historyLogs.size} ")

        this.currentRequest!!.addLogs(message.historyLogs)

        this.progressCurrentChunk = currentRequest!!.historyLogMap.size

        updateRetrievalProgress()

        if (this.currentRequest!!.chunkComplete()) {
            processChunkComplete()
            return
        }

    }


    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun processChunkComplete() {

        aapsLogger.debug(TAG, "${historyPrefix}processChunkComplete: ${currentRequest!!.historyLogMap.size}")

        if (this.currentRequest!!.chunkHasAllItems()) {
            aapsLogger.info(TAG, "${historyPrefix}Chunk Has All Items: ${currentRequest!!.historyLogMap.size}")
        } else {
            aapsLogger.warn(TAG, "${historyPrefix}Chunk Has MISSING Items: ${currentRequest!!.historyLogMap.size}")
            addMissingItemsInChunk(this.currentRequest!!)
        }

        addToDatabase(this.currentRequest!!)
        addForPostProcessing(this.currentRequest!!)
        removeFromActiveItems(this.currentRequest!!)
        saveSummary()

        this.progressPreviousChunksItems += currentRequest!!.historyLogMap.size
        this.progressCurrentChunk = 0

        if (haveWeReachedHistoryLimit()) {
            postProcessHistory()
            this.downloadRunning = false
            this.historySummaryDto!!.modifiedStartRecord = currentRequest!!.startSequence //we change modifiedStartRecord
            this.historySummaryDto!!.activeProcessing.clear()
            this.historySummaryDto!!.missedRanges.clear() // since we have all history needed, we clear missedRanges
            saveSummary()
            return
        }

        if (listOfMissingItemsInChunk.isNotEmpty()) {
            aapsLogger.debug(TAG, "${historyPrefix}Missing items in the chunk: ${pumpUtil.gsonRegular.toJson(listOfMissingItemsInChunk)}")
            executeNextLogGet(listOfMissingItemsInChunk)
        } else {
            if (listOfRequests.isNotEmpty()) {
                aapsLogger.debug(TAG, "${historyPrefix}Next chunk retrieval (listOfRequests=${listOfRequests.size})")
                executeNextLogGet(listOfRequests)
            } else {
                aapsLogger.debug(TAG, "${historyPrefix}No more chunks to get... Exiting")
                this.downloadRunning = false
                postProcessHistory()
            }
        }

        // check if first and last received = yes chunk ready
        // the add to db
        // determine missing records (if number != 200)
        //    no:  next chuck
        //    yes: prepare missing records chunks - MRC
        //         repeat retrieval until all MRC here

    }

    var listOfRequestInfo: MutableList<HistoryRequestInfo> = mutableListOf()

    private fun addForPostProcessing(historyRequestInfo: HistoryRequestInfo) {
        aapsLogger.debug(TAG, "addForPostProcessing() - [newHistory=${historyRequestInfo.newHistory}]")

        if (historyRequestInfo.newHistory) {
            if (DEBUG_HISTORY) {
                aapsLogger.error(TAG, "addForPostProcessing() - chunk ADDED for postprocessing [${historyRequestInfo.startSequence}-${historyRequestInfo.endSequence}]")
            } else {
                aapsLogger.info(TAG, "addForPostProcessing() - chunk ADDED for postprocessing [${historyRequestInfo.startSequence}-${historyRequestInfo.endSequence}]")
            }
            listOfRequestInfo.add(historyRequestInfo)
        } else {
            aapsLogger.debug(TAG, "addForPostProcessing() - chunk IGNORED for post processing")
        }
    }

    private fun postProcessHistory() {
        val historyLogs: MutableList<HistoryLog> = mutableListOf()

        if (listOfRequestInfo.isEmpty()) {
            aapsLogger.info(TAG, "postProcessHistory() - postprocessing SKIPPED - no new History found")
            return
        }

        for (requestInfo in listOfRequestInfo) {
            historyLogs.addAll(requestInfo.historyLogMap.values)
        }

        listOfRequestInfo.clear()

        if (historyLogs.isNotEmpty()) {
            aapsLogger.debug(TAG, "postProcessHistory() - post processing HISTORY")

            runBlocking {
                historyPostProcessor.postProcessHistory(historyLogs)
            }
        }
    }

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun addMissingItemsInChunk(currentRequest: HistoryRequestInfo) {
        // if items are missing in chunk, we add them back to activeList and to listOfMissingItemsInChunk
        // the new requests keep newHistory of the chunk, so the records that come on the second try are post processed too
        // Each gap gives one range, also a gap of one record at the end of the chunk.
        val historyRangeList: MutableCollection<HistoryRequestInfo> = mutableListOf()

        var i = currentRequest.startSequence

        while (i <= currentRequest.endSequence) {

            if (!currentRequest.historyLogMap.containsKey(i)) {
                val startSeq = i
                var endSeq = i

                while (endSeq < currentRequest.endSequence && !currentRequest.historyLogMap.containsKey(endSeq + 1)) {
                    endSeq++
                }

                historyRangeList.add(HistoryRequestInfo(startSeq, endSeq, newHistory = currentRequest.newHistory))
                i = endSeq
            }
            i++
        }

        this.historySummaryDto!!.activeProcessing.addAll(historyRangeList)
        saveSummary()

        this.listOfMissingItemsInChunk.addAll(historyRangeList)
    }

    val formatter: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        .withZone(ZoneId.systemDefault())

    private fun addToDatabase(historyRequestInfo: HistoryRequestInfo) {
        aapsLogger.debug(TAG, "${historyPrefix}Add History Logs to Database (count=${historyRequestInfo.historyLogMap.values.size}) N/A")

        val listOfRecords: MutableList<HistoryLog> = mutableListOf()

        var historyLog: HistoryLog? = null

        for (entry in historyRequestInfo.historyLogMap.values) {
            if (historyLog==null) {
                historyLog = entry
            }
            if (entry.pumpTimeSec >= maxDateTimeInSec) {
                listOfRecords.add(entry)

                // used for debugging only
                // aapsLogger.error(TAG, "${historyPrefix}Entry:  ${formatter.format(entry.pumpTimeSecInstant)} - ${entry.javaClass.simpleName} (${entry.sequenceNum})")

                if (entry !is UnknownHistoryLog) {
                    knownLogItemsCount++
                }
            }
        }

        if (historyLog!=null) {
            aapsLogger.debug(TAG, "${historyPrefix}Newest entry for database: ${formatter.format(historyLog.pumpTimeSecInstant)} - ${historyLog.javaClass.simpleName}")
        }

        aapsLogger.info(TAG, "${historyPrefix}Add History Logs to Database (filtered_count=${listOfRecords.size},retrieved_count=${historyRequestInfo.historyLogMap.values.size})")
        dbDataHandler.addHistoryLogs(listOfRecords, true)

        if (silentDownload) {
            listOfReturnedItems.addAll(listOfRecords)
        }
    }


    private fun removeFromActiveItems(historyRequestInfo: HistoryRequestInfo) {
        this.historySummaryDto!!.activeProcessing.remove(historyRequestInfo)
    }


    private fun haveWeReachedHistoryLimit(): Boolean {

        for (entry in this.currentRequest!!.historyLogMap) {
            if (entry.value.pumpTimeSec < maxDateTimeInSec) {
                aapsLogger.info(TAG, "${historyPrefix}Found entry older than 1.5 months: $entry")
                return true
            }
        }

        aapsLogger.debug(TAG, "${historyPrefix}haveWeReachedHistoryLimit: all entries are newer, returning false")

        return false
    }


    fun receivedLogResponse(message: HistoryLogResponse) {
        //aapsLogger.debug(TAG, "${historyPrefix}Received LogResponse: $message")
    }

}

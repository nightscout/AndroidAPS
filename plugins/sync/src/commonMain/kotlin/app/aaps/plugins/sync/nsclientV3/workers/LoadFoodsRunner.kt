package app.aaps.plugins.sync.nsclientV3.workers

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.objects.workflow.WorkOutcome
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.NsIncomingDataProcessor
import dev.zacsweers.metro.Inject

/**
 * Loads the food database from Nightscout.
 *
 * It reads the whole list on the first load, in a Full sync and when `/lastModified` shows a change. When nothing
 * changed, it reads nothing. It does not read only the changes (`/history`): before Nightscout 15.0.9 the food editor
 * saved no `srvModified`, so `/history` did not show its changes. `/lastModified` shows them, from `created_at` (#5675).
 *
 * Changes while the socket is connected come through it, but only those written through API v3. Nightscout lists no
 * removed food, so a client also removes the foods that are missing from the list, see [removeFoodsNotListed]. On the
 * master a food deleted in the Nightscout food editor stays.
 */
@Inject
class LoadFoodsRunner(

    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val persistenceLayer: PersistenceLayer,
    private val nsClientV3Plugin: NSClientV3Plugin,
    private val dateUtil: DateUtil,
    private val storeDataForDb: StoreDataForDb,
    private val nsIncomingDataProcessor: NsIncomingDataProcessor,
    private val nsClientRepository: NSClientRepository
) {

    suspend fun run(): WorkOutcome {
        val nsAndroidClient = nsClientV3Plugin.nsAndroidClient ?: return WorkOutcome.Failure("AndroidClient is null")

        try {
            val lastLoaded = nsClientV3Plugin.lastLoadedSrvModified.collections.food
            // Null when `/lastModified` was not read. Then the list is read anyway.
            val newest = nsClientV3Plugin.newestDataOnServer?.collections?.food
            val mustRead = nsClientV3Plugin.doingFullSync || nsClientV3Plugin.isFirstLoad(NsClient.Collection.FOODS) || newest == null || newest > lastLoaded
            if (!mustRead) {
                nsClientRepository.addLog("◄ RCV FOOD END", "No new data from ${dateUtil.dateAndTimeAndSecondsString(lastLoaded)}")
                nsClientV3Plugin.lastOperationError = null
                return WorkOutcome.Success
            }
            val response = nsAndroidClient.getFoods(LIMIT)
            val foods = response.values
            aapsLogger.debug(LTag.NSCLIENT, "FOODS: $foods")
            nsClientRepository.addLog("◄ RCV", "${foods.size} FOODs")
            nsIncomingDataProcessor.processFood(foods)
            storeDataForDb.storeFoodsToDb()
            if (config.AAPSCLIENT && response.documents in 1 until LIMIT) removeFoodsNotListed(foods.mapNotNull { it.identifier }.toSet())
            // The next round reads again only when `/lastModified` shows a newer time than this one.
            newest?.takeIf { it > 0 }?.let {
                nsClientV3Plugin.lastLoadedSrvModified.collections.food = it
                nsClientV3Plugin.storeLastLoadedSrvModified()
            }
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            nsClientRepository.addLog("◄ ERROR", error.message)
            nsClientV3Plugin.lastOperationError = error.message
            return WorkOutcome.Failure(error.message ?: "error")
        }

        nsClientV3Plugin.lastOperationError = null
        return WorkOutcome.Success
    }

    /**
     * A client removes its foods that Nightscout no longer [listed]. Nightscout lists no removed food, so a food that
     * the master removed while this client was not connected is only missing from the list. A food without a
     * Nightscout id is only on this phone and stays.
     *
     * Only on a client: the master owns the food. It must not lose its foods when a Nightscout is empty, a new one
     * for example. Only after a whole list: a list cut at [LIMIT] can leave out foods that still exist. Not after an
     * empty answer either: it is more likely a fault than the removal of every food.
     */
    private suspend fun removeFoodsNotListed(listed: Set<String>) {
        val missing = persistenceLayer.getFoods().mapNotNull { it.ids.nightscoutId }.filter { it !in listed }
        if (missing.isEmpty()) return
        missing.forEach { storeDataForDb.addToDeleteFood(it) }
        storeDataForDb.updateDeletedFoodsInDb()
    }

    private companion object {

        const val LIMIT = 1000
    }
}

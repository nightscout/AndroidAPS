package app.aaps.helpers

import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.di.testGraphs
import app.aaps.implementation.profile.ProfileStoreObject
import kotlinx.serialization.json.JsonObject

/**
 * Loads [profileJson], a profile document as Nightscout keeps it, into the profile repository and returns the store.
 *
 * The tests used to load it through `NsIncomingDataProcessor.processProfile(json, doFullSync = true)`. Since
 * 2026-12-09 a master takes a profile from Nightscout only in a running Full sync, and only one that an AAPS master
 * wrote (`FullSyncSources`). With no Full sync running, the profile was refused without a message, the repository
 * kept an empty store, and the tests failed later with "No profile". The tests need a profile to loop with, not
 * the Nightscout import, so it is loaded here directly.
 *
 * Fails at once when the store was not taken, instead of at the first use of the profile.
 */
suspend fun loadTestProfileStore(profileJson: JsonObject): ProfileStore = with(testGraphs) {
    val store = ProfileStoreObject(aapsLogger, activePlugin, resourceHelper, hardLimits, dateUtil).with(profileJson)
    profileRepository.loadFromNs(store).getOrThrow()
    val loaded = profileRepository.profile.value ?: error("The test profile was not taken: no profile store")
    checkNotNull(loaded.getDefaultProfileName()) { "The test profile was not taken: no default profile name" }
    loaded
}

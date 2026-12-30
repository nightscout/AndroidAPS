package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample

/**
 * Short history pull after session up.
 *
 * Production path: [G7BackfillSession] invoked from [G7EgvSession] after
 * TransmitterTime / SessionStart. This interface remains for tests / stubs.
 */
interface G7Backfill {
    fun requestRecent(): List<G7GlucoseSample>
}

class G7BackfillStub : G7Backfill {
    override fun requestRecent(): List<G7GlucoseSample> = emptyList()
}

package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.plugins.dexcomg7.driver.session.G7MacArbiter
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class G7CgmDriversTest {

    @AfterEach
    fun reset() {
        // A leftover staging instance must be dropped too: `by lazy` used to keep a shut-down
        // driver for the next test, which is the bug this registry exists to avoid.
        G7CgmDrivers.shutdownAll()
        G7MacArbiter.reset()
    }

    @Test
    fun `production is always the real driver`() {
        assertThat(G7CgmDrivers.default()).isSameInstanceAs(G7CgmDrivers.realProduction())
        assertThat(G7CgmDrivers.default()).isNotInstanceOf(G7CgmDriverStub::class.java)
    }

    @Test
    fun `a shut-down registry builds a new production driver`() {
        val first = G7CgmDrivers.default()

        G7CgmDrivers.shutdownAll()

        assertThat(G7CgmDrivers.default()).isNotSameInstanceAs(first)
    }

    @Test
    fun `production keeps the original store file and staging gets its own`() {
        assertThat(G7CgmDrivers.storeNamespace(SensorSlot.PRODUCTION)).isNull()
        assertThat(G7CgmDrivers.storeNamespace(SensorSlot.STAGING))
            .isEqualTo(G7CgmDrivers.STAGING_NAMESPACE)
    }

    @Test
    fun `a promotion makes the pre-soak instance the production default`() {
        val soak = G7CgmDrivers.staging()

        val retired = G7CgmDrivers.promoteStagingInstance()

        assertThat(G7CgmDrivers.default()).isSameInstanceAs(soak)
        assertThat(G7CgmDrivers.realProduction()).isSameInstanceAs(soak)
        assertThat(retired).isNotSameInstanceAs(soak)
        // The next pre-soak is a new instance. The one that now feeds the loop is not reused.
        assertThat(G7CgmDrivers.staging()).isNotSameInstanceAs(soak)
    }

    @Test
    fun `a second promotion does not reuse a shut-down instance`() {
        val firstSoak = G7CgmDrivers.staging()
        val retiredFirst = G7CgmDrivers.promoteStagingInstance()
        retiredFirst?.shutdown()

        val secondSoak = G7CgmDrivers.staging()
        assertThat(secondSoak).isNotSameInstanceAs(firstSoak)
        assertThat(secondSoak).isNotSameInstanceAs(retiredFirst)

        val retiredSecond = G7CgmDrivers.promoteStagingInstance()
        assertThat(retiredSecond).isSameInstanceAs(firstSoak)
        retiredSecond?.shutdown()

        assertThat(G7CgmDrivers.default()).isSameInstanceAs(secondSoak)
        assertThat(G7CgmDrivers.default()).isNotSameInstanceAs(retiredFirst)
        assertThat(G7CgmDrivers.default()).isNotSameInstanceAs(firstSoak)
    }

    @Test
    fun `each driver instance has its own arbiter token`() {
        val first = G7CgmDriverReal(storeNamespace = G7CgmDrivers.STAGING_NAMESPACE)
        val second = G7CgmDriverReal(storeNamespace = G7CgmDrivers.STAGING_NAMESPACE)
        try {
            val firstToken = arbiterOwner(first)
            val secondToken = arbiterOwner(second)
            assertThat(firstToken).startsWith("staging#")
            assertThat(secondToken).startsWith("staging#")
            assertThat(firstToken).isNotEqualTo(secondToken)
            // Same slot name, different instance: the second claim must not release the first.
            assertThat(G7MacArbiter.claim(MAC, firstToken)).isTrue()
            assertThat(G7MacArbiter.claim(MAC, secondToken)).isFalse()
            assertThat(G7MacArbiter.ownerOf(MAC)).isEqualTo(firstToken)
        } finally {
            first.shutdown()
            second.shutdown()
        }
    }

    private fun arbiterOwner(driver: G7CgmDriverReal): String =
        G7CgmDriverReal::class.java.getDeclaredField("arbiterOwner")
            .apply { isAccessible = true }
            .get(driver) as String

    @Test
    fun `the two slots never share a store namespace`() {
        // Sharing it is what let a pre-soak adopt the sensor already in use (same MAC, PIN and key).
        assertThat(G7CgmDrivers.storeNamespace(SensorSlot.STAGING))
            .isNotEqualTo(G7CgmDrivers.storeNamespace(SensorSlot.PRODUCTION))
    }

    companion object {
        private const val MAC = "AA:BB:CC:DD:EE:10"
    }
}

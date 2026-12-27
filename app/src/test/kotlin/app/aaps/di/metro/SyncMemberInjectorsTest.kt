package app.aaps.di.metro

import app.aaps.plugins.sync.healthconnect.HealthConnectInfoActivity
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** As [UiMemberInjectorsTest], for `:plugins:sync`. */
class SyncMemberInjectorsTest {

    @Test
    fun `the health connect info activity has an injector`() {
        assertThat(testRoot().contributedMemberInjectors.keys).contains(HealthConnectInfoActivity::class)
    }
}

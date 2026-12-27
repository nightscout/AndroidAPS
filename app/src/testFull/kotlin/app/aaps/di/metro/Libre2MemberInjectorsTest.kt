package app.aaps.di.metro

import app.aaps.plugins.source.libre2.platform.Libre2HealthConnectInfoActivity
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** As [UiMemberInjectorsTest], for the driver that only some flavours have. */
class Libre2MemberInjectorsTest {

    @Test
    fun `the health connect info activity has an injector`() {
        assertThat(testRoot().contributedMemberInjectors.keys).contains(Libre2HealthConnectInfoActivity::class)
    }
}

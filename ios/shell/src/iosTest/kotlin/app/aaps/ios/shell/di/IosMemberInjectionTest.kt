package app.aaps.ios.shell.di

import app.aaps.ios.shell.prefs.TestStorage
import app.aaps.plugins.sync.nsclientV3.ws.NsSocket
import app.aaps.plugins.sync.nsclientV3.ws.NsSocketFactory
import app.aaps.pump.diaconn.packet.TimeInquirePacket
import dev.zacsweers.metro.createGraphFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame

/**
 * A Diaconn G8 packet is built with `new` and fills its own `@Inject` fields through the member injector. Without one
 * on iOS, the Diaconn G8 could not be registered here: its packets would fail as they are built.
 */
class IosMemberInjectionTest {

    /** Nothing here connects to anything, so a factory that makes no sockets is the honest stand-in. */
    private object NoSockets : NsSocketFactory {

        override fun create(url: String): NsSocket? = null
    }

    init {
        TestStorage.install()
    }

    private val graph = createGraphFactory<IosAppGraph.Factory>().create(NoSockets, NoCrashReporter)
    private val memberInjector = (graph as IosMemberInjection).metroMemberInjector

    @Test
    fun aDiaconnPacketGetsTheFieldsOfTheAppGraph() {
        val packet = TimeInquirePacket(memberInjector)

        assertSame(graph.logger, packet.aapsLogger)
    }

    @Test
    fun aClassWithNoMemberInjectorIsNotFilled() {
        assertFalse(memberInjector.injectMembers(Any()))
    }
}

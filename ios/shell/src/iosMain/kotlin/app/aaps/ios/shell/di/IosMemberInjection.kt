package app.aaps.ios.shell.di

import app.aaps.core.interfaces.di.FeatureMemberInjectors
import app.aaps.core.interfaces.di.MetroMemberInjector
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.MembersInjector
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import kotlin.reflect.KClass

/**
 * Member injection on iOS, as `MetroGraphs.injectMembers` does it on Android: a class built with `new` asks the
 * [MetroMemberInjector] to fill its `@Inject` fields, from the member injectors that feature modules contribute. The
 * Diaconn G8 packets are such classes (`DiaconnMemberInjectors`).
 *
 * Contributed, as [IosPlatformBindings] is, so both graphs ([IosAppGraph] and [IosProbeGraph]) have it.
 */
@ContributesTo(AppScope::class)
interface IosMemberInjection {

    /** The member injectors of the feature modules; empty while no module contributes, as `AppRootGraph` declares it. */
    @Multibinds(allowEmpty = true)
    @FeatureMemberInjectors
    val contributedMemberInjectors: Map<KClass<*>, MembersInjector<*>>

    val metroMemberInjector: MetroMemberInjector
}

@ContributesTo(AppScope::class)
@BindingContainer
object IosMemberInjectorBindings {

    /**
     * The map is read through a function, when a class asks: the member injectors lead back here, because the fields
     * of a packet include classes that build packets with this injector.
     */
    @Provides
    fun memberInjector(@FeatureMemberInjectors memberInjectors: () -> Map<KClass<*>, MembersInjector<*>>): MetroMemberInjector =
        MetroMemberInjector { target ->
            @Suppress("UNCHECKED_CAST")
            val injector = memberInjectors()[target::class] as MembersInjector<Any>?
            injector?.injectMembers(target)
            injector != null
        }
}

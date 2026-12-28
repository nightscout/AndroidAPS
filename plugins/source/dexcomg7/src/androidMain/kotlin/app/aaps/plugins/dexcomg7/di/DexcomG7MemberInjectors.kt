package app.aaps.plugins.dexcomg7.di

import app.aaps.core.interfaces.di.FeatureMemberInjectors
import app.aaps.plugins.dexcomg7.DexcomG7SessionService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ClassKey
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.MembersInjector
import dev.zacsweers.metro.Provides

/**
 * Member injector for the Dexcom ONE+ / G7 session service.
 *
 * Android constructs a service, so it cannot take its dependencies in a constructor.
 * [app.aaps.core.objects.workflow.MetroService] fills the fields from this map.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DexcomG7MemberInjectors {

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(DexcomG7SessionService::class)
    fun bindDexcomG7SessionService(
        injector: MembersInjector<DexcomG7SessionService>
    ): MembersInjector<*> = injector
}

package app.aaps.plugins.dexcomg7.di

import app.aaps.core.interfaces.di.FeatureMemberInjectors
import app.aaps.plugins.dexcomg7.DexcomG7SessionService
import app.aaps.plugins.dexcomg7.activities.CgmDriverLogActivity
import app.aaps.plugins.dexcomg7.activities.DexcomG7StartActivity
import app.aaps.plugins.dexcomg7.activities.DexcomG7StatusActivity
import app.aaps.plugins.dexcomg7.activities.DexcomG7WarmupActivity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ClassKey
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.MembersInjector
import dev.zacsweers.metro.Provides

/**
 * Member injectors for the Dexcom ONE+ / G7 screens and its session service.
 *
 * Android constructs an activity or a service, so it cannot take its dependencies in a constructor.
 * [app.aaps.core.ui.compose.MetroAppCompatActivity] and
 * [app.aaps.core.objects.workflow.MetroService] fill the fields from this map.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DexcomG7MemberInjectors {

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(CgmDriverLogActivity::class)
    fun bindCgmDriverLogActivity(
        injector: MembersInjector<CgmDriverLogActivity>
    ): MembersInjector<*> = injector

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(DexcomG7StartActivity::class)
    fun bindDexcomG7StartActivity(
        injector: MembersInjector<DexcomG7StartActivity>
    ): MembersInjector<*> = injector

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(DexcomG7StatusActivity::class)
    fun bindDexcomG7StatusActivity(
        injector: MembersInjector<DexcomG7StatusActivity>
    ): MembersInjector<*> = injector

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(DexcomG7WarmupActivity::class)
    fun bindDexcomG7WarmupActivity(
        injector: MembersInjector<DexcomG7WarmupActivity>
    ): MembersInjector<*> = injector

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(DexcomG7SessionService::class)
    fun bindDexcomG7SessionService(
        injector: MembersInjector<DexcomG7SessionService>
    ): MembersInjector<*> = injector
}

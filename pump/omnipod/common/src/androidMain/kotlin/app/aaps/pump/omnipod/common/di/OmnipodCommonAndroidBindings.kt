package app.aaps.pump.omnipod.common.di

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.readableDuration
import app.aaps.pump.omnipod.common.OMNIPOD_DURATION_LABELS
import app.aaps.pump.omnipod.common.ui.OmnipodTimeAgo
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides

/** What the Omnipod drivers take from Android. One place, so that Dash and Omnipod 5 do not both bind it. */
@ContributesTo(AppScope::class)
@BindingContainer
object OmnipodCommonAndroidBindings {

    @Provides
    fun provideOmnipodTimeAgo(rh: ResourceHelper): OmnipodTimeAgo =
        OmnipodTimeAgo { millis -> rh.readableDuration(millis, OMNIPOD_DURATION_LABELS) }
}

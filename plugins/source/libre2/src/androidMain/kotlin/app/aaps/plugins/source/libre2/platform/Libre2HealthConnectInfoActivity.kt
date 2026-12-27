package app.aaps.plugins.source.libre2.platform

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.aaps.core.interfaces.di.FeatureMemberInjectors
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.MetroAppCompatActivity
import app.aaps.plugins.source.libre2.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ClassKey
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.MembersInjector
import dev.zacsweers.metro.Provides
import app.aaps.core.ui.R as CoreUiR

/**
 * Tells why AAPS writes glucose values to Health Connect. Health Connect opens it from its permission screen, and it
 * needs an app to have such a screen before it asks the user for the permission. The two ways in, for Android 14 and
 * for the versions before it, are in the manifest.
 */
class Libre2HealthConnectInfoActivity : MetroAppCompatActivity() {

    @Inject lateinit var preferences: Preferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CompositionLocalProvider(LocalPreferences provides preferences) {
                AapsTheme { HealthConnectInfo(onBack = ::finish) }
            }
        }
    }
}

@Composable
private fun HealthConnectInfo(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(R.string.libre2_health_connect_info_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiR.string.back))
                    }
                }
            )
        }
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(insets)
                .padding(AapsSpacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
        ) {
            listOf(
                R.string.libre2_health_connect_info_what,
                R.string.libre2_health_connect_info_who,
                R.string.libre2_health_connect_info_off
            ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

@ContributesTo(AppScope::class)
@BindingContainer
object Libre2MemberInjectors {

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(Libre2HealthConnectInfoActivity::class)
    fun bindHealthConnectInfoActivity(injector: MembersInjector<Libre2HealthConnectInfoActivity>): MembersInjector<*> = injector
}

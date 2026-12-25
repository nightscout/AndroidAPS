package app.aaps.appshell.navigation

import android.content.Context
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A food name goes to the calculator as a part of the route. A name with a line break crashed the app:
 * "Navigation destination that matches route ... cannot be found".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WizardRouteNotesTest {

    private fun notesAfterNavigation(name: String): String? {
        val navController = NavHostController(ApplicationProvider.getApplicationContext<Context>()).apply {
            navigatorProvider.addNavigator(ComposeNavigator())
        }
        navController.graph = navController.createGraph(startDestination = "start") {
            composable("start") {}
            composable(
                route = AppRoute.WizardDialog.route,
                arguments = listOf("carbs", "notes").map {
                    navArgument(it) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                }
            ) {}
        }
        navController.navigate(AppRoute.WizardDialog.createRoute(carbs = 13, notes = name))
        assertThat(navController.currentDestination?.route).isEqualTo(AppRoute.WizardDialog.route)
        assertThat(navController.currentBackStackEntry?.arguments?.getString("carbs")).isEqualTo("13")
        return navController.currentBackStackEntry?.arguments?.getString("notes")
    }

    @Test
    fun `any food name reaches the calculator unchanged`() {
        listOf(
            "Bread",
            "Bread: 10.4 g\nJuice: 2.4 g",
            "Mac & cheese",
            "Milk 3.5% #1 + sugar?",
            "a=b/c\\d {notes}",
            "Svíčková, 米饭 🍎"
        ).forEach { name -> assertThat(notesAfterNavigation(name)).isEqualTo(name) }
    }
}

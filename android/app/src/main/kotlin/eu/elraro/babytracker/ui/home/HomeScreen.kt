package eu.elraro.babytracker.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import eu.elraro.babytracker.R
import eu.elraro.babytracker.data.session.Account
import eu.elraro.babytracker.surfaces.LaunchRequests
import eu.elraro.babytracker.ui.settings.SettingsScreen
import eu.elraro.babytracker.ui.stats.ChartMode
import eu.elraro.babytracker.ui.stats.SleepChartScreen
import eu.elraro.babytracker.ui.stats.StatsScreen
import eu.elraro.babytracker.ui.today.TodayScreen
import kotlinx.serialization.Serializable

@Serializable
private data object TodayRoute

/** The Statistics tab: the statistics and the screens opened from them. */
@Serializable
private data object StatisticsGraph

@Serializable
private data object StatisticsRoute

/** The day-by-day chart, opened on [mode] (a [ChartMode] name). */
@Serializable
private data class DayByDayRoute(
    val mode: String,
)

@Serializable
private data object SettingsRoute

private data class Tab(
    val route: Any,
    @param:StringRes val label: Int,
    val icon: ImageVector,
)

private val tabs =
    listOf(
        Tab(TodayRoute, R.string.nav_today, Icons.Outlined.Today),
        Tab(StatisticsGraph, R.string.nav_statistics, Icons.Outlined.BarChart),
        Tab(SettingsRoute, R.string.nav_settings, Icons.Outlined.Settings),
    )

/** The signed-in app: three top-level sections behind a bottom bar. */
@Composable
fun HomeScreen(account: Account) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    // A launcher shortcut or a widget button is handled on Today, wherever the app was.
    val launch by LaunchRequests.request.collectAsStateWithLifecycle()
    LaunchedEffect(launch) {
        if (launch != null) {
            navController.navigate(TodayRoute) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = destination?.hierarchy?.any { it.hasRoute(tab.route::class) } == true,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        // The label below names the tab; the icon adds nothing for a screen reader.
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = TodayRoute,
            // Consumed so that screens adding keyboard padding do not also pad for the bottom bar.
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        ) {
            composable<TodayRoute> {
                TodayScreen()
            }
            navigation<StatisticsGraph>(startDestination = StatisticsRoute) {
                composable<StatisticsRoute> {
                    StatsScreen(onOpenDayByDay = { navController.navigate(DayByDayRoute(it.name)) })
                }
                composable<DayByDayRoute> { entry ->
                    val mode = ChartMode.valueOf(entry.toRoute<DayByDayRoute>().mode)
                    SleepChartScreen(initialMode = mode, onBack = { navController.popBackStack() })
                }
            }
            composable<SettingsRoute> {
                SettingsScreen(account = account)
            }
        }
    }
}

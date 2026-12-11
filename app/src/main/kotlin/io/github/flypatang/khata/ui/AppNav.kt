package io.github.flypatang.khata.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.flypatang.khata.ui.backup.BackupScreen
import io.github.flypatang.khata.ui.budgets.BudgetsScreen
import io.github.flypatang.khata.ui.home.HomeScreen
import io.github.flypatang.khata.ui.reports.ReportsScreen
import io.github.flypatang.khata.ui.settings.AccountsScreen
import io.github.flypatang.khata.ui.settings.CategoriesScreen
import io.github.flypatang.khata.ui.settings.RecurringScreen
import io.github.flypatang.khata.ui.settings.SettingsScreen
import io.github.flypatang.khata.ui.transactions.TransactionEditorScreen
import io.github.flypatang.khata.ui.transactions.TransactionsScreen

private const val HOME = "home"
private const val TRANSACTIONS = "transactions"
private const val BUDGETS = "budgets"
private const val REPORTS = "reports"
private const val SETTINGS = "settings"

private data class TopLevel(val route: String, val label: String, val icon: ImageVector)

private val TOP_LEVEL = listOf(
    TopLevel(HOME, "Home", Icons.Default.Home),
    TopLevel(TRANSACTIONS, "Transactions", Icons.AutoMirrored.Filled.List),
    TopLevel(BUDGETS, "Budgets", Icons.Default.Star),
    TopLevel(REPORTS, "Reports", Icons.Default.Info),
    TopLevel(SETTINGS, "Settings", Icons.Default.Settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNav() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val onTopLevel = TOP_LEVEL.any { it.route == currentRoute }

    Scaffold(
        // Insets are handled per screen: top-level screens pad the status bar themselves, the
        // NavigationBar pads the bottom, and SubScreen's own Scaffold pads its top bar.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (onTopLevel) {
                NavigationBar {
                    val currentDestination = backStackEntry?.destination
                    TOP_LEVEL.forEach { item ->
                        val selected = currentDestination?.route == item.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navController.navigateTopLevel(item.route) },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { inner ->
        NavHost(
            navController = navController,
            startDestination = HOME,
            modifier = Modifier.padding(inner),
        ) {
            composable(HOME) { entry ->
                TopLevelContent {
                    HomeScreen(
                        onAddTransaction = { navController.navigateOnce(entry, "tx/0") },
                        onOpenTransaction = { navController.navigateOnce(entry, "tx/$it") },
                    )
                }
            }
            composable(TRANSACTIONS) { entry ->
                TopLevelContent {
                    TransactionsScreen(
                        onAddTransaction = { navController.navigateOnce(entry, "tx/0") },
                        onOpenTransaction = { navController.navigateOnce(entry, "tx/$it") },
                    )
                }
            }
            composable(
                route = "tx/{id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType }),
            ) { entry ->
                TransactionEditorScreen(
                    transactionId = entry.arguments?.getLong("id") ?: 0L,
                    onDone = { navController.popOnce(entry) },
                )
            }
            composable(BUDGETS) {
                TopLevelContent { BudgetsScreen() }
            }
            composable(REPORTS) {
                TopLevelContent { ReportsScreen() }
            }
            composable(SETTINGS) { entry ->
                TopLevelContent {
                    SettingsScreen(onOpen = { navController.navigateOnce(entry, it) })
                }
            }
            composable("settings/accounts") { entry ->
                AccountsScreen(onBack = { navController.popOnce(entry) })
            }
            composable("settings/categories") { entry ->
                CategoriesScreen(onBack = { navController.popOnce(entry) })
            }
            composable("settings/recurring") { entry ->
                RecurringScreen(onBack = { navController.popOnce(entry) })
            }
            composable("settings/backup") { entry ->
                BackupScreen(onBack = { navController.popOnce(entry) })
            }
        }
    }
}

/** Gives a top-level screen the status-bar gap it would otherwise get from a top bar. */
@Composable
private fun TopLevelContent(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding()) { content() }
}

/** Pops the screen owning [entry], ignoring the call unless that screen is resumed (double-tap guard). */
private fun NavController.popOnce(entry: NavBackStackEntry) {
    if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) popBackStack()
}

/** Navigates from the screen owning [from], ignoring the call unless that screen is resumed (double-tap guard). */
private fun NavController.navigateOnce(from: NavBackStackEntry, route: String) {
    if (from.lifecycle.currentState == Lifecycle.State.RESUMED) navigate(route)
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

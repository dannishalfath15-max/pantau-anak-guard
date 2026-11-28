package id.pantauanak.guard.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import id.pantauanak.guard.data.local.DevicePrefs
import id.pantauanak.guard.data.model.UserRole
import id.pantauanak.guard.ui.screens.ChildPairingAndPermissionScreen
import id.pantauanak.guard.ui.screens.ParentAuthScreen
import id.pantauanak.guard.ui.screens.ParentDashboardScreen
import id.pantauanak.guard.ui.screens.ParentMapScreen
import id.pantauanak.guard.ui.screens.ParentPairingScreen
import id.pantauanak.guard.ui.screens.RoleSelectionScreen
import id.pantauanak.guard.ui.screens.SendWarningScreen
import id.pantauanak.guard.ui.viewmodel.ChildViewModel
import id.pantauanak.guard.ui.viewmodel.ParentViewModel

object Routes {
    const val ROLE_SELECTION = "role_selection"
    const val PARENT_AUTH = "parent_auth"
    const val PARENT_PAIRING = "parent_pairing"
    const val PARENT_DASHBOARD = "parent_dashboard"
    const val PARENT_MAP = "parent_map"
    const val PARENT_WARNING = "parent_warning"
    const val CHILD_SETUP = "child_setup"
}

private data class ParentBottomTab(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val parentTabs = listOf(
    ParentBottomTab(Routes.PARENT_DASHBOARD, "Aktivitas", Icons.Rounded.Home),
    ParentBottomTab(Routes.PARENT_MAP, "Lokasi", Icons.Rounded.LocationOn),
    ParentBottomTab(Routes.PARENT_WARNING, "Warning", Icons.Rounded.NotificationsActive)
)

@Composable
fun AppNavGraph(
    parentViewModel: ParentViewModel = viewModel(),
    childViewModel: ChildViewModel = viewModel()
) {
    val context = LocalContext.current
    val prefs = remember { DevicePrefs(context) }
    val navController = rememberNavController()

    val parentState by parentViewModel.uiState.collectAsState()
    val childState by childViewModel.uiState.collectAsState()

    val startDestination = remember {
        when (prefs.role) {
            UserRole.PARENT -> if (parentState.isAuthenticated) Routes.PARENT_DASHBOARD else Routes.PARENT_AUTH
            UserRole.CHILD -> Routes.CHILD_SETUP
            UserRole.NONE -> Routes.ROLE_SELECTION
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val showParentBottomBar = currentDestination?.route in setOf(
        Routes.PARENT_DASHBOARD,
        Routes.PARENT_MAP,
        Routes.PARENT_WARNING
    )

    Scaffold(
        bottomBar = {
            if (showParentBottomBar) {
                NavigationBar {
                    parentTabs.forEach { tab ->
                        val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Routes.ROLE_SELECTION) {
                RoleSelectionScreen(
                    onSelectParent = {
                        prefs.role = UserRole.PARENT
                        val target = if (parentState.isAuthenticated) {
                            Routes.PARENT_DASHBOARD
                        } else {
                            Routes.PARENT_AUTH
                        }
                        navController.navigate(target)
                    },
                    onSelectChild = {
                        prefs.role = UserRole.CHILD
                        navController.navigate(Routes.CHILD_SETUP)
                    }
                )
            }

            composable(Routes.PARENT_AUTH) {
                ParentAuthScreen(
                    uiState = parentState,
                    onLogin = parentViewModel::login,
                    onRegister = parentViewModel::register,
                    onAuthenticated = {
                        val dest = if (parentState.children.isEmpty()) {
                            Routes.PARENT_PAIRING
                        } else {
                            Routes.PARENT_DASHBOARD
                        }
                        navController.navigate(dest) {
                            popUpTo(Routes.ROLE_SELECTION) { inclusive = true }
                        }
                    },
                    onBackToRole = {
                        prefs.role = UserRole.NONE
                        navController.popBackStack()
                    }
                )
            }

            composable(Routes.PARENT_PAIRING) {
                ParentPairingScreen(
                    uiState = parentState,
                    onCreateChild = parentViewModel::createChildProfile,
                    onRegenerateCode = parentViewModel::regeneratePairingCode,
                    onOpenDashboard = {
                        navController.navigate(Routes.PARENT_DASHBOARD) {
                            popUpTo(Routes.PARENT_PAIRING) { inclusive = true }
                        }
                    }
                )
            }

            composable(Routes.PARENT_DASHBOARD) {
                ParentDashboardScreen(
                    uiState = parentState,
                    onSelectChild = parentViewModel::selectChild,
                    onOpenPairing = { navController.navigate(Routes.PARENT_PAIRING) },
                    onQuickSendWarning = { navController.navigate(Routes.PARENT_WARNING) },
                    onSignOut = {
                        parentViewModel.signOut()
                        navController.navigate(Routes.ROLE_SELECTION) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                )
            }

            composable(Routes.PARENT_MAP) {
                ParentMapScreen(
                    childProfile = parentState.selectedChild
                )
            }

            composable(Routes.PARENT_WARNING) {
                SendWarningScreen(
                    uiState = parentState,
                    onSendWarning = parentViewModel::sendWarning,
                    onClearBanner = parentViewModel::clearBannerMessages
                )
            }

            composable(Routes.CHILD_SETUP) {
                ChildPairingAndPermissionScreen(
                    uiState = childState,
                    onSubmitCode = childViewModel::submitPairingCode,
                    onRefreshPermissions = childViewModel::refreshPermissions,
                    onStartMonitoring = childViewModel::startMonitoringService,
                    onStopMonitoring = childViewModel::stopMonitoringService,
                    onSwitchRole = {
                        childViewModel.resetPairing()
                        navController.navigate(Routes.ROLE_SELECTION) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                )
            }
        }
    }
}

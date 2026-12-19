package com.lifelens.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lifelens.app.R
import com.lifelens.app.ui.apps.AppsScreen
import com.lifelens.app.ui.audit.AuditScreen
import com.lifelens.app.ui.parent.ParentScreen
import com.lifelens.app.ui.parent.ParentViewModel
import com.lifelens.app.ui.parent.RecoveryScreen
import com.lifelens.app.ui.status.StatusScreen

private enum class Tab(val route: String, @param:StringRes val label: Int, val icon: ImageVector) {
    STATUS("status", R.string.tab_status, Icons.Filled.Home),
    APPS("apps", R.string.tab_apps, Icons.Filled.Lock),
    AUDIT("audit", R.string.tab_audit, Icons.AutoMirrored.Filled.List),
    PARENT("parent", R.string.tab_parent, Icons.Filled.Person),
}

private const val RECOVERY_ROUTE = "recovery"

/**
 * Until a parent PIN exists, LifeLens shows only PIN setup: no tabs, so there is no way to use
 * it (or for anyone else to set the PIN later) while it is unconfigured. Device Owner can be
 * active at this point; nothing can be restricted without a PIN anyway.
 */
@Composable
fun LifeLensApp(gate: ParentViewModel = hiltViewModel()) {
    val state by gate.state.collectAsStateWithLifecycle()
    var showRecovery by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        gate.refresh()
        onPauseOrDispose { }
    }
    when {
        state.loading -> Box(Modifier.fillMaxSize())
        !state.isSetUp -> Scaffold { padding ->
            Box(Modifier.padding(padding)) {
                if (showRecovery) {
                    RecoveryScreen(onBack = { showRecovery = false })
                } else {
                    ParentScreen(onOpenRecovery = { showRecovery = true }, viewModel = gate, firstRun = true)
                }
            }
        }
        else -> MainTabs()
    }
}

@Composable
private fun MainTabs() {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route || (tab == Tab.PARENT && currentRoute == RECOVERY_ROUTE),
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Tab.STATUS.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(Tab.STATUS.route) { StatusScreen() }
            composable(Tab.APPS.route) { AppsScreen() }
            composable(Tab.AUDIT.route) { AuditScreen() }
            composable(Tab.PARENT.route) { ParentScreen(onOpenRecovery = { navController.navigate(RECOVERY_ROUTE) }) }
            // Recovery is reachable without unlocking: it checks the PIN or recovery code itself.
            composable(RECOVERY_ROUTE) { RecoveryScreen(onBack = { navController.popBackStack() }) }
        }
    }
}

package com.example.ui

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.repository.NexusRepository
import com.example.ui.screens.CatalogScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.screens.WebControlScreen
import com.example.ui.viewmodel.CatalogViewModel
import com.example.ui.viewmodel.ChatViewModel
import com.example.ui.viewmodel.VaultViewModel
import com.example.ui.viewmodel.WebControllerViewModel

private const val ROUTE_CHATS = "chats"
private const val ROUTE_CATALOG = "catalog"
private const val ROUTE_WEB_CONTROL = "web_control"
private const val ROUTE_VAULT = "vault"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@Composable
fun NexusRelayApp(repository: NexusRepository) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_CHATS

    val chatViewModel: ChatViewModel = viewModel(factory = ChatViewModel.Factory(repository))
    val catalogViewModel: CatalogViewModel = viewModel(factory = CatalogViewModel.Factory(repository))
    val webViewModel: WebControllerViewModel = viewModel(factory = WebControllerViewModel.Factory(repository))
    val vaultViewModel: VaultViewModel = viewModel(factory = VaultViewModel.Factory(repository))

    // Persistent WebView instances survive bottom-tab / rail switches
    val webViewPool = remember { mutableStateMapOf<String, WebView>() }

    LaunchedEffect(webViewModel) {
        webViewModel.closedTabEvents.collect { event ->
            val closedView = webViewPool.remove(event.tabId)
            if (event.wasIncognito) {
                closedView?.clearCache(true)
                closedView?.clearHistory()
                closedView?.clearFormData()
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
            }
            closedView?.removeJavascriptInterface("NexusBridge")
            closedView?.stopLoading()
            closedView?.destroy()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewPool.values.forEach { wv ->
                wv.removeJavascriptInterface("NexusBridge")
                wv.stopLoading()
                wv.destroy()
            }
            webViewPool.clear()
        }
    }

    val destinations = remember {
        listOf(
            NavDestination(
                route = ROUTE_CHATS,
                labelRes = R.string.nav_chats,
                selectedIcon = Icons.AutoMirrored.Filled.Chat,
                unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
                testTag = "nav_tab_chats"
            ),
            NavDestination(
                route = ROUTE_CATALOG,
                labelRes = R.string.nav_catalog,
                selectedIcon = Icons.Filled.Explore,
                unselectedIcon = Icons.Outlined.Explore,
                testTag = "nav_tab_catalog"
            ),
            NavDestination(
                route = ROUTE_WEB_CONTROL,
                labelRes = R.string.nav_web_control,
                selectedIcon = Icons.Filled.Language,
                unselectedIcon = Icons.Outlined.Language,
                testTag = "nav_tab_web"
            ),
            NavDestination(
                route = ROUTE_VAULT,
                labelRes = R.string.nav_vault,
                selectedIcon = Icons.Filled.Shield,
                unselectedIcon = Icons.Outlined.Shield,
                testTag = "nav_tab_vault"
            )
        )
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_CHATS
                    ) {
                        composable(ROUTE_CHATS) {
                            ChatScreen(
                                viewModel = chatViewModel,
                                snackbarHostState = snackbarHostState,
                                onOpenWebControl = { navigateTo(ROUTE_WEB_CONTROL) },
                                onOpenCatalog = { navigateTo(ROUTE_CATALOG) },
                                onOpenVault = { navigateTo(ROUTE_VAULT) }
                            )
                        }
                        composable(ROUTE_CATALOG) {
                            CatalogScreen(
                                viewModel = catalogViewModel,
                                snackbarHostState = snackbarHostState,
                                onNavigateToChat = { navigateTo(ROUTE_CHATS) },
                                onNavigateToWeb = { navigateTo(ROUTE_WEB_CONTROL) }
                            )
                        }
                        composable(ROUTE_WEB_CONTROL) {
                            WebControlScreen(
                                viewModel = webViewModel,
                                webViewPool = webViewPool,
                                snackbarHostState = snackbarHostState
                            )
                        }
                        composable(ROUTE_VAULT) {
                            VaultScreen(
                                viewModel = vaultViewModel,
                                snackbarHostState = snackbarHostState
                            )
                        }
                    }
                }
            }
        }
    }
}

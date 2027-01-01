package com.tarjem.xbox

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.tarjem.xbox.ui.MainViewModel
import com.tarjem.xbox.ui.screens.HistoryScreen
import com.tarjem.xbox.ui.screens.HomeScreen
import com.tarjem.xbox.ui.screens.LoginWebViewScreen
import com.tarjem.xbox.ui.screens.SettingsScreen
import com.tarjem.xbox.ui.screens.StreamPreviewScreen
import com.tarjem.xbox.ui.theme.BgSurface
import com.tarjem.xbox.ui.theme.TarjemXboxTheme

private data class NavTab(val route: String, val label: String, val icon: ImageVector)

private val mainTabs = listOf(
    NavTab("home", "الرئيسية", Icons.Default.Home),
    NavTab("preview", "البث والمنطقة", Icons.Default.LiveTv),
    NavTab("settings", "الإعدادات", Icons.Default.Tune),
    NavTab("history", "السجل", Icons.Default.History)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TarjemXboxTheme {
                // Force full Arabic RTL layout across the entire app
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    TarjemXboxApp()
                }
            }
        }
    }
}

@Composable
private fun TarjemXboxApp(vm: MainViewModel = viewModel()) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: "home"
    val snackbarHost = remember { SnackbarHostState() }
    val statusMessage by vm.statusMessage.collectAsState()
    val context = LocalContext.current

    // Request POST_NOTIFICATIONS on Android 13+
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHost.showSnackbar(msg)
        vm.clearStatusMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        bottomBar = {
            if (currentRoute != "login") {
                NavigationBar(containerColor = BgSurface) {
                    mainTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo("home") { saveState = true }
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
            startDestination = "home",
            modifier = Modifier.padding(innerPadding)
        ) {
            composable("home") {
                HomeScreen(
                    vm = vm,
                    onOpenLogin = { navController.navigate("login") },
                    onOpenPreview = { navController.navigate("preview") }
                )
            }
            composable("login") {
                LoginWebViewScreen(
                    vm = vm,
                    onBack = { navController.popBackStack() },
                    onLoggedIn = {
                        navController.popBackStack("home", inclusive = false)
                    }
                )
            }
            composable("preview") {
                StreamPreviewScreen(vm = vm)
            }
            composable("settings") {
                SettingsScreen(vm = vm)
            }
            composable("history") {
                HistoryScreen(vm = vm)
            }
        }
    }
}

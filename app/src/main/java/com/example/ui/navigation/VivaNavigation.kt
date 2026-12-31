package com.example.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.domain.model.VivaRoutes
import com.example.ui.screens.AboutVivaScreen
import com.example.ui.screens.AiProvidersScreen
import com.example.ui.screens.ControllerLogsScreen
import com.example.ui.screens.FileSettingsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PermissionsHubScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SkillsPhaseScreen
import com.example.ui.screens.VoiceAssistantScreen
import com.example.ui.screens.VoiceSettingsScreen
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel

@Composable
fun VivaNavGraph(
    viewModel: VivaViewModel,
    providerViewModel: ProviderViewModel,
) {
    val navController = rememberNavController()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onAppForegroundChanged(true)
                Lifecycle.Event.ON_STOP -> viewModel.onAppForegroundChanged(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    NavHost(
        navController = navController,
        startDestination = VivaRoutes.HOME,
    ) {
        composable(VivaRoutes.HOME) {
            HomeScreen(
                viewModel = viewModel,
                providerViewModel = providerViewModel,
                onOpenVoiceAssistant = { navController.navigate("${VivaRoutes.VOICE}?autoStart=true") },
                onOpenSettings = { navController.navigate(VivaRoutes.SETTINGS) },
                onOpenProviderSettings = { navController.navigate(VivaRoutes.SETTINGS_PROVIDER) },
            )
        }

        composable(
            route = "${VivaRoutes.VOICE}?autoStart={autoStart}",
            arguments = listOf(
                navArgument("autoStart") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { backStackEntry ->
            val autoStart = backStackEntry.arguments?.getBoolean("autoStart") ?: false
            VoiceAssistantScreen(
                viewModel = viewModel,
                providerViewModel = providerViewModel,
                autoStartListening = autoStart,
                onBack = { navController.popBackStack() },
                onSwitchToTextChat = {
                    val popped = navController.popBackStack(VivaRoutes.HOME, inclusive = false)
                    if (!popped) {
                        navController.navigate(VivaRoutes.HOME)
                    }
                },
                onOpenVoiceSettings = { navController.navigate(VivaRoutes.SETTINGS_VOICE) },
                onOpenProviders = { navController.navigate(VivaRoutes.SETTINGS_PROVIDER) },
            )
        }

        composable(VivaRoutes.SETTINGS) {
            SettingsScreen(
                viewModel = viewModel,
                providerViewModel = providerViewModel,
                onBack = { navController.popBackStack() },
                onOpenProvider = { navController.navigate(VivaRoutes.SETTINGS_PROVIDER) },
                onOpenVoice = { navController.navigate(VivaRoutes.SETTINGS_VOICE) },
                onOpenFiles = { navController.navigate(VivaRoutes.SETTINGS_FILES) },
                onOpenPermissions = { navController.navigate(VivaRoutes.SETTINGS_PERMISSIONS) },
                onOpenController = { navController.navigate(VivaRoutes.SETTINGS_CONTROLLER) },
                onOpenSkills = { navController.navigate(VivaRoutes.SETTINGS_SKILLS) },
                onOpenAbout = { navController.navigate(VivaRoutes.SETTINGS_ABOUT) },
            )
        }

        composable(VivaRoutes.SETTINGS_PROVIDER) {
            AiProvidersScreen(
                viewModel = providerViewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(VivaRoutes.SETTINGS_VOICE) {
            VoiceSettingsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(VivaRoutes.SETTINGS_FILES) {
            FileSettingsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(VivaRoutes.SETTINGS_PERMISSIONS) {
            PermissionsHubScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(VivaRoutes.SETTINGS_CONTROLLER) {
            ControllerLogsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(VivaRoutes.SETTINGS_SKILLS) {
            SkillsPhaseScreen(onBack = { navController.popBackStack() })
        }

        composable(VivaRoutes.SETTINGS_ABOUT) {
            AboutVivaScreen(onBack = { navController.popBackStack() })
        }
    }
}

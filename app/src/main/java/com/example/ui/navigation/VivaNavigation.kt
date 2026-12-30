package com.example.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.domain.model.VivaRoutes
import com.example.ui.screens.AboutVivaScreen
import com.example.ui.screens.AiProvidersScreen
import com.example.ui.screens.ControllerLogsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PermissionsHubScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SkillsPhaseScreen
import com.example.ui.screens.VoiceDiagnosticsScreen
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel

@Composable
fun VivaNavGraph(
    viewModel: VivaViewModel,
    providerViewModel: ProviderViewModel,
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = VivaRoutes.HOME,
    ) {
        composable(VivaRoutes.HOME) {
            HomeScreen(
                viewModel = viewModel,
                providerViewModel = providerViewModel,
                onOpenSettings = { navController.navigate(VivaRoutes.SETTINGS) },
                onOpenProviderSettings = { navController.navigate(VivaRoutes.SETTINGS_PROVIDER) },
            )
        }

        composable(VivaRoutes.SETTINGS) {
            SettingsScreen(
                viewModel = viewModel,
                providerViewModel = providerViewModel,
                onBack = { navController.popBackStack() },
                onOpenProvider = { navController.navigate(VivaRoutes.SETTINGS_PROVIDER) },
                onOpenVoice = { navController.navigate(VivaRoutes.SETTINGS_VOICE) },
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
            VoiceDiagnosticsScreen(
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

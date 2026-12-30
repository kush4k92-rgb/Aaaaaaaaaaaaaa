package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.navigation.VivaNavGraph
import com.example.ui.theme.VivaTheme
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: VivaViewModel by viewModels {
        VivaViewModel.Factory((application as VivaApplication).container)
    }

    private val providerViewModel: ProviderViewModel by viewModels {
        ProviderViewModel.Factory((application as VivaApplication).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            VivaTheme {
                VivaNavGraph(
                    viewModel = viewModel,
                    providerViewModel = providerViewModel,
                )
            }
        }
    }
}

package com.example

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.NexusRelayApp
import com.example.ui.theme.NexusRelayTheme
import com.example.ui.viewmodel.MainViewModel

class MainActivity : FragmentActivity() {

    private val mainViewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as NexusApplication).repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themePreference by mainViewModel.themePreference.collectAsStateWithLifecycle()
            val dynamicColor by mainViewModel.dynamicColorEnabled.collectAsStateWithLifecycle()
            val flagSecureEnabled by mainViewModel.flagSecureEnabled.collectAsStateWithLifecycle()

            LaunchedEffect(flagSecureEnabled) {
                if (flagSecureEnabled) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            NexusRelayTheme(
                themePreference = themePreference,
                dynamicColor = dynamicColor
            ) {
                NexusRelayApp(repository = (application as NexusApplication).repository)
            }
        }
    }
}

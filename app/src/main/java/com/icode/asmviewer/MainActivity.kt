package com.icode.asmviewer

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.icode.asmviewer.data.ViewerViewModel
import com.icode.asmviewer.ui.MainScreen
import com.icode.asmviewer.ui.theme.AsmViewerTheme

class MainActivity : AppCompatActivity() {
    private val viewModel: ViewerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Compose BackHandler is the primary interceptor. This callback is a
        // fallback if composition misses the event (seen on Android 16/17
        // predictive back). navigateBack() is idempotent per press.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (viewModel.navigateBack()) return
                    isEnabled = false
                    try {
                        onBackPressedDispatcher.onBackPressed()
                    } finally {
                        isEnabled = true
                    }
                }
            },
        )
        setContent {
            AsmViewerTheme(darkTheme = viewModel.darkTheme) {
                MainScreen(viewModel)
            }
        }
    }
}

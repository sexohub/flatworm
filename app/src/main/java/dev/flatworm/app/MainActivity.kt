package dev.flatworm.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dev.flatworm.app.ui.FlatwormRoot
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.theme.FlatwormTheme

/**
 * The app's only Activity. Screen state lives in [FlatwormViewModel] and
 * terminal sessions live in the Application-scoped container, so rotation and
 * window resizes never destroy a running shell.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: FlatwormViewModel by viewModels {
        FlatwormViewModel.factory((application as FlatwormApp).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            FlatwormTheme {
                FlatwormRoot(viewModel)
            }
        }
    }
}

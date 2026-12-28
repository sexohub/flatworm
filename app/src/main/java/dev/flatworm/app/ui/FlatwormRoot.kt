package dev.flatworm.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.flatworm.app.ui.components.LogoGlyph
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.projects.ProjectsScreen
import dev.flatworm.app.ui.setup.SetupScreen
import dev.flatworm.app.ui.terminal.TerminalScreen
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Surface2

/**
 * Single-screen application shell. There is no navigation library and no
 * second product surface: [Screen] is a tiny sealed state machine and every
 * screen is a direct child of this composable.
 */
@Composable
fun FlatwormRoot(vm: FlatwormViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    // Android 13+: the foreground service notification needs POST_NOTIFICATIONS.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Denied is fine: the service still runs, the notification is just hidden. */ }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Returning from system battery/app settings: refresh the exemption state.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refreshBatteryStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(notice)
        vm.clearNotice()
    }

    Box(modifier = Modifier.fillMaxSize().background(ConsoleBg)) {
        when (val screen = state.screen) {
            Screen.Loading -> LoadingScreen()
            Screen.Setup -> SetupScreen(state, vm)
            Screen.Projects -> ProjectsScreen(state, vm)
            is Screen.Terminal -> TerminalScreen(state, vm)
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(12.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Surface2,
                contentColor = Ink,
                actionColor = dev.flatworm.app.ui.theme.Phosphor,
                shape = RoundedCornerShape(12.dp),
            )
        }

        // Global service/battery sheet, reachable from the status pill anywhere.
        ServiceSheet(state, vm)
    }
}

@Composable
private fun LoadingScreen() {
    val transition = rememberInfiniteTransition(label = "loading")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    Column(
        modifier = Modifier.fillMaxSize().background(ConsoleBg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LogoGlyph(58.dp)
        Spacer(Modifier.size(18.dp))
        MonoText(
            text = "flatworm",
            color = Ink,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.size(8.dp))
        MonoText(
            text = "> comprobando entorno Linux…",
            color = Muted,
            fontSize = 12.sp,
            modifier = Modifier.alpha(pulse),
        )
    }
}

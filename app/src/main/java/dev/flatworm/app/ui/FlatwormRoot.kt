package dev.flatworm.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.flatworm.app.files.ShareIntents
import dev.flatworm.app.ui.components.LogoGlyph
import dev.flatworm.app.ui.projects.ProjectsScreen
import dev.flatworm.app.ui.setup.SetupScreen
import dev.flatworm.app.ui.terminal.TerminalScreen
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Secondary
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

    // Nightly Archivos: SAF result for "Guardar en el teléfono" (file/zip/tree).
    val fileExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            vm.completeFileExport(uri)
        } else {
            vm.cancelFileExport()
        }
    }

    // Share / open-with requests computed by the ViewModel, launched here where
    // an Activity context is available. Requests are consumed before launching.
    LaunchedEffect(state.files.intentRequest) {
        val request = state.files.intentRequest ?: return@LaunchedEffect
        vm.consumeFileIntent()
        runCatching { ShareIntents.launch(context, request) }
            .onFailure { vm.postNotice("No hay aplicaciones disponibles para esta acción.") }
    }

    // SAF picker for "Guardar en el teléfono". The ViewModel moves the request
    // to activeExport so a recreation does not relaunch the picker in a loop.
    LaunchedEffect(state.files.exportRequest) {
        val request = state.files.exportRequest ?: return@LaunchedEffect
        val intent = runCatching { ShareIntents.buildExportIntent(request) }.getOrNull()
        if (intent == null) {
            vm.cancelFileExport()
            vm.postNotice("No se pudo preparar la exportación.")
            return@LaunchedEffect
        }
        vm.onFileExportLaunched()
        runCatching { fileExportLauncher.launch(intent) }
            .onFailure {
                vm.cancelFileExport()
                vm.postNotice("No hay una aplicación para elegir el destino.")
            }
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
                actionColor = Phosphor,
                shape = RoundedCornerShape(10.dp),
            )
        }

        // Global service/battery sheet, reachable from the status line anywhere.
        ServiceSheet(state, vm)
    }
}

@Composable
private fun LoadingScreen() {
    Column(
        modifier = Modifier.fillMaxSize().background(ConsoleBg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LogoGlyph(56.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Flatworm",
            color = Ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(14.dp), color = Phosphor, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Comprobando entorno…", color = Secondary, fontSize = 13.sp)
        }
    }
}

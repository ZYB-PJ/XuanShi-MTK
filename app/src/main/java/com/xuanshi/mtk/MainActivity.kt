package com.xuanshi.mtk

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xuanshi.mtk.model.ProtocolKind
import com.xuanshi.mtk.ui.BottomNav
import com.xuanshi.mtk.ui.FlashScreen
import com.xuanshi.mtk.ui.HomeScreen
import com.xuanshi.mtk.ui.MoreScreen
import com.xuanshi.mtk.ui.OperationOverlay
import com.xuanshi.mtk.ui.PartitionsScreen
import com.xuanshi.mtk.ui.StartupConsentGate
import com.xuanshi.mtk.ui.TerminalScreen
import com.xuanshi.mtk.ui.UnlockScreen
import com.xuanshi.mtk.ui.theme.Ink
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.PanelHigh
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary
import com.xuanshi.mtk.ui.theme.XuanShiTheme

class MainActivity : ComponentActivity() {
    private val forgeViewModel: MtkForgeViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        // Returning from the "all files access" Settings page must migrate old backups and
        // refresh the public directory without restarting the app.
        forgeViewModel.refreshBackupStorage()
        forgeViewModel.onAppResumed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent {
            XuanShiTheme {
                MtkForgeRoot(forgeViewModel)
            }
        }
    }
}

@Composable
private fun MtkForgeRoot(vm: MtkForgeViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var terminalProtocolName by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val terminalProtocol = terminalProtocolName?.let { runCatching { ProtocolKind.valueOf(it) }.getOrNull() }

    LaunchedEffect(state.notice?.id) {
        val notice = state.notice ?: return@LaunchedEffect
        try {
            snackbarHostState.showSnackbar(
                message = notice.text,
                withDismissAction = true,
                duration = if (notice.error) SnackbarDuration.Long else SnackbarDuration.Short,
            )
        } finally {
            vm.consumeNotice(notice.id)
        }
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        if (terminalProtocol != null) {
            TerminalScreen(
                state = state, vm = vm, protocol = terminalProtocol,
                onBack = { terminalProtocolName = null },
            )
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Ink,
                contentColor = TextPrimary,
                bottomBar = { BottomNav(tab) { tab = it } },
            ) { inner ->
                Box(Modifier.fillMaxSize().padding(inner)) {
                    when (tab) {
                        0 -> HomeScreen(
                            state = state, vm = vm,
                            onNavigateTab = { tab = it },
                            onOpenTerminal = { terminalProtocolName = it.name },
                        )
                        1 -> PartitionsScreen(state = state, vm = vm, onGoHome = { tab = 0 })
                        2 -> FlashScreen(state = state, vm = vm, onGoPartitions = { tab = 1 }, onGoHome = { tab = 0 })
                        3 -> UnlockScreen(state = state, vm = vm, onGoHome = { tab = 0 })
                        else -> MoreScreen(state = state, vm = vm, onOpenTerminal = { terminalProtocolName = it.name })
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (terminalProtocol == null) 82.dp else 6.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(16.dp),
                containerColor = PanelHigh,
                contentColor = TextPrimary,
                actionColor = Mint,
                dismissActionContentColor = TextSecondary,
            )
        }

        state.operation?.let { OperationOverlay(it) }
        StartupConsentGate()
    }
}

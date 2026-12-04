package com.qux.olo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Monitor
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.qux.olo.ui.components.OledSimulatorCard
import com.qux.olo.ui.screens.CustomizerScreen
import com.qux.olo.ui.screens.DashboardScreen
import com.qux.olo.ui.screens.LiveScreen
import com.qux.olo.ui.screens.StudioScreen
import com.qux.olo.ui.screens.SystemScreen
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloBlack
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSuccess
import com.qux.olo.ui.theme.OloSurface
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OloApp(vm: OloViewModel = viewModel()) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val frame by vm.oledFrame.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    var showDisplay by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onAppResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) { vm.events.collect { message -> snackbar.showSnackbar(message) } }

    LaunchedEffect(state.screen) {
        val target = state.screen.route
        val current = navController.currentDestination?.route
        if (current != null && current != target) {
            navController.navigate(target) {
                launchSingleTop = true
                popUpTo(navController.graph.startDestinationId) { saveState = true }
                restoreState = true
            }
        }
    }

    val casting = state.isCasting || state.studio.isCasting

    Scaffold(
        containerColor = OloBlack,
        topBar = {
            OloTopBar(
                connected = state.connection.connected || state.demoMode,
                casting = casting,
                onDisplay = { showDisplay = true },
            )
        },
        bottomBar = {
            Column {
                // Slim dismissible "Casting Live • Stop" banner above the nav bar.
                if (casting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OloAccent.copy(alpha = 0.12f))
                            .border(width = 1.dp, color = OloAccent.copy(alpha = 0.3f))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(OloSuccess))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Casting Live",
                            color = OloAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.TextButton(
                            onClick = {
                                if (state.isCasting) vm.toggleCasting()
                                if (state.studio.isCasting) vm.setStudioCasting(false)
                            },
                        ) { Text("Stop", color = OloDangerSafe, fontSize = 11.sp) }
                    }
                }

                if (state.screen == OloScreen.STUDIO) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OloSurface)
                            .border(width = 1.dp, color = OloBorder)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.material3.OutlinedButton(
                            onClick = vm::saveStudioAnimation,
                            enabled = state.studio.generatedFrames > 0 && !state.studio.isGenerating,
                            modifier = Modifier.weight(1f),
                        ) { Text("Save to OLO", fontSize = 11.sp) }
                        androidx.compose.material3.Button(
                            onClick = { vm.setStudioCasting(!state.studio.isCasting) },
                            enabled = state.studio.generatedFrames > 0,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                if (state.studio.isCasting) "Stop Cast" else "Cast Live",
                                fontSize = 11.sp,
                            )
                        }
                    }
                }

                NavigationBar(
                    containerColor = OloSurface,
                    tonalElevation = 0.dp,
                    modifier = Modifier.border(width = 1.dp, color = OloBorder),
                ) {
                    navTabs.forEach { tab ->
                        val selected = when (tab.tab) {
                            NavTab.HOME -> state.screen == OloScreen.DASHBOARD
                            NavTab.CREATE -> state.screen == OloScreen.STUDIO
                            NavTab.LIVE -> state.screen == OloScreen.LIVE
                            NavTab.SETTINGS -> state.screen == OloScreen.SYSTEM
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = { vm.selectScreen(tab.screen) },
                            icon = { Icon(tab.icon, tab.label) },
                            label = {
                                Text(
                                    tab.label,
                                    fontSize = 9.sp,
                                    letterSpacing = 0.4.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip,
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = OloAccent,
                                selectedTextColor = OloAccent,
                                indicatorColor = OloAccent.copy(alpha = 0.14f),
                                unselectedIconColor = OloSecondaryDim,
                                unselectedTextColor = OloSecondaryDim,
                            ),
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = OloScreen.DASHBOARD.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            composable(OloScreen.DASHBOARD.route) { DashboardScreen(state, vm) }
            composable(OloScreen.CUSTOMIZER.route) { CustomizerScreen(state, vm) }
            composable(OloScreen.STUDIO.route) { StudioScreen(state, vm) }
            composable(OloScreen.LIVE.route) { LiveScreen(state, vm) }
            composable(OloScreen.SYSTEM.route) { SystemScreen(state, vm) }
        }
    }

    if (showDisplay) {
        ModalBottomSheet(
            onDismissRequest = { showDisplay = false },
            sheetState = sheetState,
            containerColor = OloBlack,
            dragHandle = null,
        ) {
            Column(Modifier.padding(16.dp)) {
                OledSimulatorCard(
                    state = state,
                    frame = frame,
                    onTint = vm::setTint,
                    onInvert = vm::setInvert,
                    onContrast = vm::setContrast,
                    onGrid = vm::setShowGrid,
                    onBloom = vm::setBloom,
                    onReplayBoot = vm::replayBoot,
                    onToggleSleep = { if (state.sleeping) vm.wake() else vm.sleepNow() },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

private val OloDangerSafe = Color(0xFFFF6B6B)

private enum class NavTab { HOME, CREATE, LIVE, SETTINGS }

private data class NavTabDef(val tab: NavTab, val label: String, val icon: ImageVector, val screen: OloScreen)

private val navTabs = listOf(
    NavTabDef(NavTab.HOME, "Home", Icons.Outlined.Home, OloScreen.DASHBOARD),
    NavTabDef(NavTab.CREATE, "Create", Icons.Outlined.Add, OloScreen.STUDIO),
    NavTabDef(NavTab.LIVE, "Live", Icons.Outlined.GraphicEq, OloScreen.LIVE),
    NavTabDef(NavTab.SETTINGS, "Settings", Icons.Outlined.Settings, OloScreen.SYSTEM),
)

@Composable
private fun OloTopBar(connected: Boolean, casting: Boolean, onDisplay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OloBlack)
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "OLO",
            color = OloWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 3.sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(7.dp))
        Column {
            Text(
                "by QuX Labs",
                color = OloSecondary,
                fontSize = 9.sp,
                letterSpacing = 0.6.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.weight(1f))

        // Connection pill: single line, never wraps.
        ConnectionPill(connected = connected, casting = casting)
        Spacer(Modifier.width(8.dp))
        // Display button: open the OLED preview sheet.
        androidx.compose.material3.TextButton(
            onClick = onDisplay,
            modifier = Modifier
                .height(38.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(OloSurfaceHigh)
                .border(1.dp, OloBorder, RoundedCornerShape(9.dp)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Outlined.Monitor, null, tint = OloAccent, modifier = Modifier.size(16.dp))
                Text(
                    "Display",
                    color = OloAccent,
                    fontSize = 9.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun ConnectionPill(connected: Boolean, casting: Boolean) {
    val (text, color) = when {
        casting -> "Live" to OloAccent
        connected -> "Connected" to OloSuccess
        else -> "Offline" to OloSecondaryDim
    }
    androidx.compose.material3.Surface(
        color = color.copy(alpha = 0.11f),
        shape = RoundedCornerShape(5.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(5.dp))
            Text(
                text,
                color = color,
                fontSize = 9.sp,
                letterSpacing = 0.8.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

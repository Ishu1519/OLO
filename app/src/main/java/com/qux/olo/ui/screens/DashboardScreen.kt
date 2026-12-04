package com.qux.olo.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qux.olo.data.SavedAnimation
import com.qux.olo.ui.OloScreen
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.OloViewModel
import com.qux.olo.ui.components.InfoLine
import com.qux.olo.ui.components.MiniOledThumbnail
import com.qux.olo.ui.components.OloChip
import com.qux.olo.ui.components.SectionCard
import com.qux.olo.ui.components.StatusPill
import com.qux.olo.ui.components.TactileButton
import com.qux.olo.ui.render.formatBytes
import com.qux.olo.ui.render.formatSteps
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloDanger
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSuccess
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow

@Composable
fun DashboardScreen(state: OloUiState, vm: OloViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "DASHBOARD",
                        color = OloWhite,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        "Wearable status, face and animation library",
                        color = OloSecondaryDim,
                        fontSize = 10.sp,
                    )
                }
                StatusPill(
                    if (state.connection.connected) "ONLINE" else "OFFLINE",
                    if (state.connection.connected) OloSuccess else OloDanger,
                )
            }
        }

        item {
            SectionCard(
                title = "Device link",
                subtitle = if (state.demoMode) "Built-in ESP-12 simulator" else "Real ESP-12 over Wi-Fi",
                trailing = {
                    StatusPill(if (state.demoMode) "DEMO" else "HARDWARE", if (state.demoMode) OloAccent else OloYellow)
                },
            ) {
                InfoLine("IP address", state.connection.ip)
                InfoLine("SSID", state.connection.ssid ?: "—")
                InfoLine("Firmware", state.connection.firmware)
                InfoLine(
                    "Signal",
                    if (state.connection.connected) "${state.connection.rssi} dBm" else "no link",
                    if (state.connection.connected) OloSuccess else OloSecondary,
                )
                InfoLine(
                    "Last sync",
                    state.connection.lastSyncEpochSec?.let { "epoch ${it}" } ?: "not synced yet",
                    if (state.connection.lastSyncEpochSec != null) OloAccent else OloSecondaryDim,
                )
                if (state.connection.error != null) {
                    Text(
                        state.connection.error,
                        color = OloDanger,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Sync now",
                        vm::syncNow,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Sync,
                    )
                    TactileButton(
                        "Refresh",
                        vm::refreshStatus,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Refresh,
                        filled = false,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Live metrics",
                subtitle = if (state.stepsSimulated) "Steps are simulated until the sensor is granted" else "Real phone sensors",
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        icon = Icons.Outlined.BatteryFull,
                        value = "${state.battery}%",
                        label = if (state.charging) "CHARGING" else "BATTERY",
                        color = if (state.charging) OloSuccess else OloAccent,
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        icon = Icons.Outlined.DirectionsWalk,
                        value = formatSteps(state.steps),
                        label = if (state.stepsSimulated) "DEMO STEPS" else "STEPS",
                        color = OloWhite,
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        icon = Icons.Outlined.Cloud,
                        value = "${state.weatherTemp}°C",
                        label = "WEATHER",
                        color = OloYellow,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        if (state.sleeping) "Wake display" else "Sleep display",
                        { if (state.sleeping) vm.wake() else vm.sleepNow() },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Bedtime,
                        filled = false,
                    )
                    TactileButton(
                        "Replay boot",
                        vm::replayBoot,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Replay,
                        filled = false,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Wearable face",
                subtitle = "Active face selector + modular widgets",
                trailing = {
                    StatusPill("${state.customizer.visibleWidgetCount} WIDGETS", OloAccent)
                },
            ) {
                // ACTIVE FACE selector
                Text("ACTIVE FACE", color = OloSecondaryDim, fontSize = 8.sp, letterSpacing = 1.2.sp)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OloChip(
                        "Watch Face",
                        selected = state.activeAnimationId == null && !state.sleeping,
                        onClick = { vm.selectAnimation(null); vm.wake() },
                        modifier = Modifier.weight(1f),
                    )
                    OloChip(
                        "Saved Animation",
                        selected = state.activeAnimationId != null,
                        onClick = { state.savedAnimations.firstOrNull()?.let { vm.selectAnimation(it.id) } },
                        modifier = Modifier.weight(1f),
                    )
                    OloChip(
                        "Blank",
                        selected = state.sleeping,
                        onClick = { vm.sleepNow() },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                InfoLine("Font", state.customizer.fontStyle.label + " • " + state.customizer.fontStyle.detail)
                InfoLine("Clock", if (state.customizer.use24Hour) "24-hour" else "12-hour")
                InfoLine("Burn-in shift", if (state.customizer.burnInShift) "enabled" else "off")
                InfoLine(
                    "Active animation",
                    state.activeAnimation?.name ?: "live dashboard",
                    if (state.activeAnimation != null) OloYellow else OloSecondary,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Open customizer",
                        { vm.selectScreen(OloScreen.CUSTOMIZER) },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Tune,
                    )
                    TactileButton(
                        "Push layout",
                        vm::pushLayout,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Send,
                        filled = false,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Animation library",
                subtitle = "${formatBytes(state.storageUsedBytes)} used • ${state.storageFreeFrames} frames free",
                trailing = {
                    StatusPill("${state.savedAnimations.size} FILES", OloSecondary)
                },
            ) {
                if (state.savedAnimations.isEmpty()) {
                    Text(
                        "No animations yet. Restore the three demo animations to get started.",
                        color = OloSecondary,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    TactileButton("Restore demos", vm::restoreDemoAnimations, filled = false)
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.savedAnimations, key = { it.id }) { animation ->
                            AnimationTile(
                                animation = animation,
                                selected = state.activeAnimationId == animation.id,
                                onSelect = {
                                    vm.selectAnimation(if (state.activeAnimationId == animation.id) null else animation.id)
                                },
                                onDelete = { vm.deleteAnimation(animation.id) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OloChip(
                            "Live dashboard",
                            selected = state.activeAnimationId == null,
                            onClick = { vm.selectAnimation(null) },
                        )
                        OloChip(
                            "Restore demos",
                            selected = false,
                            onClick = vm::restoreDemoAnimations,
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Notification overlay",
                subtitle = "Priority 0x02 appears above every face for five seconds",
                trailing = {
                    StatusPill(
                        if (state.live.notificationAccess) "ACCESS ON" else "ACCESS OFF",
                        if (state.live.notificationAccess) OloSuccess else OloSecondaryDim,
                    )
                },
            ) {
                Text(
                    state.live.lastNotification ?: "No mirrored notification yet.",
                    color = if (state.live.lastNotification == null) OloSecondaryDim else OloWhite,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Test overlay",
                        vm::sendTestNotification,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Notifications,
                    )
                    TactileButton(
                        "Live cast",
                        { vm.selectScreen(OloScreen.LIVE) },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Timer,
                        filled = false,
                    )
                }
            }
        }

        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun MetricTile(
    icon: ImageVector,
    value: String,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = OloSurfaceHigh,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(1.dp, OloBorder),
    ) {
        Column(Modifier.padding(horizontal = 9.dp, vertical = 9.dp)) {
            Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.height(5.dp))
            Text(value, color = OloWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(label, color = OloSecondaryDim, fontSize = 8.sp, letterSpacing = 0.8.sp)
        }
    }
}

@Composable
private fun AnimationTile(
    animation: SavedAnimation,
    selected: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        onClick = onSelect,
        modifier = Modifier.width(146.dp),
        color = if (selected) OloAccent.copy(alpha = 0.09f) else OloSurfaceHigh,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) OloAccent else OloBorder),
    ) {
        Column(Modifier.padding(7.dp)) {
            MiniOledThumbnail(
                pixels = animation.frameAt(0L),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        animation.name,
                        color = OloWhite,
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                    Text(
                        "${animation.frameCount} fr • ${animation.fps} fps",
                        color = OloSecondaryDim,
                        fontSize = 8.sp,
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                    Icon(
                        Icons.Outlined.Delete,
                        "Delete ${animation.name}",
                        tint = OloSecondaryDim,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

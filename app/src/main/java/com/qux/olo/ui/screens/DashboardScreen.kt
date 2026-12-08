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
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Games
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qux.olo.core.model.OloGameScores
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
import com.qux.olo.ui.render.CustomizerFaceRenderer
import com.qux.olo.ui.render.formatBytes
import com.qux.olo.ui.render.formatSteps
import com.qux.olo.core.oled.OledFramebuffer
import kotlinx.coroutines.delay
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
            MainFaceCustomizerCard(state, vm)
        }

        item {
            SectionCard(
                title = "Device link",
                subtitle = "Real OLO over Wi-Fi",
                trailing = {
                    StatusPill("HARDWARE", OloYellow)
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
                title = "Pocket games",
                subtitle = "Offline play on OLO • hold button 2.5s to exit",
                trailing = {
                    StatusPill("OFFLINE", OloYellow)
                },
            ) {
                Text(
                    "Five procedural games run directly on OLO. No phone CPU, no storage — just OLO.",
                    color = OloSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
                Spacer(Modifier.height(9.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OloGameScores.GAME_NAMES.forEachIndexed { index, name ->
                        PocketGameRow(
                            gameId = index,
                            name = name,
                            best = state.gameScores.highScore(index),
                            onPlay = { vm.launchGameOnOlo(index) },
                        )
                    }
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
                title = "Animation library",
                subtitle = "${formatBytes(state.storageUsedBytes)} used • ${state.storageFreeFrames} frames free",
                trailing = {
                    StatusPill("${state.savedAnimations.size} FILES", OloSecondary)
                },
            ) {
                if (state.savedAnimations.isEmpty()) {
                    Text(
                        "No animations yet. Restore the built-in animation to get started.",
                        color = OloSecondary,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    TactileButton("Restore animation", vm::restoreSampleAnimations, filled = false)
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
                            "Restore samples",
                            selected = false,
                            onClick = vm::restoreSampleAnimations,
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
private fun MainFaceCustomizerCard(state: OloUiState, vm: OloViewModel) {
    val c = state.customizer
    SectionCard(
        title = "Main face",
        subtitle = "What OLO shows after the startup logo",
        trailing = {
            StatusPill(
                when (c.faceMode) {
                    1 -> "EMO ROBOT"
                    2 -> "SAVED ANIMATION"
                    3 -> "MINIMAL CLOCK"
                    else -> "CUSTOM WATCH"
                },
                OloAccent,
            )
        },
    ) {
        MainFacePreview(state)
        Spacer(Modifier.height(10.dp))

        ChipGroup(
            "Face mode",
            listOf(0 to "Custom Watch", 1 to "Emo Robot", 2 to "Saved Animation", 3 to "Minimal Clock"),
            c.faceMode,
            vm::setFaceMode,
        )

        if (c.faceMode == 0) {
            ChipGroup(
                "Clock style",
                listOf(0 to "Big Digital", 1 to "Center Minimal", 2 to "Split Time+Date", 3 to "Analog Dial", 4 to "Hidden"),
                c.clockStyle,
                vm::setClockStyle,
            )
            val slotOptions = listOf(0 to "Off", 1 to "Date", 2 to "Battery %", 3 to "Steps", 4 to "Weather", 5 to "Day")
            ChipGroup("Top left", slotOptions, c.topLeftSlot, vm::setTopLeftSlot)
            ChipGroup("Top right", slotOptions, c.topRightSlot, vm::setTopRightSlot)
            ChipGroup(
                "Bottom row",
                listOf(0 to "Off", 1 to "Date", 2 to "Steps + Weather", 3 to "Battery Bar", 4 to "Visualizer"),
                c.bottomSlot,
                vm::setBottomSlot,
            )
        }

        Text("Display", color = OloSecondaryDim, fontSize = 8.sp, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(5.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                OloChip("24h", selected = c.use24Hour, onClick = { vm.setUse24Hour(true) })
            }
            item {
                OloChip("12h", selected = !c.use24Hour, onClick = { vm.setUse24Hour(false) })
            }
            item {
                OloChip("Seconds", selected = c.showSeconds, onClick = { vm.setShowSeconds(!c.showSeconds) })
            }
            item {
                OloChip("Border", selected = c.showBorder, onClick = { vm.setShowBorder(!c.showBorder) })
            }
            item {
                OloChip("Invert", selected = c.invertDisplay, onClick = { vm.setInvertDisplay(!c.invertDisplay) })
            }
            item {
                OloChip("Burn-in shift", selected = c.burnInShift, onClick = { vm.setCustomizerBurnIn(!c.burnInShift) })
            }
        }
        Spacer(Modifier.height(10.dp))
        TactileButton(
            "Sync main face",
            vm::syncMainFace,
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Outlined.Send,
        )
    }
}

@Composable
private fun ChipGroup(label: String, options: List<Pair<Int, String>>, selected: Int, onPick: (Int) -> Unit) {
    Text(label.uppercase(), color = OloSecondaryDim, fontSize = 8.sp, letterSpacing = 1.2.sp)
    Spacer(Modifier.height(5.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(options) { (value, text) ->
            OloChip(text, selected = selected == value, onClick = { onPick(value) })
        }
    }
    Spacer(Modifier.height(9.dp))
}

@Composable
private fun MainFacePreview(state: OloUiState) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(200)
        }
    }
    val startedAt = remember { System.currentTimeMillis() }
    val fb = remember { OledFramebuffer() }
    val c = state.customizer
    val pixels = remember(
        nowMs, c, state.battery, state.charging, state.steps,
        state.weatherTemp, state.weatherIcon, state.connection.connected, state.savedAnimations,
    ) {
        fb.clear()
        CustomizerFaceRenderer.renderMainFace(fb, state, nowMs, nowMs - startedAt)
        fb.pixels.copyOf()
    }
    MiniOledThumbnail(pixels = pixels, tint = state.tint, modifier = Modifier.fillMaxWidth())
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

@Composable
private fun PocketGameRow(
    gameId: Int,
    name: String,
    best: Int,
    onPlay: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = OloSurfaceHigh,
            border = BorderStroke(1.dp, OloBorder),
            modifier = Modifier.size(38.dp),
        ) {
            Icon(
                gameIcon(gameId),
                null,
                tint = OloAccent,
                modifier = Modifier.size(20.dp).padding(9.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = OloWhite,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                if (best > 0) bestScoreLabel(gameId, best) else "NO BEST YET",
                color = OloSecondaryDim,
                fontSize = 9.sp,
                letterSpacing = 0.6.sp,
            )
        }
        TactileButton(
            "Play",
            onPlay,
            modifier = Modifier.width(92.dp),
            icon = Icons.Outlined.PlayArrow,
        )
    }
}

@Composable
private fun gameIcon(gameId: Int): ImageVector = when (gameId) {
    OloGameScores.GAME_DINO -> Icons.Outlined.DirectionsRun
    OloGameScores.GAME_FLAPPY -> Icons.Outlined.Games
    OloGameScores.GAME_DICE -> Icons.Outlined.Bolt
    OloGameScores.GAME_REFLEX -> Icons.Outlined.Speed
    OloGameScores.GAME_SHAKE -> Icons.Outlined.Timer
    else -> Icons.Outlined.Games
}

private fun bestScoreLabel(gameId: Int, best: Int): String = when (gameId) {
    OloGameScores.GAME_REFLEX -> "${best}ms"
    else -> "BEST ${best}"
}

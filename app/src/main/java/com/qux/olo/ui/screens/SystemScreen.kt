package com.qux.olo.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.OloViewModel
import com.qux.olo.ui.components.DangerText
import com.qux.olo.ui.components.InfoLine
import com.qux.olo.ui.components.LabeledSlider
import com.qux.olo.ui.components.SectionCard
import com.qux.olo.ui.components.StatusPill
import com.qux.olo.ui.components.TactileButton
import com.qux.olo.ui.components.ToggleRow
import com.qux.olo.ui.render.formatBytes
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
fun SystemScreen(state: OloUiState, vm: OloViewModel) {
    val context = LocalContext.current
    val firmwareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.selectFirmware(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        item {
            Row {
                Column(Modifier.weight(1f)) {
                    Text(
                        "SYSTEM",
                        color = OloWhite,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        "Connection, power, storage and OTA",
                        color = OloSecondaryDim,
                        fontSize = 10.sp,
                    )
                }
                StatusPill(
                    "HARDWARE",
                    OloAccent,
                )
            }
        }

        item {
            SectionCard(
                title = "Device link",
                subtitle = "Wi-Fi link to your OLO",
                trailing = {
                    StatusPill(
                        if (state.connection.connected) "CONNECTED" else "OFFLINE",
                        if (state.connection.connected) OloSuccess else OloDanger,
                    )
                },
            ) {
                OutlinedTextField(
                    value = state.system.ip,
                    onValueChange = vm::setIp,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("OLO IP address", fontSize = 10.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Wifi, null, tint = OloSecondary) },
                    shape = RoundedCornerShape(9.dp),
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(
                        value = state.system.ssid,
                        onValueChange = vm::setSsid,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("SSID", fontSize = 10.sp) },
                        shape = RoundedCornerShape(9.dp),
                    )
                    OutlinedTextField(
                        value = state.system.password,
                        onValueChange = vm::setPassword,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Password", fontSize = 10.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(9.dp),
                    )
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    "Hardware mode: first join the OLO Wi-Fi network (SSID ${state.system.ssid}, " +
                        "password shown above) from Android Wi-Fi settings, then return and tap Connect. " +
                        "The IP, SSID and password fields are informational.",
                    color = OloSecondaryDim,
                    fontSize = 9.sp,
                    lineHeight = 13.sp,
                )
                Spacer(Modifier.height(6.dp))
                TactileButton(
                    "Open Wi-Fi settings",
                    {
                        context.startActivity(
                            Intent(Settings.ACTION_WIFI_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Outlined.Settings,
                    filled = false,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Connect",
                        { vm.connectToDevice() },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Cable,
                    )
                    TactileButton(
                        "Disconnect",
                        vm::disconnectDevice,
                        modifier = Modifier.weight(1f),
                        filled = false,
                        color = OloDanger,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Sync",
                        vm::syncNow,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Sync,
                        filled = false,
                    )
                    TactileButton(
                        "Status",
                        vm::refreshStatus,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Refresh,
                        filled = false,
                    )
                }
                Spacer(Modifier.height(6.dp))
                InfoLine("Firmware", state.connection.firmware)
                InfoLine("RSSI", "${state.connection.rssi} dBm")
                InfoLine("Last sync", state.connection.lastSyncEpochSec?.toString() ?: "never")
                if (state.connection.error != null) {
                    DangerText(state.connection.error ?: "")
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    "Device Sound Effects",
                    state.system.soundEffects,
                    vm::setSoundEffects,
                    subtitle = "8-bit chimes for button taps, shakes, Emo moods and games",
                    icon = Icons.Outlined.VolumeUp,
                )
            }
        }

        item {
            SectionCard(
                title = "Flash storage",
                subtitle = "OLO Storage shared by every .anim file",
                trailing = {
                    StatusPill("${state.savedAnimations.size} FILES", OloSecondary)
                },
            ) {
                val used = state.storageUsedBytes.coerceAtLeast(0)
                val total = state.storageTotalBytes.coerceAtLeast(1)
                val fraction = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    color = if (fraction > 0.9f) OloDanger else OloAccent,
                    trackColor = OloSurfaceHigh,
                )
                Spacer(Modifier.height(7.dp))
                InfoLine("Used", "${formatBytes(used)} / ${formatBytes(total)}")
                InfoLine("Free", "${formatBytes((total - used).coerceAtLeast(0))} • ${state.storageFreeFrames} frames", OloSuccess)
                InfoLine("System reserve", formatBytes(1_150_000L))
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Refresh",
                        vm::refreshStatus,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Refresh,
                        filled = false,
                    )
                    TactileButton(
                        "Restore animation",
                        vm::restoreSampleAnimations,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.RestartAlt,
                        filled = false,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Power & burn-in",
                subtitle = "Auto sleep is real; the pinned preview can be woken by any control",
                trailing = {
                    StatusPill(if (state.sleeping) "ASLEEP" else "AWAKE", if (state.sleeping) OloYellow else OloSuccess)
                },
            ) {
                ToggleRow(
                    "Auto sleep",
                    state.system.autoSleep,
                    vm::setAutoSleep,
                    subtitle = "Blank the OLED after inactivity",
                    icon = Icons.Outlined.Bedtime,
                )
                LabeledSlider(
                    label = "Sleep timeout",
                    valueText = "${state.system.sleepTimeoutSec}s",
                    value = state.system.sleepTimeoutSec.toFloat(),
                    range = 10f..300f,
                    onValueChange = { vm.setSleepTimeout(it.toInt()) },
                    accent = OloYellow,
                )
                ToggleRow(
                    "Burn-in shift",
                    state.system.burnInShift,
                    vm::setSystemBurnIn,
                    subtitle = "Pixel-shift all faces every 30 seconds",
                )
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Sleep now",
                        vm::sleepNow,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Bedtime,
                        filled = false,
                    )
                    TactileButton(
                        "Wake",
                        vm::wake,
                        modifier = Modifier.weight(1f),
                        filled = false,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "OTA firmware",
                subtitle = "POST /ota streams the raw image with live progress",
                trailing = {
                    StatusPill(
                        when {
                            state.system.otaProgress != null -> "FLASHING"
                            state.system.otaReady -> "READY"
                            else -> "IDLE"
                        },
                        when {
                            state.system.otaProgress != null -> OloYellow
                            state.system.otaReady -> OloSuccess
                            else -> OloSecondaryDim
                        },
                    )
                },
            ) {
                ToggleRow(
                    "OTA mode",
                    state.system.otaMode,
                    vm::setOtaMode,
                    subtitle = "Show OTA status on the 128×64 panel",
                    icon = Icons.Outlined.SystemUpdate,
                )
                Spacer(Modifier.height(6.dp))
                if (state.system.otaFileName != null) {
                    InfoLine("Image", state.system.otaFileName ?: "")
                    InfoLine("Size", formatBytes(state.system.otaFileSize.toLong()))
                } else {
                    Text(
                        "No .bin selected. Choose an OLO firmware .bin to enable OTA.",
                        color = OloSecondary,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                    )
                }
                val progress = state.system.otaProgress
                if (progress != null) {
                    Spacer(Modifier.height(7.dp))
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(9.dp),
                        color = OloAccent,
                        trackColor = OloSurfaceHigh,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${(progress * 100).toInt()}% • ${state.system.otaStatus}",
                        color = OloAccent,
                        fontSize = 10.sp,
                    )
                } else {
                    Spacer(Modifier.height(5.dp))
                    Text(state.system.otaStatus, color = OloSecondary, fontSize = 10.sp)
                }
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    TactileButton(
                        "Choose .bin",
                        { firmwareLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.FolderOpen,
                        filled = false,
                        enabled = state.system.otaProgress == null,
                    )
                    TactileButton(
                        "Clear",
                        vm::clearFirmware,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Delete,
                        filled = false,
                        enabled = state.system.otaProgress == null && (state.system.otaFileName != null || state.system.otaReady),
                    )
                }
                Spacer(Modifier.height(7.dp))
                TactileButton(
                    if (state.system.otaProgress != null) "Flashing…" else "Flash OTA image",
                    vm::flashFirmware,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Outlined.CloudUpload,
                    enabled = state.system.otaProgress == null,
                )
                Spacer(Modifier.height(7.dp))
                InfoLine("Current firmware", state.system.firmwareVersion, OloAccent)
                InfoLine("Protocol", "HTTP /sync /upload /layout /status /ota")
            }
        }

        item {
            SectionCard(
                title = "Protocol reference",
                subtitle = "Every transport is implemented; Demo Mode answers without hardware",
            ) {
                InfoLine("Live frame", "Direct Link • 1,025 B • 0x01")
                InfoLine("Overlay", "Direct Link • 1,025 B • 0x02")
                InfoLine("Layout", "POST /layout • 16-byte /layout.bin")
                InfoLine("Animation", "POST /upload?name=… • QX header")
                InfoLine("Sync", "POST /sync • epoch/tz/temp/icon/steps/batt/chg")
                InfoLine("Status", "GET /status • JSON or CSV")
                InfoLine("Config", "GET/POST /config • persistent /config.bin")
                InfoLine("Scores", "GET /scores • POST /launch_game?id=0..4")
                Spacer(Modifier.height(5.dp))
                Text(
                    "OLO by QuX Labs • firmware 2.0.0",
                    color = OloSecondaryDim,
                    fontSize = 9.sp,
                    letterSpacing = 0.5.sp,
                )
            }
        }

        item { Spacer(Modifier.height(4.dp)) }
    }
}

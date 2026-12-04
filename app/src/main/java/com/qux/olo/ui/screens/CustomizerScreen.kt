package com.qux.olo.ui.screens

import android.Manifest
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qux.olo.core.oled.PixelFontSize
import com.qux.olo.ui.FaceWidget
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.OloViewModel
import com.qux.olo.ui.components.LabeledSlider
import com.qux.olo.ui.components.OloChip
import com.qux.olo.ui.components.SectionCard
import com.qux.olo.ui.components.StatusPill
import com.qux.olo.ui.components.TactileButton
import com.qux.olo.ui.components.ToggleRow
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSuccess
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow

@Composable
fun CustomizerScreen(state: OloUiState, vm: OloViewModel) {
    val stepPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.refreshStepPermission() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        item {
            Row {
                Column(Modifier.weight(1f)) {
                    Text(
                        "CUSTOMIZER",
                        color = OloWhite,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        "Modular face builder • live 128×64 preview",
                        color = OloSecondaryDim,
                        fontSize = 10.sp,
                    )
                }
                StatusPill("${state.customizer.visibleWidgetCount} WIDGETS", OloAccent)
            }
        }

        item {
            SectionCard(
                title = "Widgets",
                subtitle = "Tap any switch and watch the pinned OLED update instantly",
            ) {
                FaceWidget.entries.forEach { widget ->
                    ToggleRow(
                        title = widget.label,
                        subtitle = widgetSubtitle(widget, state),
                        checked = isWidgetVisible(state, widget),
                        onCheckedChange = { vm.toggleWidget(widget, it) },
                        icon = widgetIcon(widget),
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OloChip(
                        "All",
                        selected = false,
                        onClick = {
                            FaceWidget.entries.forEach { widget ->
                                if (widget != FaceWidget.BACKGROUND) vm.toggleWidget(widget, true)
                            }
                        },
                    )
                    OloChip(
                        "Clock only",
                        selected = false,
                        onClick = {
                            FaceWidget.entries.forEach { widget ->
                                vm.toggleWidget(widget, widget == FaceWidget.TIME)
                            }
                        },
                    )
                    OloChip(
                        "Minimal",
                        selected = false,
                        onClick = {
                            vm.toggleWidget(FaceWidget.TIME, true)
                            vm.toggleWidget(FaceWidget.WEATHER, false)
                            vm.toggleWidget(FaceWidget.STEPS, false)
                            vm.toggleWidget(FaceWidget.BATTERY, false)
                            vm.toggleWidget(FaceWidget.TIMER, false)
                            vm.toggleWidget(FaceWidget.BACKGROUND, false)
                        },
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Typography",
                subtitle = "Four bundled bitmap faces, rendered without anti-aliasing",
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(PixelFontSize.entries) { font ->
                        OloChip(
                            "${font.label} ${font.detail}",
                            selected = state.customizer.fontStyle == font,
                            onClick = { vm.setCustomizerFont(font) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                ToggleRow(
                    "24-hour clock",
                    state.customizer.use24Hour,
                    vm::setUse24Hour,
                    subtitle = "Switch to 12-hour with AM/PM on the face",
                    icon = Icons.Outlined.Schedule,
                )
                ToggleRow(
                    "Burn-in shift",
                    state.customizer.burnInShift,
                    vm::setCustomizerBurnIn,
                    subtitle = "Nudges the face by one pixel every 30 seconds",
                    icon = Icons.Outlined.Layers,
                )
            }
        }

        item {
            SectionCard(
                title = "Focus timer",
                subtitle = "A real countdown rendered into the OLED widget",
                trailing = {
                    StatusPill(
                        if (state.customizer.timerRunning) "RUNNING" else "PAUSED",
                        if (state.customizer.timerRunning) OloSuccess else OloSecondaryDim,
                    )
                },
            ) {
                Text(
                    timerText(state.customizer.timerRemainingSec),
                    color = OloAccent,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                )
                LabeledSlider(
                    label = "Duration",
                    valueText = "${state.customizer.timerMinutes} min",
                    value = state.customizer.timerMinutes.toFloat(),
                    range = 1f..120f,
                    onValueChange = { vm.setTimerMinutes(it.toInt()) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        if (state.customizer.timerRunning) "Pause" else "Start",
                        vm::toggleTimer,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Timer,
                    )
                    TactileButton(
                        "Reset",
                        vm::resetTimer,
                        modifier = Modifier.weight(1f),
                        filled = false,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Background animation",
                subtitle = "Layer a saved .anim behind the live widgets",
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        OloChip(
                            "None",
                            selected = !state.customizer.showBackground,
                            onClick = { vm.setBackgroundAnimation(null) },
                        )
                    }
                    items(state.savedAnimations, key = { it.id }) { animation ->
                        OloChip(
                            animation.name,
                            selected = state.customizer.showBackground &&
                                state.customizer.backgroundAnimationId == animation.id,
                            onClick = { vm.setBackgroundAnimation(animation.id) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (state.customizer.showBackground) {
                        "The selected animation is composited first, then widget knockouts are applied."
                    } else {
                        "Background is off. Widgets render on a clean black panel."
                    },
                    color = OloSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }

        item {
            SectionCard(
                title = "Step sensor",
                subtitle = "Demo steps run until the real sensor is available",
                trailing = {
                    StatusPill(
                        when {
                            !state.customizer.stepSensorAvailable -> "NO SENSOR"
                            state.customizer.stepPermissionGranted -> "LIVE"
                            else -> "PERMISSION"
                        },
                        when {
                            !state.customizer.stepSensorAvailable -> OloSecondaryDim
                            state.customizer.stepPermissionGranted -> OloSuccess
                            else -> OloYellow
                        },
                    )
                },
            ) {
                Text(
                    when {
                        !state.customizer.stepSensorAvailable ->
                            "This phone has no step-counter sensor. OLO keeps using its 6,420-step demo baseline."
                        state.customizer.stepPermissionGranted ->
                            "Activity recognition is granted. Real step counts are now feeding the face."
                        else ->
                            "Grant activity recognition to replace the demo counter with your real step count."
                    },
                    color = OloSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(8.dp))
                TactileButton(
                    if (state.customizer.stepPermissionGranted) "Refresh sensor" else "Grant permission",
                    {
                        if (state.customizer.stepPermissionGranted) {
                            vm.refreshStepPermission()
                        } else {
                            stepPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                        }
                    },
                    filled = false,
                    enabled = state.customizer.stepSensorAvailable,
                )
            }
        }

        item {
            TactileButton(
                "Apply 16-byte layout to device",
                vm::pushLayout,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                icon = Icons.Outlined.Send,
            )
        }

        item { Spacer(Modifier.height(4.dp)) }
    }
}

private fun isWidgetVisible(state: OloUiState, widget: FaceWidget): Boolean = when (widget) {
    FaceWidget.TIME -> state.customizer.showTime
    FaceWidget.WEATHER -> state.customizer.showWeather
    FaceWidget.STEPS -> state.customizer.showSteps
    FaceWidget.BATTERY -> state.customizer.showBattery
    FaceWidget.TIMER -> state.customizer.showTimer
    FaceWidget.BACKGROUND -> state.customizer.showBackground
}

private fun widgetIcon(widget: FaceWidget): ImageVector = when (widget) {
    FaceWidget.TIME -> Icons.Outlined.Schedule
    FaceWidget.WEATHER -> Icons.Outlined.Cloud
    FaceWidget.STEPS -> Icons.Outlined.DirectionsWalk
    FaceWidget.BATTERY -> Icons.Outlined.BatteryFull
    FaceWidget.TIMER -> Icons.Outlined.Timer
    FaceWidget.BACKGROUND -> Icons.Outlined.Layers
}

private fun widgetSubtitle(widget: FaceWidget, state: OloUiState): String = when (widget) {
    FaceWidget.TIME -> if (state.customizer.use24Hour) "Big digital clock • 24-hour" else "Big digital clock • 12-hour"
    FaceWidget.WEATHER -> "${state.weatherTemp}°C with sun / cloud / rain icon"
    FaceWidget.STEPS -> if (state.stepsSimulated) "6,420 demo baseline • slow increment" else "Live phone step counter"
    FaceWidget.BATTERY -> "${state.battery}% phone battery${if (state.charging) " • charging" else ""}"
    FaceWidget.TIMER -> "${state.customizer.timerMinutes}-minute focus countdown"
    FaceWidget.BACKGROUND -> "Saved .anim frame composited behind the face"
}

private fun timerText(seconds: Int): String =
    "%02d:%02d".format(seconds.coerceAtLeast(0) / 60, seconds.coerceAtLeast(0) % 60)

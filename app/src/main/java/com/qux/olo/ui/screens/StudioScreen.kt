package com.qux.olo.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qux.olo.core.oled.StudioSamples
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.OloViewModel
import com.qux.olo.ui.StudioMode
import com.qux.olo.ui.components.InfoLine
import com.qux.olo.ui.components.LabeledSlider
import com.qux.olo.ui.components.OloChip
import com.qux.olo.ui.components.SectionCard
import com.qux.olo.ui.components.StatusPill
import com.qux.olo.ui.components.TactileButton
import com.qux.olo.ui.components.ToggleRow
import com.qux.olo.ui.render.formatBytes
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloBlack
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloBorderBright
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSuccess
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow

@Composable
fun StudioScreen(state: OloUiState, vm: OloViewModel) {
    val gifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importGif(uri)
    }
    val headerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importHeaderAnimation(uri)
    }

    val oledFrame by vm.oledFrame.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "STUDIO",
                        color = OloWhite,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        "Photos, GIFs, or code animations for OLO",
                        color = OloSecondaryDim,
                        fontSize = 10.sp,
                    )
                }
                StatusPill(
                    if (state.studio.isGenerating) "GENERATING" else "${state.studio.generatedFrames} FR",
                    if (state.studio.isGenerating) OloYellow else OloAccent,
                )
            }
        }

        item {
            SectionCard(
                title = "Source",
                subtitle = "Built-in 128×64 samples work offline; GIF import reads your document picker",
                trailing = {
                    StatusPill(
                        if (state.studio.gifImported) "GIF" else "SAMPLE",
                        if (state.studio.gifImported) OloYellow else OloAccent,
                    )
                },
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(StudioSamples.all, key = { it.id }) { sample ->
                        val selected = state.studio.sourceId == sample.id && !state.studio.gifImported
                        Surface(
                            onClick = { vm.setStudioSource(sample.id) },
                            modifier = Modifier.width(154.dp),
                            color = if (selected) OloAccent.copy(alpha = 0.09f) else OloSurfaceHigh,
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, if (selected) OloAccent else OloBorder),
                        ) {
                            Column(Modifier.padding(6.dp)) {
                                Image(
                                    bitmap = sample.bitmap.asImageBitmap(),
                                    contentDescription = sample.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(2f)
                                        .clip(RoundedCornerShape(5.dp)),
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(sample.name, color = OloWhite, fontSize = 10.sp)
                                Text(sample.subtitle, color = OloSecondaryDim, fontSize = 8.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Import GIF",
                        { gifLauncher.launch(arrayOf("image/gif")) },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Image,
                        filled = false,
                    )
                    TactileButton(
                        "Shuffle",
                        { vm.regenerateStudio() },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Refresh,
                        enabled = !state.studio.isGenerating,
                    )
                }
                Spacer(Modifier.height(6.dp))
                TactileButton(
                    "Code (.h) / URL",
                    { headerLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Outlined.Code,
                    filled = !state.studio.headerImported,
                )
                if (state.studio.gifImported) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Imported: ${state.studio.sourceName}",
                        color = OloYellow,
                        fontSize = 10.sp,
                    )
                }
            }
        }

        // ---- Compact scrollable OLED preview (max 160.dp tall) ----
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(OloBlack)
                    .border(1.dp, OloBorder, RoundedCornerShape(11.dp))
                    .padding(5.dp),
            ) {
                com.qux.olo.ui.components.OledCanvas(
                    pixels = oledFrame.pixels,
                    tint = state.tint,
                    contrast = state.contrast,
                    showGrid = state.showGrid,
                    bloom = state.bloom,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // ---- Code / Web Animation Importer controls ----
        item {
            if (state.studio.headerImported) {
                SectionCard(
                    title = "Code Animation Importer",
                    subtitle = "Code / URL / .h import · 128 × 64 preview",
                ) {
                    // Info strip
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${state.studio.headerOriginalFrameCount} frames • " +
                                "${state.studio.headerFps} FPS • ${formatBytes(state.studio.headerSizeBytes.toLong())}",
                            color = OloAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.studio.headerAutoInvert) {
                            OloChip("Auto-Inverted", selected = true, onClick = {}, accent = OloYellow)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "Source: ${state.studio.headerSourceName}",
                        color = OloSecondaryDim,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))

                    // Format chips
                    Text("BYTE LAYOUT", color = OloSecondaryDim, fontSize = 8.sp, letterSpacing = 1.2.sp)
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.qux.olo.core.oled.HeaderAnimParser.ByteLayoutMode.entries.forEach { mode ->
                            OloChip(
                                label = when (mode) {
                                    com.qux.olo.core.oled.HeaderAnimParser.ByteLayoutMode.HORIZONTAL_MSB -> "Standard"
                                    com.qux.olo.core.oled.HeaderAnimParser.ByteLayoutMode.HORIZONTAL_LSB -> "Adafruit"
                                    com.qux.olo.core.oled.HeaderAnimParser.ByteLayoutMode.VERTICAL_SSD1306 -> "Raw OLED"
                                },
                                selected = state.studio.headerLayoutMode == mode,
                                onClick = { vm.setHeaderLayoutMode(mode) },
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))

                    // FPS slider
                    LabeledSlider(
                        label = "FPS",
                        valueText = "${state.studio.headerFps} fps",
                        value = state.studio.headerFps.toFloat(),
                        range = 4f..25f,
                        onValueChange = { vm.setHeaderFps(it.toInt()) },
                    )

                    // Invert toggle
                    ToggleRow(
                        "Invert",
                        state.studio.headerInvert,
                        vm::setHeaderInvert,
                        subtitle = if (state.studio.headerAutoInvert) "Auto-inverted for OLED battery saving" else "Flip black and white",
                    )

                    // Frame-skip
                    Text("TRIM", color = OloSecondaryDim, fontSize = 8.sp, letterSpacing = 1.2.sp)
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 3, 4).forEach { skip ->
                            val label = when (skip) {
                                1 -> "All frames"
                                2 -> "Every 2nd"
                                3 -> "Every 3rd"
                                else -> "Every 4th"
                            }
                            OloChip(
                                label,
                                selected = state.studio.headerFrameSkip == skip,
                                onClick = { vm.setHeaderFrameSkip(skip) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

            }
        }

        item {
            if (state.studio.headerImportInProgress) {
                SectionCard(
                    title = "Importing animation",
                    subtitle = state.studio.headerImportStatus.ifBlank { "Preparing preview" },
                ) {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = OloAccent,
                        trackColor = OloSurfaceHigh,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "You can keep browsing. This import is processed without blocking the controls.",
                        color = OloSecondary,
                        fontSize = 9.sp,
                        lineHeight = 13.sp,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Conversion pipeline",
                subtitle = "Every change regenerates the pinned OLED preview",
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudioMode.entries.forEach { mode ->
                        OloChip(
                            mode.label,
                            selected = state.studio.mode == mode,
                            onClick = { vm.setStudioMode(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    state.studio.mode.detail,
                    color = OloSecondary,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(4.dp))
                LabeledSlider(
                    label = "Threshold",
                    valueText = "${state.studio.threshold}",
                    value = state.studio.threshold.toFloat(),
                    range = 1f..254f,
                    onValueChange = { vm.setStudioThreshold(it.toInt()) },
                )
                LabeledSlider(
                    label = "Contrast",
                    valueText = if (state.studio.contrast >= 0) "+${state.studio.contrast}" else "${state.studio.contrast}",
                    value = state.studio.contrast.toFloat(),
                    range = -100f..100f,
                    onValueChange = { vm.setStudioContrast(it.toInt()) },
                )
                LabeledSlider(
                    label = "Animation FPS",
                    valueText = "${state.studio.fps} fps",
                    value = state.studio.fps.toFloat(),
                    range = 1f..30f,
                    onValueChange = { vm.setStudioFps(it.toInt()) },
                )
                ToggleRow(
                    "Invert output",
                    state.studio.invert,
                    vm::setStudioInvert,
                    subtitle = "Flip black and white after conversion",
                )
            }
        }

        item {
            SectionCard(
                title = "Output",
                subtitle = "Exactly ${state.studio.generatedFrames * 1024 + 6} bytes on the wire",
                trailing = {
                    StatusPill(
                        if (state.studio.isCasting) "CASTING" else "READY",
                        if (state.studio.isCasting) OloSuccess else OloSecondaryDim,
                    )
                },
            ) {
                InfoLine("Source", state.studio.sourceName)
                InfoLine("Frames", "Ready for OLO")
                InfoLine("Lit pixels", "${state.studio.litPixels} / 8,192")
                InfoLine("Payload", formatBytes((state.studio.generatedFrames * 1024L) + 6L), OloAccent)
                InfoLine("Local storage", "${formatBytes(state.storageUsedBytes)} / 3.0 MB")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        "Save .anim",
                        vm::saveStudioAnimation,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.CloudUpload,
                        enabled = state.studio.generatedFrames > 0 && !state.studio.isGenerating,
                    )
                    TactileButton(
                        if (state.studio.isCasting) "Stop cast" else "Cast to OLED",
                        { vm.setStudioCasting(!state.studio.isCasting) },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Cast,
                        filled = false,
                        enabled = state.studio.generatedFrames > 0,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Pipeline notes",
                subtitle = "Pure Kotlin, no native libraries, < 5 ms per 128×64 frame",
            ) {
                Text(
                    "Edge uses a Sobel gradient magnitude pass for neon line-art. Dither uses " +
                        "Floyd–Steinberg error diffusion for photographic depth. GIF mode converts " +
                        "up to 24 frames and packs the exact 6-byte QX header.",
                    color = OloSecondary,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    StatusPill("QX HEADER", OloAccent)
                    StatusPill("UINT16 LE", OloAccent)
                    StatusPill("1024 B/FRAME", OloAccent)
                }
            }
        }

        item { Spacer(Modifier.height(4.dp)) }
    }
}

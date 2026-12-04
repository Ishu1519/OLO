package com.qux.olo.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.InvertColors
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qux.olo.ui.OledFrame
import com.qux.olo.ui.OledTint
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloAccentDim
import com.qux.olo.ui.theme.OloBlack
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloBorderBright
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSurface
import com.qux.olo.ui.theme.OloSurfaceElevated
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The pinned 128×64 SSD1306 preview. The framebuffer is drawn with an integer
 * nearest-neighbour scale, so every OLED pixel stays square and pixel-exact.
 */
@Composable
fun OledSimulatorCard(
    state: OloUiState,
    frame: OledFrame,
    onTint: (OledTint) -> Unit,
    onInvert: (Boolean) -> Unit,
    onContrast: (Int) -> Unit,
    onGrid: (Boolean) -> Unit,
    onBloom: (Boolean) -> Unit,
    onReplayBoot: () -> Unit,
    onToggleSleep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = OloSurface,
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, OloBorder),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(
                        "OLO // OLED",
                        color = OloWhite,
                        fontSize = 13.sp,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        "Display Preview • 128 × 64",
                        color = OloSecondaryDim,
                        fontSize = 9.sp,
                        letterSpacing = 1.1.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    color = if (state.demoMode) OloAccent.copy(alpha = 0.12f) else OloYellow.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (state.demoMode) OloAccentDim else OloYellow.copy(alpha = 0.5f),
                    ),
                ) {
                    Text(
                        if (state.demoMode) "SIM ESP-12" else "LIVE ESP-12",
                        color = if (state.demoMode) OloAccent else OloYellow,
                        fontSize = 9.sp,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2.06f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(OloBlack)
                    .border(1.dp, OloBorderBright, RoundedCornerShape(11.dp))
                    .padding(5.dp),
            ) {
                OledCanvas(
                    pixels = frame.pixels,
                    tint = state.tint,
                    contrast = state.contrast,
                    showGrid = state.showGrid,
                    bloom = state.bloom,
                    modifier = Modifier.fillMaxSize(),
                )
                if (state.booting) {
                    Surface(
                        color = OloBlack.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(5.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, OloAccentDim),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp),
                    ) {
                        Text(
                            "BOOT 1.1s",
                            color = OloAccent,
                            fontSize = 8.sp,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
                if (state.sleeping) {
                    Surface(
                        color = OloBlack.copy(alpha = 0.8f),
                        shape = RoundedCornerShape(5.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, OloBorderBright),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp),
                    ) {
                        Text(
                            "SLEEP",
                            color = OloSecondary,
                            fontSize = 8.sp,
                            letterSpacing = 1.2.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "TINT",
                    color = OloSecondaryDim,
                    fontSize = 8.sp,
                    letterSpacing = 1.2.sp,
                )
                Spacer(Modifier.width(7.dp))
                OledTint.entries.forEach { tint ->
                    TintDot(tint, selected = state.tint == tint) { onTint(tint) }
                    Spacer(Modifier.width(5.dp))
                }
                Spacer(Modifier.weight(1f))
                if (state.invert) {
                    Text(
                        "INVERTED",
                        color = OloYellow,
                        fontSize = 8.sp,
                        letterSpacing = 1.sp,
                    )
                }
            }

            Spacer(Modifier.height(5.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                SimToggle(Icons.Outlined.InvertColors, state.invert, "Invert display") {
                    onInvert(!state.invert)
                }
                Spacer(Modifier.width(5.dp))
                SimToggle(Icons.Outlined.GridOn, state.showGrid, "Pixel grid") {
                    onGrid(!state.showGrid)
                }
                Spacer(Modifier.width(5.dp))
                SimToggle(Icons.Outlined.Brightness6, state.bloom, "OLED bloom") {
                    onBloom(!state.bloom)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onReplayBoot,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.Outlined.Replay, null, modifier = Modifier.size(15.dp), tint = OloAccent)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        "Replay Boot",
                        fontSize = 10.sp,
                        color = OloAccent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                TextButton(
                    onClick = onToggleSleep,
                    // Fixed width: "Sleep" and "Wake" must never shift or reflow the row.
                    modifier = Modifier.width(76.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Icon(
                        if (state.sleeping) Icons.Outlined.WbSunny else Icons.Outlined.Bedtime,
                        null,
                        modifier = Modifier.size(15.dp),
                        tint = OloSecondary,
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        if (state.sleeping) "Wake" else "Sleep",
                        fontSize = 10.sp,
                        color = OloSecondary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "CONTRAST",
                    color = OloSecondaryDim,
                    fontSize = 8.sp,
                    letterSpacing = 1.sp,
                    modifier = Modifier.width(58.dp),
                )
                Slider(
                    value = state.contrast.toFloat(),
                    onValueChange = { onContrast(it.roundToInt()) },
                    valueRange = 0f..255f,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = OloAccent,
                        activeTrackColor = OloAccentDim,
                        inactiveTrackColor = OloSurfaceHigh,
                    ),
                )
                Text(
                    "${state.contrast}",
                    color = OloSecondary,
                    fontSize = 9.sp,
                    modifier = Modifier.width(26.dp),
                )
            }
        }
    }
}

@Composable
private fun TintDot(tint: OledTint, selected: Boolean, onClick: () -> Unit) {
    val brush = when (tint) {
        OledTint.ICE -> Brush.horizontalGradient(listOf(OloAccent, OloAccent))
        OledTint.WHITE -> Brush.horizontalGradient(listOf(OloWhite, OloWhite))
        OledTint.DUAL -> Brush.horizontalGradient(listOf(OloYellow, OloAccent))
    }
    Box(
        modifier = Modifier
            .size(19.dp)
            .clip(CircleShape)
            .background(brush)
            .border(if (selected) 2.dp else 1.dp, if (selected) OloWhite else OloBorderBright, CircleShape)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun SimToggle(
    icon: ImageVector,
    active: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(29.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) OloAccent.copy(alpha = 0.16f) else OloSurfaceHigh)
            .border(1.dp, if (active) OloAccentDim else OloBorder, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (active) OloAccent else OloSecondary,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
fun OledCanvas(
    pixels: BooleanArray,
    tint: OledTint,
    contrast: Int,
    showGrid: Boolean,
    bloom: Boolean,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(pixels, tint, contrast) {
        pixelsToBitmap(pixels, tint, contrast)
    }
    Canvas(modifier) {
        if (size.width < 8f || size.height < 4f) return@Canvas
        val scale = min(size.width / 128f, size.height / 64f).toInt().coerceAtLeast(1)
        val drawWidth = 128 * scale
        val drawHeight = 64 * scale
        val left = ((size.width - drawWidth) / 2f).roundToInt()
        val top = ((size.height - drawHeight) / 2f).roundToInt()

        if (bloom) {
            // Centred multi-pass halo: keeps the glyphs crisp and avoids a hard ghost offset.
            val glow = OloAccent.copy(alpha = 0.09f)
            val offsets = intArrayOf(-scale, 0, scale, 0, 0, -scale, 0, scale)
            for (i in offsets.indices step 2) {
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset(left + offsets[i], top + offsets[i + 1]),
                    dstSize = IntSize(drawWidth, drawHeight),
                    alpha = glow.alpha,
                    filterQuality = FilterQuality.None,
                )
            }
        }

        drawImage(
            image = bitmap,
            dstOffset = IntOffset(left, top),
            dstSize = IntSize(drawWidth, drawHeight),
            filterQuality = FilterQuality.None,
        )

        if (showGrid && scale >= 4) {
            val grid = OloAccent.copy(alpha = 0.055f)
            for (x in 0..128) {
                val px = left + x * scale
                drawLine(grid, Offset(px.toFloat(), top.toFloat()), Offset(px.toFloat(), (top + drawHeight).toFloat()), 1f)
            }
            for (y in 0..64) {
                val py = top + y * scale
                drawLine(grid, Offset(left.toFloat(), py.toFloat()), Offset((left + drawWidth).toFloat(), py.toFloat()), 1f)
            }
        }

        // Subtle glass edge keeps the preview feeling like a physical module.
        drawRect(
            color = Color.White.copy(alpha = 0.035f),
            topLeft = Offset(left.toFloat(), top.toFloat()),
            size = androidx.compose.ui.geometry.Size(drawWidth.toFloat(), (scale * 2).toFloat()),
        )
    }
}

@Composable
fun MiniOledThumbnail(
    pixels: BooleanArray,
    tint: OledTint = OledTint.ICE,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(pixels, tint) { pixelsToBitmap(pixels, tint, 255) }
    Canvas(
        modifier
            .aspectRatio(2f)
            .clip(RoundedCornerShape(6.dp))
            .background(OloBlack)
            .border(1.dp, OloBorder, RoundedCornerShape(6.dp))
            .padding(2.dp),
    ) {
        val scale = min(size.width / 128f, size.height / 64f).toInt().coerceAtLeast(1)
        val w = 128 * scale
        val h = 64 * scale
        drawImage(
            bitmap,
            dstOffset = IntOffset(((size.width - w) / 2f).roundToInt(), ((size.height - h) / 2f).roundToInt()),
            dstSize = IntSize(w, h),
            filterQuality = FilterQuality.None,
        )
    }
}

private fun pixelsToBitmap(pixels: BooleanArray, tint: OledTint, contrast: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
    val argb = IntArray(128 * 64)
    val level = (0.28f + 0.72f * (contrast.coerceIn(0, 255) / 255f))
    for (i in argb.indices) {
        if (i >= pixels.size || !pixels[i]) {
            argb[i] = 0xFF000000.toInt()
            continue
        }
        val x = i % 128
        val base = when (tint) {
            OledTint.ICE -> OloAccent
            OledTint.WHITE -> OloWhite
            OledTint.DUAL -> if (x < 64) OloYellow else OloAccent
        }
        val r = (base.red * 255f * level).roundToInt().coerceIn(0, 255)
        val g = (base.green * 255f * level).roundToInt().coerceIn(0, 255)
        val b = (base.blue * 255f * level).roundToInt().coerceIn(0, 255)
        argb[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    bitmap.setPixels(argb, 0, 128, 0, 0, 128, 64)
    return bitmap.asImageBitmap()
}

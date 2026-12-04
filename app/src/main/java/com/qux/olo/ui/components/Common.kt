package com.qux.olo.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloAccentDim
import com.qux.olo.ui.theme.OloBlack
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloBorderBright
import com.qux.olo.ui.theme.OloDanger
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSurface
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = OloSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, OloBorder),
    ) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title.uppercase(),
                        color = OloWhite,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            color = OloSecondaryDim,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                        )
                    }
                }
                trailing()
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color = OloAccent,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.11f),
        shape = RoundedCornerShape(5.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier
                    .size(5.dp)
                    .background(color, androidx.compose.foundation.shape.CircleShape),
            )
            Spacer(Modifier.width(5.dp))
            Text(text, color = color, fontSize = 8.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
fun OloChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OloAccent,
    maxLines: Int = Int.MAX_VALUE,
    softWrap: Boolean = true,
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = if (selected) accent.copy(alpha = 0.15f) else OloSurfaceHigh,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.6f) else OloBorder),
    ) {
        Text(
            label,
            color = if (selected) accent else OloSecondary,
            fontSize = 10.sp,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            maxLines = maxLines,
            softWrap = softWrap,
        )
    }
}

@Composable
fun TactileButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    filled: Boolean = true,
    color: Color = OloAccent,
) {
    if (filled) {
        Button(
            onClick = onClick,
            modifier = modifier.height(42.dp),
            enabled = enabled,
            shape = RoundedCornerShape(9.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = color,
                contentColor = OloBlack,
                disabledContainerColor = OloSurfaceHigh,
                disabledContentColor = OloSecondaryDim,
            ),
        ) {
            ButtonLabel(text, icon)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.height(42.dp),
            enabled = enabled,
            shape = RoundedCornerShape(9.dp),
            border = BorderStroke(1.dp, if (enabled) OloBorderBright else OloBorder),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = color,
                disabledContentColor = OloSecondaryDim,
            ),
        ) {
            ButtonLabel(text, icon)
        }
    }
}

@Composable
private fun ButtonLabel(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
    }
    // Buttons stay on one crisp line: never wrap or clip a label mid-glyph.
    Text(
        text,
        fontSize = 11.sp,
        letterSpacing = 0.5.sp,
        maxLines = 1,
        softWrap = false,
        overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
    )
}

@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                icon,
                null,
                tint = if (checked) OloAccent else OloSecondaryDim,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(9.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) OloWhite else OloSecondaryDim, fontSize = 12.sp)
            if (subtitle != null) {
                Text(subtitle, color = OloSecondaryDim, fontSize = 9.sp, lineHeight = 12.sp)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OloBlack,
                checkedTrackColor = OloAccent,
                uncheckedThumbColor = OloSecondary,
                uncheckedTrackColor = OloSurfaceHigh,
                uncheckedBorderColor = OloBorder,
            ),
        )
    }
}

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    accent: Color = OloAccent,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label.uppercase(),
                color = OloSecondaryDim,
                fontSize = 9.sp,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f),
            )
            Text(valueText, color = accent, fontSize = 10.sp)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent.copy(alpha = 0.75f),
                inactiveTrackColor = OloSurfaceHigh,
            ),
        )
    }
}

@Composable
fun InfoLine(
    label: String,
    value: String,
    valueColor: Color = OloWhite,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercase(),
            color = OloSecondaryDim,
            fontSize = 9.sp,
            letterSpacing = 1.sp,
            modifier = Modifier.weight(1f),
        )
        Text(value, color = valueColor, fontSize = 11.sp)
    }
}

@Composable
fun DangerText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = OloDanger,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        modifier = modifier,
    )
}

@Composable
fun ChipRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

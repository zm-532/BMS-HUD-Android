package com.bmshud.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.ui.withMaxAlpha

@Composable
fun HudPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 30.dp,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (destructive) colors.error else colors.primary
    val background = when {
        !enabled -> colors.surfaceVariant.withMaxAlpha(0.55f)
        destructive || outlined -> accent.copy(alpha = 0.09f)
        else -> accent
    }
    val foreground = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.55f)
        destructive || outlined -> accent
        else -> colors.onPrimary
    }
    Surface(
        modifier = modifier
            .height(height)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        color = background,
        contentColor = foreground,
        border = if (destructive || outlined) BorderStroke(1.dp, accent.copy(alpha = 0.38f)) else null,
        shape = CircleShape,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                color = foreground,
                fontSize = 12.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun <T> HudSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = options.size.coerceAtLeast(1),
    rowHeight: Dp = 34.dp,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        color = colors.outline,
        border = BorderStroke(1.dp, colors.outline),
        shape = MaterialTheme.shapes.small,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            options.chunked(columns).forEach { rowOptions ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(rowHeight),
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    rowOptions.forEach { (value, label) ->
                        val active = value == selected
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(if (active) colors.primary else colors.surface)
                                .clickable { onSelect(value) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 3.dp),
                            )
                        }
                    }
                    repeat(columns - rowOptions.size) {
                        Box(Modifier.weight(1f).fillMaxHeight().background(colors.surface))
                    }
                }
            }
        }
    }
}

@Composable
fun HudTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    unit: String = "",
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textAlign: TextAlign = TextAlign.End,
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.height(38.dp),
        singleLine = true,
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        cursorBrush = SolidColor(colors.primary),
        textStyle = TextStyle(
            color = colors.onSurface,
            fontSize = 14.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Black,
            textAlign = textAlign,
        ),
        decorationBox = { innerField ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surfaceVariant.withMaxAlpha(0.52f),
                border = BorderStroke(1.dp, colors.outline),
                shape = MaterialTheme.shapes.small,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = if (textAlign == TextAlign.Start) Alignment.CenterStart else Alignment.CenterEnd) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                placeholder,
                                color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                                fontSize = 13.sp,
                                maxLines = 1,
                            )
                        }
                        innerField()
                    }
                    if (unit.isNotEmpty()) {
                        Text(
                            unit,
                            color = colors.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(start = 7.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
fun HudSectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    HudGlassSurface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (title != null) {
                Text(
                    title,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                )
            }
            content()
        }
    }
}

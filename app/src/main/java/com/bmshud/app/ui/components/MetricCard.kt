package com.bmshud.app.ui.components

import androidx.compose.ui.draw.alpha

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class MetricItem(
    val label: String,
    val value: String,
    val unit: String,
    val accent: Color? = null,
    val badgeText: String = "",
    val iconRes: Int? = null,
    val stale: Boolean = false,
)

@Composable
fun MetricCard(
    item: MetricItem,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
    italicValue: Boolean = false,
    inline: Boolean = false,
    large: Boolean = false,
) {
    HudGlassSurface(
        modifier = modifier.alpha(if (item.stale) 0.42f else 1f),
        shape = MaterialTheme.shapes.small,
    ) {
        if (centered) {
            Box(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text(
                    text = item.label,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.TopStart),
                )
                Text(
                    text = item.value,
                    color = item.accent ?: MaterialTheme.colorScheme.primary,
                    fontSize = 25.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.Black,
                    fontStyle = if (italicValue) FontStyle.Italic else FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    text = item.unit,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
            return@HudGlassSurface
        }

        Row(
            modifier = Modifier.fillMaxSize().padding(
                horizontal = when {
                    inline -> 7.dp
                    large -> 16.dp
                    else -> 10.dp
                },
                vertical = when {
                    inline -> 5.dp
                    large -> 12.dp
                    else -> 8.dp
                },
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(
                when {
                    inline -> 5.dp
                    large -> 12.dp
                    else -> 9.dp
                },
            ),
        ) {
            Box(
                modifier = Modifier.size(
                    when {
                        inline -> 26.dp
                        large -> 44.dp
                        else -> 30.dp
                    },
                )
                    .background(item.accent ?: MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (item.iconRes != null) {
                    Image(
                        painterResource(item.iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(
                            when {
                                inline -> 15.dp
                                large -> 24.dp
                                else -> 17.dp
                            },
                        ),
                    )
                } else {
                    Text(
                        text = item.badgeText.ifBlank { item.label.take(1) },
                        color = Color.White,
                        fontSize = if (large) 16.sp else 12.sp,
                        fontWeight = FontWeight.Black,
                    )
                }
            }
            if (inline) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        "${item.label}：",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                    Text(
                        item.value,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        item.unit,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(start = 3.dp, bottom = 1.dp),
                    )
                }
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            item.value,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = if (large) 25.sp else 18.sp,
                            lineHeight = if (large) 27.sp else 19.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            item.unit,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = if (large) 13.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(start = 3.dp, bottom = 1.dp),
                        )
                    }
                    Text(
                        item.label,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = if (large) 15.sp else 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

package com.bmshud.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.formatValue

@Composable
fun CellsScreen(metrics: BmsMetrics, landscape: Boolean, modifier: Modifier = Modifier) {
    val cells = metrics.cells.filter { it.isFinite() && it > 0.0 }.take(64)
    val high = cells.maxOrNull()
    val low = cells.minOrNull()
    val summary = if (cells.isEmpty()) {
        "等待实时数据"
    } else {
        "${cells.size} 串  ·  最高 ${formatValue(high, 3)}V  ·  最低 ${formatValue(low, 3)}V  ·  压差 ${formatValue((high!! - low!!) * 1000, 0)}mV"
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = if (landscape) 16.dp else 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(if (landscape) 46.dp else 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "电芯",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = if (landscape) 22.sp else 19.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                summary,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = if (landscape) 12.sp else 10.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
            )
        }

        if (cells.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "等待 BMS 电芯数据",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            return@Column
        }

        LazyVerticalGrid(
            // 与小程序一致：常见竖屏显示三列，横屏随宽度稳定显示约六列。
            columns = GridCells.Adaptive(if (landscape) 112.dp else 102.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 6.dp),
        ) {
            itemsIndexed(cells) { index, value ->
                CellCard(
                    index = index + 1,
                    value = value,
                    isHigh = value == high,
                    isLow = value == low,
                    landscape = landscape,
                )
            }
        }
    }
}

@Composable
private fun CellCard(index: Int, value: Double, isHigh: Boolean, isLow: Boolean, landscape: Boolean) {
    val accent = when {
        isHigh -> Color(0xFFEF6677)
        isLow -> Color(0xFF4CD475)
        else -> MaterialTheme.colorScheme.outline
    }
    HudGlassSurface(
        modifier = Modifier.height(if (landscape) 64.dp else 70.dp),
        border = BorderStroke(1.dp, accent),
        shape = MaterialTheme.shapes.small,
        shadowElevation = 2.dp,
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                "#$index",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.TopStart),
            )
            Row(
                modifier = Modifier.align(Alignment.BottomStart),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    formatValue(value, 3),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = if (landscape) 18.sp else 19.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Black,
                )
                Text(
                    "V",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(start = 3.dp, bottom = 1.dp),
                )
            }
        }
    }
}

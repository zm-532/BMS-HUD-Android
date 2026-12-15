package com.bmshud.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.R
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.withMaxAlpha

@Composable
fun LogsScreen(
    landscape: Boolean,
    onSponsor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentVersion = stringResource(R.string.app_version)

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 920.dp),
            contentPadding = PaddingValues(
                horizontal = if (landscape) 24.dp else 8.dp,
                vertical = if (landscape) 8.dp else 6.dp,
            ),
        ) {
            item {
                HudGlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(
                            horizontal = if (landscape) 20.dp else 13.dp,
                            vertical = if (landscape) 14.dp else 12.dp,
                        ),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            SponsorButton(onSponsor)
                        }
                        Text(
                            "更新日志",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = if (landscape) 19.sp else 20.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp),
                        )
                        APP_UPDATE_LOGS.forEachIndexed { index, release ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(top = 10.dp, bottom = 12.dp),
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            ReleaseSection(release, current = release.version == currentVersion)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SponsorButton(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.height(34.dp).clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = CircleShape,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Surface(
                modifier = Modifier.size(19.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = CircleShape,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("☕", fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Black)
                }
            }
            Text("请作者喝杯咖啡", fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun ReleaseSection(release: ReleaseVersion, current: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            "v${release.version}",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 17.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Black,
        )
        if (current) {
            Surface(
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape,
            ) {
                Text(
                    "当前版本",
                    fontSize = 10.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                )
            }
        }
    }
    release.notes.forEachIndexed { index, note ->
        if (index > 0) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.withMaxAlpha(0.56f))
        }
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(
                note.title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                note.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

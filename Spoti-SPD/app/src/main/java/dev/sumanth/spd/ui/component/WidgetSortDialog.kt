package dev.sumanth.spd.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.sumanth.spd.ui.theme.SpotifyGreen

data class SortOption(val key: String, val label: String)

val WIDGET_SORT_OPTIONS = listOf(
    SortOption("recent",      "Recently Added"),
    SortOption("title_asc",   "Title A → Z"),
    SortOption("title_desc",  "Title Z → A"),
    SortOption("artist_asc",  "Artist A → Z"),
    SortOption("longest",     "Longest First"),
    SortOption("favorites",   "Favorites First")
)

@Composable
fun WidgetSortDialog(
    currentSort: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 24.dp, bottomEnd = 24.dp))
                .background(Color(0xFF1A1A2E))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF444466))
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Sort Library",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    null,
                    tint = Color(0xFF666688),
                    modifier = Modifier.size(22.dp)
                )
            }

            HorizontalDivider(color = Color(0xFF2A2A4E), thickness = 0.5.dp)

            WIDGET_SORT_OPTIONS.forEachIndexed { idx, option ->
                val isSelected = currentSort == option.key
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(option.key) }
                        .background(if (isSelected) SpotifyGreen.copy(alpha = 0.12f) else Color.Transparent)
                        .padding(horizontal = 20.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) SpotifyGreen.copy(alpha = 0.2f) else Color.Transparent
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color.Transparent)
                        ) {
                            androidx.compose.foundation.Canvas(modifier = Modifier.size(22.dp)) {
                                drawCircle(
                                    color = if (isSelected) SpotifyGreen else Color(0xFF666688),
                                    radius = size.minDimension / 2f,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                                )
                                if (isSelected) {
                                    drawCircle(
                                        color = SpotifyGreen,
                                        radius = size.minDimension / 5f
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Text(
                        text = option.label,
                        color = if (isSelected) SpotifyGreen else Color.White,
                        fontSize = 15.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }

                if (idx < WIDGET_SORT_OPTIONS.size - 1) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = Color(0xFF2A2A4E),
                        thickness = 0.5.dp
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

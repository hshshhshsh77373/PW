package dev.sumanth.spd.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.sumanth.spd.ui.theme.SpotifyGreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@Composable
fun SleepTimerDialog(
    currentRemainingSeconds: Long = 0L,
    onSet: (totalSeconds: Long) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val isTimerActive = currentRemainingSeconds > 0L
    var hours by remember { mutableIntStateOf((currentRemainingSeconds / 3600).toInt().coerceIn(0, 23)) }
    var minutes by remember { mutableIntStateOf(((currentRemainingSeconds % 3600) / 60).toInt().coerceIn(0, 59)) }
    var seconds by remember { mutableIntStateOf((currentRemainingSeconds % 60).toInt().coerceIn(0, 59)) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    "Sleep Timer",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                if (isTimerActive) {
                    val h = currentRemainingSeconds / 3600
                    val m = (currentRemainingSeconds % 3600) / 60
                    val s = currentRemainingSeconds % 60
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(SpotifyGreen.copy(alpha = 0.15f))
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "Remaining: %02d:%02d:%02d".format(h, m, s),
                            style = MaterialTheme.typography.bodyMedium,
                            color = SpotifyGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WheelColumn(
                        range = 0..23,
                        selected = hours,
                        label = "h",
                        onSelected = { hours = it },
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        ":",
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                    WheelColumn(
                        range = 0..59,
                        selected = minutes,
                        label = "m",
                        onSelected = { minutes = it },
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        ":",
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                    WheelColumn(
                        range = 0..59,
                        selected = seconds,
                        label = "s",
                        onSelected = { seconds = it },
                        modifier = Modifier.weight(1f)
                    )
                }

                val totalSeconds = hours * 3600L + minutes * 60L + seconds

                Button(
                    onClick = { if (totalSeconds > 0L) onSet(totalSeconds) },
                    enabled = totalSeconds > 0L,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpotifyGreen,
                        contentColor = Color.Black,
                        disabledContainerColor = SpotifyGreen.copy(alpha = 0.3f)
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Start Timer", fontWeight = FontWeight.Bold)
                }

                if (isTimerActive) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF5350)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Cancel Timer", fontWeight = FontWeight.Bold)
                    }
                }

                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("Dismiss", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val ITEM_HEIGHT: Dp = 48.dp
private const val VISIBLE_ITEMS = 5
private const val PADDING_ITEMS = VISIBLE_ITEMS / 2

@Composable
fun WheelColumn(
    range: IntRange,
    selected: Int,
    label: String,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = remember(range) { range.toList() }
    val initialIndex = remember(selected, range) { (selected - range.first).coerceIn(0, items.size - 1) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                val idx = listState.firstVisibleItemIndex.coerceIn(0, items.size - 1)
                onSelected(items[idx])
                coroutineScope.launch {
                    listState.animateScrollToItem(idx)
                }
            }
    }

    val centerIdx by remember { derivedStateOf { listState.firstVisibleItemIndex.coerceIn(0, items.size - 1) } }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = SpotifyGreen,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .height(ITEM_HEIGHT)
                    .width(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(SpotifyGreen.copy(alpha = 0.18f), SpotifyGreen.copy(alpha = 0.10f))
                        )
                    )
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .height(ITEM_HEIGHT * VISIBLE_ITEMS)
                    .width(56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                userScrollEnabled = true
            ) {
                items(PADDING_ITEMS) {
                    Box(modifier = Modifier.height(ITEM_HEIGHT))
                }
                items(items.size) { idx ->
                    val isSelected = idx == centerIdx
                    Box(
                        modifier = Modifier
                            .height(ITEM_HEIGHT)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "%02d".format(items[idx]),
                            color = if (isSelected) SpotifyGreen else Color.White.copy(alpha = 0.35f),
                            fontSize = if (isSelected) 26.sp else 18.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                items(PADDING_ITEMS) {
                    Box(modifier = Modifier.height(ITEM_HEIGHT))
                }
            }
        }
    }
}

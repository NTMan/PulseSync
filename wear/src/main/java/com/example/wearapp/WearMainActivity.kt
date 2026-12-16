package com.example.wearapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AlarmOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Card
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition

class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WearPulseTheme {
                WearPulseScreen()
            }
        }
    }
}

@Composable
private fun WearPulseTheme(content: @Composable () -> Unit) {
    val colors = androidx.wear.compose.material.Colors(
        primary = Color(0xFFFF7A45),
        primaryVariant = Color(0xFFD9531E),
        secondary = Color(0xFF38BDF8),
        secondaryVariant = Color(0xFF0284C7),
        background = Color(0xFF0D1117),
        surface = Color(0xFF1F2630),
        error = Color(0xFFFF5C5C),
        onPrimary = Color(0xFF1F0C04),
        onSecondary = Color(0xFF041C28),
        onBackground = Color(0xFFF3F6FA),
        onSurface = Color(0xFFF3F6FA),
        onSurfaceVariant = Color(0xFF9BA8B8)
    )
    MaterialTheme(colors = colors, content = content)
}

@Composable
private fun WearPulseScreen() {
    val context = LocalContext.current
    val sender = remember(context) { WearActionSender(context) }
    val uiState by WearStateStore.state.collectAsStateWithLifecycle()
    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!uiState.ringingAlarmId.isNullOrBlank()) {
                item(key = "ringing_alarm") {
                    Card(
                        onClick = {},
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = uiState.ringingAlarmLabel ?: "Будильник",
                                color = MaterialTheme.colors.error,
                                style = MaterialTheme.typography.title3,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompactChip(
                                    onClick = { sender.send("alarm_snooze", uiState.ringingAlarmId) },
                                    label = { Text("5 мин") },
                                    icon = { Icon(Icons.Rounded.Snooze, contentDescription = "Отложить") }
                                )
                                CompactChip(
                                    onClick = { sender.send("alarm_dismiss", uiState.ringingAlarmId) },
                                    label = { Text("Стоп") },
                                    icon = { Icon(Icons.Rounded.AlarmOff, contentDescription = "Отключить") }
                                )
                            }
                        }
                    }
                }
            }

            item(key = "media_header") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = uiState.trackTitle,
                        style = MaterialTheme.typography.title3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "${uiState.artist} • ${uiState.sourcePlatform}",
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            item(key = "media_controls") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { sender.send("previous") },
                        colors = ButtonDefaults.secondaryButtonColors(),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Назад")
                    }

                    Button(
                        onClick = { sender.send("play_pause") },
                        colors = ButtonDefaults.primaryButtonColors(),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Воспроизвести или пауза"
                        )
                    }

                    Button(
                        onClick = { sender.send("next") },
                        colors = ButtonDefaults.secondaryButtonColors(),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Вперёд")
                    }
                }
            }

            item(key = "volume_controls") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { sender.send("vol_down") },
                        colors = ButtonDefaults.secondaryButtonColors(),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.VolumeDown, contentDescription = "Тише")
                    }
                    Text(
                        text = "${uiState.volumePercent}%",
                        style = MaterialTheme.typography.caption1
                    )
                    Button(
                        onClick = { sender.send("vol_up") },
                        colors = ButtonDefaults.secondaryButtonColors(),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.VolumeUp, contentDescription = "Громче")
                    }
                }
            }

            if (uiState.alarms.isNotEmpty()) {
                item(key = "alarms_title") {
                    Text(
                        text = "Будильники",
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.secondary
                    )
                }
                items(uiState.alarms, key = { it.id }) { alarm ->
                    Card(
                        onClick = {
                            if (alarm.ringState == "ringing") {
                                sender.send("alarm_dismiss", alarm.id)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "%02d:%02d".format(alarm.hour, alarm.minute),
                                    style = MaterialTheme.typography.title2
                                )
                                Text(
                                    text = alarm.label,
                                    style = MaterialTheme.typography.caption2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Alarm,
                                contentDescription = alarm.label,
                                tint = if (alarm.enabled) MaterialTheme.colors.primary else MaterialTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DeviceNode
import com.example.data.DevicePlatform
import com.example.wear.WearNodeInfo

@Composable
fun DeviceStatusStrip(
    devices: List<DeviceNode>,
    wearNodes: List<WearNodeInfo>,
    selectedTarget: String,
    onSelectTarget: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val phoneNode = devices.firstOrNull { it.platform == DevicePlatform.PHONE.key }
    val wearNode = devices.firstOrNull { it.platform == DevicePlatform.WEAR.key }
    val linuxNode = devices.firstOrNull { it.platform == DevicePlatform.LINUX.key }

    val wearOnline = wearNodes.any { it.nearby } || (wearNode?.online == true)
    val wearName = wearNodes.firstOrNull()?.displayName ?: wearNode?.name ?: "Wear OS"

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "phone") {
            DeviceNodeChip(
                title = phoneNode?.name ?: "Телефон",
                subtitle = phoneNode?.activePlayerName?.ifBlank { "PulseSync Media3" } ?: "PulseSync Media3",
                platform = DevicePlatform.PHONE,
                online = phoneNode?.online ?: true,
                selected = selectedTarget == "phone",
                accent = MaterialTheme.colorScheme.primary,
                onClick = { onSelectTarget("phone") },
                testTag = "device_chip_phone"
            )
        }
        item(key = "wear") {
            DeviceNodeChip(
                title = wearName,
                subtitle = if (wearOnline) "Data Layer подключён" else "Ожидание часов",
                platform = DevicePlatform.WEAR,
                online = wearOnline,
                selected = selectedTarget == "all",
                accent = MaterialTheme.colorScheme.secondary,
                onClick = { onSelectTarget("all") },
                testTag = "device_chip_wear"
            )
        }
        item(key = "linux") {
            DeviceNodeChip(
                title = linuxNode?.name ?: "Linux GNOME",
                subtitle = linuxNode?.activePlayerName?.ifBlank { "MPRIS2 мост" } ?: "Настройте мост",
                platform = DevicePlatform.LINUX,
                online = linuxNode?.online == true,
                selected = selectedTarget == "linux",
                accent = MaterialTheme.colorScheme.tertiary,
                onClick = { onSelectTarget("linux") },
                testTag = "device_chip_linux"
            )
        }
        items(
            items = devices.filter {
                it.id != phoneNode?.id && it.id != wearNode?.id && it.id != linuxNode?.id
            },
            key = { it.id }
        ) { extra ->
            val p = DevicePlatform.fromKey(extra.platform)
            DeviceNodeChip(
                title = extra.name,
                subtitle = extra.activePlayerName.ifBlank { p.labelRu },
                platform = p,
                online = extra.online,
                selected = selectedTarget == p.key,
                accent = MaterialTheme.colorScheme.primary,
                onClick = { onSelectTarget(p.key) },
                testTag = "device_chip_${extra.id}"
            )
        }
    }
}

@Composable
private fun DeviceNodeChip(
    title: String,
    subtitle: String,
    platform: DevicePlatform,
    online: Boolean,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    testTag: String
) {
    val icon = when (platform) {
        DevicePlatform.PHONE -> Icons.Rounded.Smartphone
        DevicePlatform.WEAR -> Icons.Rounded.Watch
        DevicePlatform.LINUX -> Icons.Rounded.Computer
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        ),
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = platform.labelRu,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (online) MaterialTheme.colorScheme.tertiary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            )
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

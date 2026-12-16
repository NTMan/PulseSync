package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.auth.signOut
import com.example.data.DeviceNode
import com.example.data.MediaState
import com.example.data.RingState
import com.example.data.SharedAlarm
import com.example.data.UiState
import com.example.ui.PulseViewModel
import com.example.ui.components.AlarmCard
import com.example.ui.components.CreateAlarmDialog
import com.example.ui.components.DeviceStatusStrip
import com.example.ui.components.MediaHubCard
import com.example.ui.components.RingingAlarmBanner
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

enum class PulseTab(val labelRes: Int) {
    HUB(R.string.nav_hub),
    ALARMS(R.string.nav_alarms),
    DEVICES(R.string.nav_devices)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PulseHomeScreen(
    viewModel: PulseViewModel,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val devicesState by viewModel.devicesState.collectAsStateWithLifecycle()
    val mediaState by viewModel.mediaState.collectAsStateWithLifecycle()
    val alarmsState by viewModel.alarmsState.collectAsStateWithLifecycle()
    val localPlayback by viewModel.localPlayback.collectAsStateWithLifecycle()
    val wearNodes by viewModel.connectedWearNodes.collectAsStateWithLifecycle()
    val selectedTarget by viewModel.selectedTarget.collectAsStateWithLifecycle()
    val feedback by viewModel.feedbackMessage.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(PulseTab.HUB) }
    var showCreateAlarm by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onPickAudioUri(uri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(feedback) {
        val msg = feedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearFeedback()
    }

    if (currentTab != PulseTab.HUB) {
        BackHandler { currentTab = PulseTab.HUB }
    }

    val devices = (devicesState as? UiState.Success)?.data.orEmpty()
    val cloudMedia = (mediaState as? UiState.Success)?.data
    val alarms = (alarmsState as? UiState.Success)?.data.orEmpty()
    val ringingAlarm = alarms.firstOrNull { it.ringState == RingState.RINGING.key }
    val userEmail = Firebase.auth.currentUser?.email.orEmpty()

    if (showCreateAlarm) {
        CreateAlarmDialog(
            onDismiss = { showCreateAlarm = false },
            onConfirm = { label, hour, minute, days, targets ->
                viewModel.createSharedAlarm(label, hour, minute, days, targets)
                showCreateAlarm = false
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (isWide) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Spacer(modifier = Modifier.height(16.dp))
                    PulseTab.entries.forEach { tab ->
                        val selected = currentTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { currentTab = tab },
                            icon = { TabIcon(tab = tab, selected = selected) },
                            label = { Text(stringResource(tab.labelRes)) },
                            modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = "PulseSync",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = stringResource(currentTab.labelRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                },
                floatingActionButton = {
                    if (currentTab == PulseTab.HUB || currentTab == PulseTab.ALARMS) {
                        FloatingActionButton(
                            onClick = { showCreateAlarm = true },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.testTag("add_alarm_fab")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.cd_add_alarm)
                            )
                        }
                    }
                },
                bottomBar = {
                    if (!isWide) {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            PulseTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = { TabIcon(tab = tab, selected = selected) },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag("nav_bar_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (currentTab) {
                        PulseTab.HUB -> HubContent(
                            isWide = isWide,
                            devices = devices,
                            wearNodes = wearNodes,
                            selectedTarget = selectedTarget,
                            localPlayback = localPlayback,
                            cloudMedia = cloudMedia,
                            alarmsState = alarmsState,
                            ringingAlarm = ringingAlarm,
                            onSelectTarget = viewModel::selectControlTarget,
                            onPlayPause = viewModel::onPlayPausePressed,
                            onPrevious = viewModel::onPreviousPressed,
                            onNext = viewModel::onNextPressed,
                            onSelectTrack = viewModel::onSelectTrack,
                            onVolumeChange = viewModel::onVolumeChange,
                            onPickLocalAudio = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                            onDispatchSystemMediaKey = viewModel::sendSystemMediaKeyToggle,
                            onToggleAlarm = viewModel::toggleAlarmEnabled,
                            onTestRing = viewModel::testRingAlarm,
                            onSnooze = { viewModel.snoozeAlarm(it) },
                            onDismiss = { viewModel.dismissAlarm(it) },
                            onDeleteAlarm = viewModel::deleteAlarm
                        )

                        PulseTab.ALARMS -> AlarmsTabContent(
                            alarmsState = alarmsState,
                            ringingAlarm = ringingAlarm,
                            onToggleAlarm = viewModel::toggleAlarmEnabled,
                            onTestRing = viewModel::testRingAlarm,
                            onSnooze = { viewModel.snoozeAlarm(it) },
                            onDismiss = { viewModel.dismissAlarm(it) },
                            onDeleteAlarm = viewModel::deleteAlarm
                        )

                        PulseTab.DEVICES -> EcosystemBridgeScreen(
                            userEmail = userEmail,
                            userId = viewModel.currentUserId,
                            devices = devices,
                            wearNodes = wearNodes,
                            onRefreshWear = viewModel::refreshWearNodes,
                            onCopyFeedback = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                            onSignOut = {
                                signOut(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onSignOutComplete = onSignedOut
                                )
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 720.dp)
                                .align(Alignment.TopCenter)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: PulseTab, selected: Boolean) {
    val icon = when (tab) {
        PulseTab.HUB -> if (selected) Icons.Rounded.PlayCircle else Icons.Outlined.PlayCircle
        PulseTab.ALARMS -> if (selected) Icons.Rounded.Alarm else Icons.Outlined.Alarm
        PulseTab.DEVICES -> if (selected) Icons.Rounded.Devices else Icons.Outlined.Devices
    }
    Icon(imageVector = icon, contentDescription = stringResource(tab.labelRes))
}

@Composable
private fun HubContent(
    isWide: Boolean,
    devices: List<DeviceNode>,
    wearNodes: List<com.example.wear.WearNodeInfo>,
    selectedTarget: String,
    localPlayback: com.example.media.LocalPlaybackSnapshot,
    cloudMedia: MediaState?,
    alarmsState: UiState<List<SharedAlarm>>,
    ringingAlarm: SharedAlarm?,
    onSelectTarget: (String) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onPickLocalAudio: () -> Unit,
    onDispatchSystemMediaKey: () -> Unit,
    onToggleAlarm: (SharedAlarm, Boolean) -> Unit,
    onTestRing: (SharedAlarm) -> Unit,
    onSnooze: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onDeleteAlarm: (String) -> Unit
) {
    if (isWide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            LazyColumn(
                modifier = Modifier.weight(1.05f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 84.dp)
            ) {
                if (ringingAlarm != null) {
                    item(key = "ringing_banner") {
                        RingingAlarmBanner(
                            alarm = ringingAlarm,
                            onSnooze = { onSnooze(ringingAlarm.id) },
                            onDismiss = { onDismiss(ringingAlarm.id) }
                        )
                    }
                }
                item(key = "device_strip") {
                    DeviceStatusStrip(
                        devices = devices,
                        wearNodes = wearNodes,
                        selectedTarget = selectedTarget,
                        onSelectTarget = onSelectTarget
                    )
                }
                item(key = "media_hub") {
                    MediaHubCard(
                        localPlayback = localPlayback,
                        cloudMediaState = cloudMedia,
                        selectedTarget = selectedTarget,
                        onSelectTarget = onSelectTarget,
                        onPlayPause = onPlayPause,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onSelectTrack = onSelectTrack,
                        onVolumeChange = onVolumeChange,
                        onPickLocalAudio = onPickLocalAudio,
                        onDispatchSystemMediaKey = onDispatchSystemMediaKey
                    )
                }
            }

            AlarmsTabContent(
                alarmsState = alarmsState,
                ringingAlarm = null,
                onToggleAlarm = onToggleAlarm,
                onTestRing = onTestRing,
                onSnooze = onSnooze,
                onDismiss = onDismiss,
                onDeleteAlarm = onDeleteAlarm,
                modifier = Modifier.weight(0.95f)
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (ringingAlarm != null) {
                item(key = "ringing_banner") {
                    RingingAlarmBanner(
                        alarm = ringingAlarm,
                        onSnooze = { onSnooze(ringingAlarm.id) },
                        onDismiss = { onDismiss(ringingAlarm.id) }
                    )
                }
            }

            item(key = "device_strip") {
                DeviceStatusStrip(
                    devices = devices,
                    wearNodes = wearNodes,
                    selectedTarget = selectedTarget,
                    onSelectTarget = onSelectTarget
                )
            }

            item(key = "media_hub") {
                MediaHubCard(
                    localPlayback = localPlayback,
                    cloudMediaState = cloudMedia,
                    selectedTarget = selectedTarget,
                    onSelectTarget = onSelectTarget,
                    onPlayPause = onPlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onSelectTrack = onSelectTrack,
                    onVolumeChange = onVolumeChange,
                    onPickLocalAudio = onPickLocalAudio,
                    onDispatchSystemMediaKey = onDispatchSystemMediaKey
                )
            }

            item(key = "alarms_header") {
                Text(
                    text = "ОБЩИЕ БУДИЛЬНИКИ",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            when (alarmsState) {
                is UiState.Loading -> item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                is UiState.Error -> item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text(
                            text = alarmsState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                is UiState.Success -> {
                    if (alarmsState.data.isEmpty()) {
                        item(key = "empty_alarms") { EmptyAlarmsCard() }
                    } else {
                        items(alarmsState.data, key = { it.id }) { alarm ->
                            AlarmCard(
                                alarm = alarm,
                                onToggleEnabled = { enabled -> onToggleAlarm(alarm, enabled) },
                                onTestRing = { onTestRing(alarm) },
                                onDelete = { onDeleteAlarm(alarm.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlarmsTabContent(
    alarmsState: UiState<List<SharedAlarm>>,
    ringingAlarm: SharedAlarm?,
    onToggleAlarm: (SharedAlarm, Boolean) -> Unit,
    onTestRing: (SharedAlarm) -> Unit,
    onSnooze: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onDeleteAlarm: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (ringingAlarm != null) {
            item(key = "alarms_ringing_banner") {
                RingingAlarmBanner(
                    alarm = ringingAlarm,
                    onSnooze = { onSnooze(ringingAlarm.id) },
                    onDismiss = { onDismiss(ringingAlarm.id) }
                )
            }
        }

        when (alarmsState) {
            is UiState.Loading -> item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            is UiState.Error -> item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium
                ) {
                    Text(
                        text = alarmsState.message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            is UiState.Success -> {
                if (alarmsState.data.isEmpty()) {
                    item(key = "empty_alarms_tab") { EmptyAlarmsCard() }
                } else {
                    items(alarmsState.data, key = { it.id }) { alarm ->
                        AlarmCard(
                            alarm = alarm,
                            onToggleEnabled = { enabled -> onToggleAlarm(alarm, enabled) },
                            onTestRing = { onTestRing(alarm) },
                            onDelete = { onDeleteAlarm(alarm.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyAlarmsCard() {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Alarm,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Пока нет общих будильников",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Нажмите +, чтобы создать будильник, который зазвонит на телефоне, часах Wear OS и ПК с Linux.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

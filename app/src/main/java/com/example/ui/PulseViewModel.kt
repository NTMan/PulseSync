package com.example.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.util.Log
import android.view.KeyEvent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.alarm.AlarmEvent
import com.example.alarm.AlarmEventBus
import com.example.alarm.AlarmRingService
import com.example.alarm.AlarmScheduler
import com.example.data.DeviceIdentityStore
import com.example.data.DeviceNode
import com.example.data.DevicePlatform
import com.example.data.MediaAction
import com.example.data.MediaState
import com.example.data.PulseSyncRepository
import com.example.data.RingState
import com.example.data.SharedAlarm
import com.example.data.UiState
import com.example.media.LocalPlaybackSnapshot
import com.example.media.MediaEngineController
import com.example.wear.WearActionBus
import com.example.wear.WearDataLayerBridge
import com.example.wear.WearNodeInfo
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

class PulseViewModel(
    private val appContext: Context,
    private val repository: PulseSyncRepository,
    private val identityStore: DeviceIdentityStore,
    private val mediaEngine: MediaEngineController,
    private val alarmScheduler: AlarmScheduler,
    private val wearBridge: WearDataLayerBridge,
    val currentUserId: String
) : ViewModel() {

    private val _selectedTarget = MutableStateFlow("phone")
    val selectedTarget: StateFlow<String> = _selectedTarget.asStateFlow()

    private val _connectedWearNodes = MutableStateFlow<List<WearNodeInfo>>(emptyList())
    val connectedWearNodes: StateFlow<List<WearNodeInfo>> = _connectedWearNodes.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    val localPlayback: StateFlow<LocalPlaybackSnapshot> = mediaEngine.snapshot

    private var phoneDeviceId: String = "phone_primary"
    private var lastSyncedAlarmRingingId: String? = null

    val devicesState: StateFlow<UiState<List<DeviceNode>>> = repository.observeDevices(currentUserId)
        .map<List<DeviceNode>, UiState<List<DeviceNode>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing devices", rootError)
            emit(UiState.Error(rootError.message ?: "Не удалось загрузить устройства"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val mediaState: StateFlow<UiState<MediaState?>> = repository.observeMediaState(currentUserId)
        .map<MediaState?, UiState<MediaState?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing mediaState", rootError)
            emit(UiState.Error(rootError.message ?: "Не удалось загрузить состояние плеера"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val alarmsState: StateFlow<UiState<List<SharedAlarm>>> = repository.observeAlarms(currentUserId)
        .map<List<SharedAlarm>, UiState<List<SharedAlarm>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing alarms", rootError)
            emit(UiState.Error(rootError.message ?: "Не удалось загрузить будильники"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    init {
        mediaEngine.connect()
        registerPhoneAndObserveSync()
    }

    @OptIn(FlowPreview::class)
    private fun registerPhoneAndObserveSync() {
        viewModelScope.launch {
            phoneDeviceId = identityStore.getOrCreatePhoneDeviceId()
            repository.upsertCurrentDevice(
                userId = currentUserId,
                deviceId = phoneDeviceId,
                name = identityStore.phoneDisplayName(),
                platform = DevicePlatform.PHONE,
                online = true,
                activePlayerName = "PulseSync Media3",
                batteryPercent = readBatteryPercent()
            )
            refreshWearNodes()
        }

        // Sync local Media3 state to Firestore & Wear OS when phone is active
        viewModelScope.launch {
            mediaEngine.snapshot
                .debounce(250L)
                .collectLatest { snap ->
                    if (snap.connected && _selectedTarget.value != "linux") {
                        repository.publishMediaState(
                            userId = currentUserId,
                            sourceDeviceId = phoneDeviceId,
                            sourcePlatform = DevicePlatform.PHONE,
                            trackTitle = snap.trackTitle,
                            artist = snap.artist,
                            playing = snap.playing,
                            volumePercent = snap.volumePercent,
                            positionMs = snap.positionMs,
                            durationMs = snap.durationMs
                        )
                    }
                }
        }

        // Push combined media + alarm state to Wear OS DataClient
        viewModelScope.launch {
            combine(mediaState, alarmsState) { mState, aState ->
                val media = (mState as? UiState.Success)?.data
                val alarms = (aState as? UiState.Success)?.data.orEmpty()
                media to alarms
            }.collectLatest { (media, alarms) ->
                wearBridge.pushStateToWatch(media, alarms)
            }
        }

        // Execute incoming cloud MediaCommands targeting Phone or All
        viewModelScope.launch {
            repository.observePendingCommands(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Command stream error: ${error.message}")
                }
                .collect { commands ->
                    commands.filter {
                        it.targetPlatform == DevicePlatform.PHONE.key || it.targetPlatform == "all"
                    }.forEach { cmd ->
                        when (MediaAction.fromKey(cmd.action)) {
                            MediaAction.PLAY_PAUSE -> mediaEngine.togglePlayPause()
                            MediaAction.PLAY -> mediaEngine.play()
                            MediaAction.PAUSE -> mediaEngine.pause()
                            MediaAction.NEXT -> mediaEngine.next()
                            MediaAction.PREVIOUS -> mediaEngine.previous()
                            MediaAction.SET_VOLUME -> cmd.volumePercent?.let {
                                mediaEngine.setVolumePercent(it.toInt())
                            }
                            MediaAction.SELECT_TRACK -> cmd.trackIndex?.let {
                                mediaEngine.selectTrack(it.toInt())
                            }
                        }
                        repository.markCommandExecuted(currentUserId, cmd.id)
                    }
                }
        }

        // React to incoming Wear OS watch messages
        viewModelScope.launch {
            WearActionBus.actions.collect { wearAction ->
                when (wearAction.action) {
                    "play_pause" -> onPlayPausePressed()
                    "next" -> onNextPressed()
                    "previous" -> onPreviousPressed()
                    "vol_up" -> onVolumeChange((localPlayback.value.volumePercent + 10).coerceAtMost(100))
                    "vol_down" -> onVolumeChange((localPlayback.value.volumePercent - 10).coerceAtLeast(0))
                    "alarm_snooze" -> wearAction.alarmId?.let { snoozeAlarm(it, DevicePlatform.WEAR) }
                    "alarm_dismiss" -> wearAction.alarmId?.let { dismissAlarm(it, DevicePlatform.WEAR) }
                }
            }
        }

        // React to local AlarmTriggerReceiver events (fire, snooze, dismiss)
        viewModelScope.launch {
            AlarmEventBus.events.collect { event ->
                when (event) {
                    is AlarmEvent.Fire -> {
                        if (event.alarmId.isNotBlank()) {
                            lastSyncedAlarmRingingId = event.alarmId
                            repository.updateAlarmRingState(
                                userId = currentUserId,
                                alarmId = event.alarmId,
                                ringState = RingState.RINGING,
                                lastActionBy = DevicePlatform.PHONE
                            )
                            sendAlarmAlertToWatch(event.alarmId, event.label, RingState.RINGING)
                        }
                    }
                    is AlarmEvent.Snooze -> {
                        if (event.alarmId.isNotBlank()) {
                            snoozeAlarm(event.alarmId, DevicePlatform.PHONE)
                        }
                    }
                    is AlarmEvent.Dismiss -> {
                        if (event.alarmId.isNotBlank()) {
                            dismissAlarm(event.alarmId, DevicePlatform.PHONE)
                        }
                    }
                }
            }
        }

        // Sync alarm schedules & remote ringing state
        viewModelScope.launch {
            alarmsState.collectLatest { state ->
                val alarms = (state as? UiState.Success)?.data ?: return@collectLatest
                alarmScheduler.syncSchedules(alarms)
                val ringingAlarm = alarms.firstOrNull {
                    it.ringState == RingState.RINGING.key &&
                        DevicePlatform.PHONE.key in it.targetPlatforms
                }
                if (ringingAlarm != null && lastSyncedAlarmRingingId != ringingAlarm.id) {
                    lastSyncedAlarmRingingId = ringingAlarm.id
                    AlarmRingService.start(appContext, ringingAlarm.id, ringingAlarm.label)
                    sendAlarmAlertToWatch(ringingAlarm.id, ringingAlarm.label, RingState.RINGING)
                } else if (ringingAlarm == null && lastSyncedAlarmRingingId != null) {
                    lastSyncedAlarmRingingId = null
                    AlarmRingService.stop(appContext)
                    sendAlarmAlertToWatch("", "", RingState.IDLE)
                }
            }
        }
    }

    fun selectControlTarget(target: String) {
        _selectedTarget.value = target
    }

    fun refreshWearNodes() {
        viewModelScope.launch {
            val nodes = wearBridge.getConnectedWatchNodes()
            _connectedWearNodes.value = nodes
            nodes.firstOrNull()?.let { watch ->
                repository.upsertCurrentDevice(
                    userId = currentUserId,
                    deviceId = "wear_${watch.id.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(40)}",
                    name = watch.displayName,
                    platform = DevicePlatform.WEAR,
                    online = watch.nearby,
                    activePlayerName = "Wear OS Remote",
                    batteryPercent = 100
                )
            }
        }
    }

    fun onPlayPausePressed() {
        when (_selectedTarget.value) {
            "linux" -> sendRemoteMediaCommand("linux", MediaAction.PLAY_PAUSE)
            "all" -> {
                mediaEngine.togglePlayPause()
                sendRemoteMediaCommand("linux", MediaAction.PLAY_PAUSE)
            }
            else -> mediaEngine.togglePlayPause()
        }
    }

    fun onNextPressed() {
        when (_selectedTarget.value) {
            "linux" -> sendRemoteMediaCommand("linux", MediaAction.NEXT)
            "all" -> {
                mediaEngine.next()
                sendRemoteMediaCommand("linux", MediaAction.NEXT)
            }
            else -> mediaEngine.next()
        }
    }

    fun onPreviousPressed() {
        when (_selectedTarget.value) {
            "linux" -> sendRemoteMediaCommand("linux", MediaAction.PREVIOUS)
            "all" -> {
                mediaEngine.previous()
                sendRemoteMediaCommand("linux", MediaAction.PREVIOUS)
            }
            else -> mediaEngine.previous()
        }
    }

    fun onSelectTrack(index: Int) {
        mediaEngine.selectTrack(index)
    }

    fun onPickAudioUri(uri: Uri) {
        mediaEngine.addAndPlayLocalUri(uri)
        _feedbackMessage.value = "Локальный трек добавлен в плеер"
    }

    fun onVolumeChange(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        when (_selectedTarget.value) {
            "linux" -> sendRemoteMediaCommand("linux", MediaAction.SET_VOLUME, volumePercent = clamped)
            "all" -> {
                mediaEngine.setVolumePercent(clamped)
                sendRemoteMediaCommand("linux", MediaAction.SET_VOLUME, volumePercent = clamped)
            }
            else -> mediaEngine.setVolumePercent(clamped)
        }
    }

    fun sendSystemMediaKeyToggle() {
        mediaEngine.dispatchExternalMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        _feedbackMessage.value = "Системная команда Play/Pause отправлена активному плееру"
    }

    private fun sendRemoteMediaCommand(
        targetPlatform: String,
        action: MediaAction,
        volumePercent: Int? = null
    ) {
        viewModelScope.launch {
            val res = repository.sendMediaCommand(
                userId = currentUserId,
                targetDeviceId = "${targetPlatform}_primary",
                targetPlatform = targetPlatform,
                action = action,
                issuedBy = DevicePlatform.PHONE,
                volumePercent = volumePercent
            )
            if (res.isFailure) {
                _feedbackMessage.value = "Не удалось отправить команду: ${res.exceptionOrNull()?.localizedMessage}"
            }
        }
    }

    fun createSharedAlarm(
        label: String,
        hour: Int,
        minute: Int,
        daysOfWeek: List<Int>,
        targetPlatforms: List<String>
    ) {
        viewModelScope.launch {
            val res = repository.createAlarm(
                userId = currentUserId,
                label = label,
                hour = hour,
                minute = minute,
                daysOfWeek = daysOfWeek,
                targetPlatforms = targetPlatforms
            )
            _feedbackMessage.value = if (res.isSuccess) {
                "Общий будильник сохранён и синхронизирован"
            } else {
                "Ошибка сохранения будильника: ${res.exceptionOrNull()?.localizedMessage}"
            }
        }
    }

    fun toggleAlarmEnabled(alarm: SharedAlarm, enabled: Boolean) {
        viewModelScope.launch {
            val res = repository.updateAlarmSchedule(
                userId = currentUserId,
                alarmId = alarm.id,
                label = alarm.label,
                hour = alarm.hour.toInt(),
                minute = alarm.minute.toInt(),
                daysOfWeek = alarm.daysOfWeek.map { it.toInt() },
                enabled = enabled,
                targetPlatforms = alarm.targetPlatforms
            )
            if (res.isFailure) {
                _feedbackMessage.value = "Не удалось обновить будильник"
            }
        }
    }

    fun testRingAlarm(alarm: SharedAlarm) {
        viewModelScope.launch {
            lastSyncedAlarmRingingId = alarm.id
            AlarmRingService.start(appContext, alarm.id, alarm.label)
            val res = repository.updateAlarmRingState(
                userId = currentUserId,
                alarmId = alarm.id,
                ringState = RingState.RINGING,
                lastActionBy = DevicePlatform.PHONE
            )
            sendAlarmAlertToWatch(alarm.id, alarm.label, RingState.RINGING)
            if (res.isFailure) {
                _feedbackMessage.value = "Не удалось отправить сигнал в облако"
            }
        }
    }

    fun snoozeAlarm(alarmId: String, byPlatform: DevicePlatform = DevicePlatform.PHONE) {
        viewModelScope.launch {
            lastSyncedAlarmRingingId = null
            AlarmRingService.stop(appContext)
            val snoozeUntil = System.currentTimeMillis() + 5 * 60_000L
            alarmScheduler.scheduleSnooze(alarmId, "Отложенный будильник", 5)
            repository.updateAlarmRingState(
                userId = currentUserId,
                alarmId = alarmId,
                ringState = RingState.SNOOZED,
                lastActionBy = byPlatform,
                snoozeUntilMs = snoozeUntil
            )
            sendAlarmAlertToWatch(alarmId, "", RingState.SNOOZED)
            _feedbackMessage.value = "Будильник отложен на 5 минут (${byPlatform.labelRu})"
        }
    }

    fun dismissAlarm(alarmId: String, byPlatform: DevicePlatform = DevicePlatform.PHONE) {
        viewModelScope.launch {
            lastSyncedAlarmRingingId = null
            AlarmRingService.stop(appContext)
            repository.updateAlarmRingState(
                userId = currentUserId,
                alarmId = alarmId,
                ringState = RingState.IDLE,
                lastActionBy = byPlatform
            )
            sendAlarmAlertToWatch(alarmId, "", RingState.IDLE)
            _feedbackMessage.value = "Будильник отключён (${byPlatform.labelRu})"
        }
    }

    fun deleteAlarm(alarmId: String) {
        viewModelScope.launch {
            alarmScheduler.cancel(alarmId)
            val res = repository.deleteAlarm(currentUserId, alarmId)
            if (res.isFailure) {
                _feedbackMessage.value = "Не удалось удалить будильник"
            }
        }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    private suspend fun sendAlarmAlertToWatch(alarmId: String, label: String, ringState: RingState) {
        val payload = JSONObject().apply {
            put("alarmId", alarmId)
            put("label", label)
            put("ringState", ringState.key)
        }.toString()
        wearBridge.sendWatchMessage(WearDataLayerBridge.PATH_ALARM_ALERT, payload)
    }

    private fun readBatteryPercent(): Int {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
    }

    override fun onCleared() {
        mediaEngine.release()
        super.onCleared()
    }

    private companion object {
        const val TAG = "PulseVM"
    }
}

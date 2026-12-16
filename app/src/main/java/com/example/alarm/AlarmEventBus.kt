package com.example.alarm

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AlarmEvent {
    data class Fire(val alarmId: String, val label: String) : AlarmEvent
    data class Snooze(val alarmId: String) : AlarmEvent
    data class Dismiss(val alarmId: String) : AlarmEvent
}

object AlarmEventBus {
    private val _events = MutableSharedFlow<AlarmEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AlarmEvent> = _events.asSharedFlow()

    private val _activeRingingAlarmId = MutableStateFlow<String?>(null)
    val activeRingingAlarmId: StateFlow<String?> = _activeRingingAlarmId.asStateFlow()

    fun emit(event: AlarmEvent) {
        when (event) {
            is AlarmEvent.Fire -> _activeRingingAlarmId.value = event.alarmId
            is AlarmEvent.Snooze, is AlarmEvent.Dismiss -> _activeRingingAlarmId.value = null
        }
        _events.tryEmit(event)
    }
}

package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class DevicePlatform(val key: String, val labelRu: String) {
    PHONE("phone", "Телефон"),
    WEAR("wear", "Часы Wear OS"),
    LINUX("linux", "Linux GNOME");

    companion object {
        fun fromKey(raw: String?): DevicePlatform =
            entries.firstOrNull { it.key == raw } ?: PHONE
    }
}

enum class RingState(val key: String, val labelRu: String) {
    IDLE("idle", "Ожидает"),
    RINGING("ringing", "Звонит"),
    SNOOZED("snoozed", "Отложен");

    companion object {
        fun fromKey(raw: String?): RingState =
            entries.firstOrNull { it.key == raw } ?: IDLE
    }
}

enum class MediaAction(val key: String) {
    PLAY_PAUSE("play_pause"),
    PLAY("play"),
    PAUSE("pause"),
    NEXT("next"),
    PREVIOUS("previous"),
    SET_VOLUME("set_volume"),
    SELECT_TRACK("select_track");

    companion object {
        fun fromKey(raw: String?): MediaAction =
            entries.firstOrNull { it.key == raw } ?: PLAY_PAUSE
    }
}

@Keep
@IgnoreExtraProperties
data class DeviceNode(
    @DocumentId val id: String = "",
    val name: String = "",
    val platform: String = DevicePlatform.PHONE.key,
    val online: Boolean = false,
    val activePlayerName: String = "",
    val batteryPercent: Long = 100L,
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MediaState(
    @DocumentId val id: String = "",
    val sourceDeviceId: String = "",
    val sourcePlatform: String = DevicePlatform.PHONE.key,
    val trackTitle: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val volumePercent: Long = 70L,
    val positionMs: Long = 0L,
    val durationMs: Long = 180000L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MediaCommand(
    @DocumentId val id: String = "",
    val targetDeviceId: String = "",
    val targetPlatform: String = "all",
    val action: String = MediaAction.PLAY_PAUSE.key,
    val volumePercent: Long? = null,
    val trackIndex: Long? = null,
    val issuedByPlatform: String = DevicePlatform.PHONE.key,
    val status: String = "pending",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SharedAlarm(
    @DocumentId val id: String = "",
    val label: String = "Будильник",
    val hour: Long = 7L,
    val minute: Long = 30L,
    val daysOfWeek: List<Long> = emptyList(),
    val enabled: Boolean = true,
    val targetPlatforms: List<String> = listOf(
        DevicePlatform.PHONE.key,
        DevicePlatform.WEAR.key,
        DevicePlatform.LINUX.key
    ),
    val ringState: String = RingState.IDLE.key,
    val snoozeUntilMs: Long? = null,
    val lastActionBy: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

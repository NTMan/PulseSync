package com.example.wearapp

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class WearAlarmSummary(
    val id: String,
    val label: String,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean,
    val ringState: String
)

data class WearUiState(
    val trackTitle: String = "PulseSync",
    val artist: String = "Ожидание телефона",
    val playing: Boolean = false,
    val volumePercent: Int = 70,
    val sourcePlatform: String = "phone",
    val ringingAlarmId: String? = null,
    val ringingAlarmLabel: String? = null,
    val alarms: List<WearAlarmSummary> = emptyList()
)

object WearStateStore {
    private val _state = MutableStateFlow(WearUiState())
    val state: StateFlow<WearUiState> = _state.asStateFlow()

    fun updateMediaAndAlarms(
        trackTitle: String,
        artist: String,
        playing: Boolean,
        volumePercent: Int,
        sourcePlatform: String,
        alarms: List<WearAlarmSummary>
    ) {
        val ringing = alarms.firstOrNull { it.ringState == "ringing" }
        _state.update {
            it.copy(
                trackTitle = trackTitle,
                artist = artist,
                playing = playing,
                volumePercent = volumePercent,
                sourcePlatform = sourcePlatform,
                alarms = alarms,
                ringingAlarmId = ringing?.id ?: it.ringingAlarmId,
                ringingAlarmLabel = ringing?.label ?: it.ringingAlarmLabel
            )
        }
    }

    fun updateAlarmAlert(alarmId: String?, label: String?, ringState: String) {
        _state.update {
            if (ringState == "ringing" && !alarmId.isNullOrBlank()) {
                it.copy(ringingAlarmId = alarmId, ringingAlarmLabel = label ?: "Будильник")
            } else {
                it.copy(ringingAlarmId = null, ringingAlarmLabel = null)
            }
        }
    }
}

class WearActionSender(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun send(action: String, alarmId: String? = null) {
        val payload = JSONObject().apply {
            put("action", action)
            if (!alarmId.isNullOrBlank()) put("alarmId", alarmId)
        }.toString().toByteArray(Charsets.UTF_8)

        Wearable.getNodeClient(appContext).connectedNodes
            .addOnSuccessListener { nodes ->
                nodes.forEach { node ->
                    Wearable.getMessageClient(appContext)
                        .sendMessage(node.id, "/pulsesync/wear_action", payload)
                }
            }
            .addOnFailureListener { e ->
                Log.w("WearActionSender", "Failed sending action to phone: ${e.message}")
            }
    }
}

class WearSyncService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        dataEvents.forEach { event ->
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == "/pulsesync/state") {
                val map = DataMapItem.fromDataItem(event.dataItem).dataMap
                val alarms = parseAlarms(map.getString("alarmsJson").orEmpty())
                WearStateStore.updateMediaAndAlarms(
                    trackTitle = map.getString("trackTitle").orEmpty().ifBlank { "PulseSync" },
                    artist = map.getString("artist").orEmpty(),
                    playing = map.getBoolean("playing", false),
                    volumePercent = map.getInt("volumePercent", 70),
                    sourcePlatform = map.getString("sourcePlatform").orEmpty().ifBlank { "phone" },
                    alarms = alarms
                )
            }
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != "/pulsesync/alarm_alert") return
        val raw = String(messageEvent.data, Charsets.UTF_8)
        try {
            val json = JSONObject(raw)
            val alarmId = json.optString("alarmId", "")
            val label = json.optString("label", "Будильник")
            val ringState = json.optString("ringState", "idle")
            WearStateStore.updateAlarmAlert(alarmId, label, ringState)
            if (ringState == "ringing") {
                vibrateWatch()
            }
        } catch (e: Exception) {
            Log.w("WearSyncService", "Invalid alarm alert: ${e.message}")
        }
    }

    private fun vibrateWatch() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 350, 250, 350), -1))
        } catch (_: Exception) {
        }
    }

    private fun parseAlarms(rawJson: String): List<WearAlarmSummary> {
        if (rawJson.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(rawJson)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                WearAlarmSummary(
                    id = obj.optString("id"),
                    label = obj.optString("label", "Будильник"),
                    hour = obj.optInt("hour", 7),
                    minute = obj.optInt("minute", 0),
                    enabled = obj.optBoolean("enabled", true),
                    ringState = obj.optString("ringState", "idle")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

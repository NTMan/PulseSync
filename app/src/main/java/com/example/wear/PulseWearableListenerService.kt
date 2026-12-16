package com.example.wear

import android.util.Log
import com.example.alarm.AlarmEvent
import com.example.alarm.AlarmEventBus
import com.example.alarm.AlarmRingService
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import org.json.JSONObject

class PulseWearableListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearDataLayerBridge.PATH_WEAR_ACTION) return
        val raw = String(messageEvent.data, Charsets.UTF_8)
        Log.d("WearListener", "Received watch message: $raw")
        try {
            val json = JSONObject(raw)
            val action = json.optString("action", "")
            val alarmId = json.optString("alarmId", "").takeIf { it.isNotBlank() }
            val volumeDelta = json.optInt("volumeDelta", 0)

            when (action) {
                "alarm_snooze" -> {
                    AlarmRingService.stop(this)
                    if (alarmId != null) {
                        AlarmEventBus.emit(AlarmEvent.Snooze(alarmId))
                    }
                    WearActionBus.emit(IncomingWearAction(action = action, alarmId = alarmId))
                }
                "alarm_dismiss" -> {
                    AlarmRingService.stop(this)
                    if (alarmId != null) {
                        AlarmEventBus.emit(AlarmEvent.Dismiss(alarmId))
                    }
                    WearActionBus.emit(IncomingWearAction(action = action, alarmId = alarmId))
                }
                else -> {
                    WearActionBus.emit(
                        IncomingWearAction(
                            action = action,
                            alarmId = alarmId,
                            volumeDelta = volumeDelta
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("WearListener", "Malformed watch action payload: ${e.message}")
        }
    }
}

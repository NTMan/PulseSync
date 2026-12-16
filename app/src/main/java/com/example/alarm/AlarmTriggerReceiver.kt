package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmTriggerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID).orEmpty()
        val label = intent.getStringExtra(EXTRA_ALARM_LABEL).orEmpty().ifBlank { "Общий будильник" }

        when (intent.action) {
            ACTION_FIRE -> {
                AlarmRingService.start(context, alarmId, label)
                AlarmEventBus.emit(AlarmEvent.Fire(alarmId, label))
            }
            ACTION_SNOOZE -> {
                AlarmRingService.stop(context)
                AlarmScheduler(context).scheduleSnooze(alarmId, label, snoozeMinutes = 5)
                AlarmEventBus.emit(AlarmEvent.Snooze(alarmId))
            }
            ACTION_DISMISS -> {
                AlarmRingService.stop(context)
                AlarmEventBus.emit(AlarmEvent.Dismiss(alarmId))
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.example.alarm.ACTION_FIRE"
        const val ACTION_SNOOZE = "com.example.alarm.ACTION_SNOOZE"
        const val ACTION_DISMISS = "com.example.alarm.ACTION_DISMISS"
        const val EXTRA_ALARM_ID = "alarm_id"
        const val EXTRA_ALARM_LABEL = "alarm_label"
    }
}

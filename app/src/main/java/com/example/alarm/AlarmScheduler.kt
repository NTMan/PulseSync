package com.example.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.data.DevicePlatform
import com.example.data.SharedAlarm
import java.util.Calendar

class AlarmScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun syncSchedules(alarms: List<SharedAlarm>) {
        alarms.forEach { alarm ->
            if (alarm.enabled && DevicePlatform.PHONE.key in alarm.targetPlatforms) {
                schedule(alarm)
            } else {
                cancel(alarm.id)
            }
        }
    }

    fun schedule(alarm: SharedAlarm) {
        if (alarm.id.isBlank()) return
        val triggerAtMillis = computeNextTriggerMillis(
            hour = alarm.hour.toInt(),
            minute = alarm.minute.toInt(),
            daysOfWeek = alarm.daysOfWeek.map { it.toInt() }
        )
        val pendingIntent = buildTriggerPendingIntent(alarm.id, alarm.label)
        try {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (e: SecurityException) {
            Log.w("AlarmScheduler", "Falling back to inexact alarm: ${e.message}")
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    fun scheduleSnooze(alarmId: String, label: String, snoozeMinutes: Int = 5) {
        if (alarmId.isBlank()) return
        val triggerAtMillis = System.currentTimeMillis() + snoozeMinutes * 60_000L
        val pendingIntent = buildTriggerPendingIntent(alarmId, label)
        try {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    fun cancel(alarmId: String) {
        if (alarmId.isBlank()) return
        alarmManager.cancel(buildTriggerPendingIntent(alarmId, ""))
    }

    private fun buildTriggerPendingIntent(alarmId: String, label: String): PendingIntent {
        val intent = Intent(appContext, AlarmTriggerReceiver::class.java).apply {
            action = AlarmTriggerReceiver.ACTION_FIRE
            putExtra(AlarmTriggerReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmTriggerReceiver.EXTRA_ALARM_LABEL, label)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        fun computeNextTriggerMillis(hour: Int, minute: Int, daysOfWeek: List<Int>): Long {
            val now = Calendar.getInstance()
            val candidate = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (daysOfWeek.isEmpty()) {
                if (candidate.timeInMillis <= now.timeInMillis) {
                    candidate.add(Calendar.DAY_OF_YEAR, 1)
                }
                return candidate.timeInMillis
            }
            for (offset in 0..7) {
                val probe = (candidate.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, offset)
                }
                // Calendar.DAY_OF_WEEK: Sun=1, Mon=2 .. Sat=7 -> ISO Mon=1..Sun=7
                val isoDay = ((probe.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1
                if (isoDay in daysOfWeek && probe.timeInMillis > now.timeInMillis) {
                    return probe.timeInMillis
                }
            }
            candidate.add(Calendar.DAY_OF_YEAR, 1)
            return candidate.timeInMillis
        }
    }
}

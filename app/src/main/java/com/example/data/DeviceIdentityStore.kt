package com.example.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.pulseDataStore by preferencesDataStore(name = "pulsesync_prefs")

class DeviceIdentityStore(private val context: Context) {
    private val deviceIdKey = stringPreferencesKey("phone_device_id")

    suspend fun getOrCreatePhoneDeviceId(): String {
        val existing = context.pulseDataStore.data.map { prefs -> prefs[deviceIdKey] }.first()
        if (!existing.isNullOrBlank() && existing.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
            return existing
        }
        val rawId = "phone_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        context.pulseDataStore.edit { prefs ->
            prefs[deviceIdKey] = rawId
        }
        return rawId
    }

    fun phoneDisplayName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty().ifBlank { "Android" }
        val combined = if (model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }.trim()
        return combined.take(80).ifBlank { "Android Phone" }
    }
}

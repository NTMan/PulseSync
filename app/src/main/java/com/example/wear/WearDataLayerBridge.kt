package com.example.wear

import android.content.Context
import android.util.Log
import com.example.data.MediaState
import com.example.data.SharedAlarm
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

data class WearNodeInfo(
    val id: String,
    val displayName: String,
    val nearby: Boolean
)

data class IncomingWearAction(
    val action: String,
    val alarmId: String? = null,
    val volumeDelta: Int = 0
)

object WearActionBus {
    private val _actions = MutableSharedFlow<IncomingWearAction>(extraBufferCapacity = 16)
    val actions: SharedFlow<IncomingWearAction> = _actions.asSharedFlow()

    fun emit(action: IncomingWearAction) {
        _actions.tryEmit(action)
    }
}

class WearDataLayerBridge(context: Context) {

    private val appContext = context.applicationContext

    suspend fun getConnectedWatchNodes(): List<WearNodeInfo> {
        return try {
            val nodes = Wearable.getNodeClient(appContext).connectedNodes.await()
            nodes.map { node ->
                WearNodeInfo(
                    id = node.id,
                    displayName = node.displayName.ifBlank { "Wear OS Watch" },
                    nearby = node.isNearby
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("WearBridge", "Wearable NodeClient unavailable: ${e.message}")
            emptyList()
        }
    }

    suspend fun pushStateToWatch(mediaState: MediaState?, alarms: List<SharedAlarm>) {
        try {
            val req = PutDataMapRequest.create(PATH_STATE).apply {
                dataMap.putString("trackTitle", mediaState?.trackTitle ?: "PulseSync")
                dataMap.putString("artist", mediaState?.artist ?: "Ожидание воспроизведения")
                dataMap.putBoolean("playing", mediaState?.playing ?: false)
                dataMap.putInt("volumePercent", (mediaState?.volumePercent ?: 70L).toInt())
                dataMap.putString("sourcePlatform", mediaState?.sourcePlatform ?: "phone")

                val alarmsArray = JSONArray()
                alarms.take(6).forEach { alarm ->
                    alarmsArray.put(
                        JSONObject().apply {
                            put("id", alarm.id)
                            put("label", alarm.label)
                            put("hour", alarm.hour)
                            put("minute", alarm.minute)
                            put("enabled", alarm.enabled)
                            put("ringState", alarm.ringState)
                        }
                    )
                }
                dataMap.putString("alarmsJson", alarmsArray.toString())
                dataMap.putLong("updatedAtMs", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()

            Wearable.getDataClient(appContext).putDataItem(req).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("WearBridge", "DataClient push skipped: ${e.message}")
        }
    }

    suspend fun sendWatchMessage(path: String, payload: String): Int {
        return try {
            val nodes = Wearable.getNodeClient(appContext).connectedNodes.await()
            var delivered = 0
            nodes.forEach { node ->
                Wearable.getMessageClient(appContext)
                    .sendMessage(node.id, path, payload.toByteArray(Charsets.UTF_8))
                    .await()
                delivered++
            }
            delivered
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("WearBridge", "MessageClient send skipped: ${e.message}")
            0
        }
    }

    companion object {
        const val PATH_STATE = "/pulsesync/state"
        const val PATH_WEAR_ACTION = "/pulsesync/wear_action"
        const val PATH_ALARM_ALERT = "/pulsesync/alarm_alert"
    }
}

package com.example.data

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class PulseSyncRepository(private val db: FirebaseFirestore) {

    private val auth = Firebase.auth

    private fun requireUserId(expectedUid: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Требуется вход через Google-аккаунт.")
        if (expectedUid != null) {
            check(uid == expectedUid) { "Аккаунт изменился; запись отменена." }
        }
        return uid
    }

    private fun <T> Flow<T>.logAndRethrowFirestoreErrors(path: String): Flow<T> =
        this.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val exceptionToLog = firestoreError ?: (error as? Exception)
            if (exceptionToLog != null && auth.currentUser != null) {
                handleFirestoreError(exceptionToLog, OperationType.LIST, path)
            }
            throw error
        }

    fun observeDevices(userId: String): Flow<List<DeviceNode>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/devices"
        emitAll(
            db.collection("users").document(uid).collection("devices")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        DeviceNode::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.platform }
                }
                .logAndRethrowFirestoreErrors(path)
        )
    }

    fun observeMediaState(userId: String): Flow<MediaState?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/mediaState/current"
        emitAll(
            db.collection("users").document(uid).collection("mediaState").document("current")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            MediaState::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .logAndRethrowFirestoreErrors(path)
        )
    }

    fun observePendingCommands(userId: String): Flow<List<MediaCommand>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/mediaCommands"
        emitAll(
            db.collection("users").document(uid).collection("mediaCommands")
                .whereEqualTo("status", "pending")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MediaCommand::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .logAndRethrowFirestoreErrors(path)
        )
    }

    fun observeAlarms(userId: String): Flow<List<SharedAlarm>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/alarms"
        emitAll(
            db.collection("users").document(uid).collection("alarms")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SharedAlarm::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(compareBy<SharedAlarm> { it.hour }.thenBy { it.minute })
                }
                .logAndRethrowFirestoreErrors(path)
        )
    }

    suspend fun upsertCurrentDevice(
        userId: String,
        deviceId: String,
        name: String,
        platform: DevicePlatform,
        online: Boolean,
        activePlayerName: String,
        batteryPercent: Int
    ): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("devices").document(deviceId)
        return try {
            requireUserId(userId)
            val safeName = name.trim().take(80).ifBlank { platform.labelRu }
            val safePlayer = activePlayerName.trim().take(80)
            val safeBattery = batteryPercent.coerceIn(0, 100)
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "name" to safeName,
                        "online" to online,
                        "activePlayerName" to safePlayer,
                        "batteryPercent" to safeBattery,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "name" to safeName,
                        "platform" to platform.key,
                        "online" to online,
                        "activePlayerName" to safePlayer,
                        "batteryPercent" to safeBattery,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun publishMediaState(
        userId: String,
        sourceDeviceId: String,
        sourcePlatform: DevicePlatform,
        trackTitle: String,
        artist: String,
        playing: Boolean,
        volumePercent: Int,
        positionMs: Long,
        durationMs: Long
    ): Result<Unit> {
        val docRef = db.collection("users").document(userId)
            .collection("mediaState").document("current")
        return try {
            requireUserId(userId)
            val safeTitle = trackTitle.trim().take(150).ifBlank { "PulseSync Audio" }
            val safeArtist = artist.trim().take(150)
            val safeVol = volumePercent.coerceIn(0, 100)
            val safePos = positionMs.coerceIn(0L, 86400000L)
            val safeDur = durationMs.coerceIn(0L, 86400000L)
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "sourceDeviceId" to sourceDeviceId.take(128),
                        "sourcePlatform" to sourcePlatform.key,
                        "trackTitle" to safeTitle,
                        "artist" to safeArtist,
                        "playing" to playing,
                        "volumePercent" to safeVol,
                        "positionMs" to safePos,
                        "durationMs" to safeDur,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "sourceDeviceId" to sourceDeviceId.take(128),
                        "sourcePlatform" to sourcePlatform.key,
                        "trackTitle" to safeTitle,
                        "artist" to safeArtist,
                        "playing" to playing,
                        "volumePercent" to safeVol,
                        "positionMs" to safePos,
                        "durationMs" to safeDur,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun sendMediaCommand(
        userId: String,
        targetDeviceId: String,
        targetPlatform: String,
        action: MediaAction,
        issuedBy: DevicePlatform,
        volumePercent: Int? = null,
        trackIndex: Int? = null
    ): Result<Unit> {
        val colRef = db.collection("users").document(userId).collection("mediaCommands")
        val docRef = colRef.document()
        return try {
            requireUserId(userId)
            val payload = mapOf(
                "targetDeviceId" to targetDeviceId.ifBlank { "any" }.take(128),
                "targetPlatform" to targetPlatform,
                "action" to action.key,
                "volumePercent" to volumePercent?.coerceIn(0, 100),
                "trackIndex" to trackIndex?.coerceIn(0, 100),
                "issuedByPlatform" to issuedBy.key,
                "status" to "pending",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun markCommandExecuted(userId: String, commandId: String): Result<Unit> {
        val docRef = db.collection("users").document(userId)
            .collection("mediaCommands").document(commandId)
        return try {
            requireUserId(userId)
            require(commandId.isNotBlank()) { "Command ID must not be blank" }
            docRef.update(
                mapOf(
                    "status" to "executed",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createAlarm(
        userId: String,
        label: String,
        hour: Int,
        minute: Int,
        daysOfWeek: List<Int>,
        targetPlatforms: List<String>
    ): Result<String> {
        val colRef = db.collection("users").document(userId).collection("alarms")
        val docRef = colRef.document()
        return try {
            requireUserId(userId)
            val safeLabel = label.trim().take(80).ifBlank { "Общий будильник" }
            val safePlatforms = targetPlatforms.filter { it in setOf("phone", "wear", "linux") }
                .distinct()
                .ifEmpty { listOf("phone", "wear", "linux") }
            val safeDays = daysOfWeek.filter { it in 1..7 }.distinct().sorted()
            val payload = mapOf(
                "label" to safeLabel,
                "hour" to hour.coerceIn(0, 23),
                "minute" to minute.coerceIn(0, 59),
                "daysOfWeek" to safeDays,
                "enabled" to true,
                "targetPlatforms" to safePlatforms,
                "ringState" to RingState.IDLE.key,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateAlarmSchedule(
        userId: String,
        alarmId: String,
        label: String,
        hour: Int,
        minute: Int,
        daysOfWeek: List<Int>,
        enabled: Boolean,
        targetPlatforms: List<String>
    ): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("alarms").document(alarmId)
        return try {
            requireUserId(userId)
            require(alarmId.isNotBlank()) { "Alarm ID must not be blank" }
            val safeLabel = label.trim().take(80).ifBlank { "Общий будильник" }
            val safePlatforms = targetPlatforms.filter { it in setOf("phone", "wear", "linux") }
                .distinct()
                .ifEmpty { listOf("phone") }
            val safeDays = daysOfWeek.filter { it in 1..7 }.distinct().sorted()
            docRef.update(
                mapOf(
                    "label" to safeLabel,
                    "hour" to hour.coerceIn(0, 23),
                    "minute" to minute.coerceIn(0, 59),
                    "daysOfWeek" to safeDays,
                    "enabled" to enabled,
                    "targetPlatforms" to safePlatforms,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateAlarmRingState(
        userId: String,
        alarmId: String,
        ringState: RingState,
        lastActionBy: DevicePlatform,
        snoozeUntilMs: Long? = null
    ): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("alarms").document(alarmId)
        return try {
            requireUserId(userId)
            require(alarmId.isNotBlank()) { "Alarm ID must not be blank" }
            val payload = mutableMapOf<String, Any>(
                "ringState" to ringState.key,
                "lastActionBy" to lastActionBy.key,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (snoozeUntilMs != null && snoozeUntilMs >= 0L) {
                payload["snoozeUntilMs"] = snoozeUntilMs
            }
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteAlarm(userId: String, alarmId: String): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("alarms").document(alarmId)
        return try {
            requireUserId(userId)
            require(alarmId.isNotBlank()) { "Alarm ID must not be blank" }
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }
}

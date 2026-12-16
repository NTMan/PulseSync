package com.example.media

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

data class AudioTrackSpec(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val uri: Uri
)

object BuiltInAudioCatalog {

    private data class SynthPreset(
        val id: String,
        val title: String,
        val artist: String,
        val baseFreqHz: Double,
        val chordFreqHz: Double,
        val durationSec: Int
    )

    private val presets = listOf(
        SynthPreset(
            id = "obsidian_pulse",
            title = "Obsidian Pulse (Ambient)",
            artist = "PulseSync Audio Engine",
            baseFreqHz = 220.0,
            chordFreqHz = 329.63,
            durationSec = 30
        ),
        SynthPreset(
            id = "nordic_dawn",
            title = "Nordic Dawn Synth",
            artist = "PulseSync Studio",
            baseFreqHz = 261.63,
            chordFreqHz = 392.00,
            durationSec = 30
        ),
        SynthPreset(
            id = "deep_focus_drone",
            title = "Deep Focus Resonance",
            artist = "PulseSync Synth",
            baseFreqHz = 174.61,
            chordFreqHz = 261.63,
            durationSec = 30
        )
    )

    fun loadTracks(context: Context): List<AudioTrackSpec> {
        val dir = File(context.cacheDir, "pulsesync_tracks").apply { mkdirs() }
        return presets.map { preset ->
            val file = File(dir, "${preset.id}.wav")
            if (!file.exists() || file.length() < 1024L) {
                writeWarmSynthWav(
                    file = file,
                    baseFreq = preset.baseFreqHz,
                    chordFreq = preset.chordFreqHz,
                    durationSec = preset.durationSec
                )
            }
            AudioTrackSpec(
                id = preset.id,
                title = preset.title,
                artist = preset.artist,
                durationMs = preset.durationSec * 1000L,
                uri = Uri.fromFile(file)
            )
        }
    }

    fun ensureAlarmChimeFile(context: Context): File {
        val dir = File(context.cacheDir, "pulsesync_tracks").apply { mkdirs() }
        val file = File(dir, "alarm_chime.wav")
        if (!file.exists() || file.length() < 1024L) {
            writeAlarmChimeWav(file)
        }
        return file
    }

    private fun writeWarmSynthWav(
        file: File,
        baseFreq: Double,
        chordFreq: Double,
        durationSec: Int
    ) {
        val sampleRate = 22050
        val totalSamples = sampleRate * durationSec
        val pcmBytes = ByteArray(totalSamples * 2)
        val buffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val lfo = 0.55 + 0.45 * sin(2.0 * PI * 0.25 * t)
            val fadeIn = (t / 0.6).coerceAtMost(1.0)
            val fadeOut = ((durationSec - t) / 0.6).coerceIn(0.0, 1.0)
            val env = fadeIn * fadeOut * lfo
            val sampleVal = (
                0.55 * sin(2.0 * PI * baseFreq * t) +
                    0.35 * sin(2.0 * PI * chordFreq * t) +
                    0.10 * sin(2.0 * PI * (baseFreq * 1.5) * t)
                ) * env * 0.35
            val pcm = (sampleVal * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buffer.putShort(pcm.toShort())
        }
        writeWavFile(file, sampleRate, pcmBytes)
    }

    private fun writeAlarmChimeWav(file: File) {
        val sampleRate = 22050
        val durationSec = 2
        val totalSamples = sampleRate * durationSec
        val pcmBytes = ByteArray(totalSamples * 2)
        val buffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val pulse = if ((t % 0.5) < 0.28) {
                val local = (t % 0.5) / 0.28
                sin(PI * local)
            } else {
                0.0
            }
            val wave = 0.65 * sin(2.0 * PI * 587.33 * t) + 0.35 * sin(2.0 * PI * 880.0 * t)
            val pcm = (wave * pulse * 0.55 * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buffer.putShort(pcm.toShort())
        }
        writeWavFile(file, sampleRate, pcmBytes)
    }

    private fun writeWavFile(file: File, sampleRate: Int, pcmData: ByteArray) {
        val dataSize = pcmData.size
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2) // Byte rate
            putShort(2) // Block align
            putShort(16) // Bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(pcmData)
        }
    }
}

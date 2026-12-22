package com.example.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sintetizador de audio ligero vía AudioTrack PCM para reproducir
 * los sonidos táctiles de teclas, envío, confirmaciones y errores de pi · fósforo.
 */
object PiSoundSynth {
    private const val SAMPLE_RATE = 22050
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var enabled: Boolean = true

    @Volatile
    private var lastKeyMs: Long = 0L

    fun key() {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastKeyMs < 36L) return
        lastKeyMs = now
        val freq = 1500.0 + Math.random() * 500.0
        playTone(freq, 28, Wave.TRIANGLE, 0.14)
    }

    fun tick() {
        if (!enabled) return
        playTone(1250.0, 46, Wave.SINE, 0.18)
    }

    fun send() {
        if (!enabled) return
        scope.launch {
            playToneSync(740.0, 62, Wave.SINE, 0.18)
            playToneSync(1180.0, 72, Wave.SINE, 0.18)
        }
    }

    fun ok() {
        if (!enabled) return
        playTone(1320.0, 56, Wave.SINE, 0.18)
    }

    fun chime() {
        if (!enabled) return
        scope.launch {
            playToneSync(660.0, 82, Wave.SINE, 0.17)
            playToneSync(880.0, 82, Wave.SINE, 0.17)
            playToneSync(1320.0, 120, Wave.SINE, 0.16)
        }
    }

    fun err() {
        if (!enabled) return
        playTone(185.0, 150, Wave.SAW, 0.14)
    }

    fun sweep() {
        if (!enabled) return
        playSweep(420.0, 1240.0, 170, 0.16)
    }

    private enum class Wave { SINE, TRIANGLE, SAW }

    private fun playTone(freq: Double, durationMs: Int, wave: Wave, gain: Double) {
        scope.launch { playToneSync(freq, durationMs, wave, gain) }
    }

    private fun playSweep(startFreq: Double, endFreq: Double, durationMs: Int, gain: Double) {
        scope.launch {
            val count = (SAMPLE_RATE * durationMs) / 1000
            val pcm = ShortArray(count)
            var phase = 0.0
            for (i in 0 until count) {
                val t = i.toDouble() / count
                val freq = startFreq + (endFreq - startFreq) * t
                phase += 2.0 * PI * freq / SAMPLE_RATE
                val env = (1.0 - t).coerceAtLeast(0.0)
                pcm[i] = (sin(phase) * env * gain * Short.MAX_VALUE).toInt().toShort()
            }
            writePcm(pcm)
        }
    }

    private fun playToneSync(freq: Double, durationMs: Int, wave: Wave, gain: Double) {
        val count = (SAMPLE_RATE * durationMs) / 1000
        val pcm = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val raw = when (wave) {
                Wave.SINE -> sin(2.0 * PI * freq * t)
                Wave.TRIANGLE -> {
                    val p = (freq * t) % 1.0
                    if (p < 0.5) 4.0 * p - 1.0 else 3.0 - 4.0 * p
                }
                Wave.SAW -> 2.0 * ((freq * t) % 1.0) - 1.0
            }
            val env = exp(-4.5 * progress)
            pcm[i] = (raw * env * gain * Short.MAX_VALUE).toInt().toShort()
        }
        writePcm(pcm)
    }

    private fun writePcm(pcm: ShortArray) {
        runCatching {
            val bytes = pcm.size * 2
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((pcm.size * 1000L / SAMPLE_RATE) + 25L)
            track.release()
        }
    }
}

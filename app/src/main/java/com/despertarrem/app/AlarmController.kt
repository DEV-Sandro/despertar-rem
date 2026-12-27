package com.despertarrem.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.sin

class AlarmController(private val context: Context) {

    @Volatile
    private var playing = false
    private var sirenThread: Thread? = null
    private var mediaPlayer: MediaPlayer? = null
    private var previousVolume: Int? = null

    fun isPlaying(): Boolean = playing

    @Synchronized
    fun start(fadeIn: Boolean, maxAlarmVolume: Boolean, useSystemAlarm: Boolean) {
        if (playing) return
        playing = true

        if (maxAlarmVolume) {
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                previousVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            } catch (_: SecurityException) {
                previousVolume = null
            } catch (_: Exception) {
                previousVolume = null
            }
        }

        startVibration()

        if (useSystemAlarm) {
            val ok = startSystemRingtone()
            if (!ok) startSyntheticSiren(fadeIn)
        } else {
            startSyntheticSiren(fadeIn)
        }
    }

    @Synchronized
    fun stop() {
        if (!playing) return
        playing = false

        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {
        }
        mediaPlayer = null

        sirenThread?.interrupt()
        sirenThread = null

        stopVibration()

        previousVolume?.let { oldVol ->
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0)
            } catch (_: Exception) {
            }
        }
        previousVolume = null
    }

    private fun startSystemRingtone(): Boolean {
        return try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: return false

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            true
        } catch (_: Exception) {
            mediaPlayer = null
            false
        }
    }

    private fun startSyntheticSiren(fadeIn: Boolean) {
        sirenThread = Thread({
            val sampleRate = 44100
            val bufSamples = 2048
            val minBufBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBufBytes, bufSamples * 2 * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (_: Exception) {
                return@Thread
            }

            val pcm = ShortArray(bufSamples)
            var phase = 0.0
            var totalSamples = 0L
            val fadeSamples = (sampleRate * 3.0).toLong()

            try {
                track.play()
                while (playing && !Thread.currentThread().isInterrupted) {
                    for (i in 0 until bufSamples) {
                        val tSec = totalSamples.toDouble() / sampleRate
                        // Alternate rising alarm chirp (sharp & hard to sleep through)
                        val cyclePos = tSec % 0.6
                        val freq = if (cyclePos < 0.3) {
                            880.0 + (cyclePos / 0.3) * 580.0
                        } else {
                            1460.0 - ((cyclePos - 0.3) / 0.3) * 420.0
                        }
                        val gain = if (fadeIn && totalSamples < fadeSamples) {
                            0.18 + 0.82 * (totalSamples.toDouble() / fadeSamples)
                        } else {
                            1.0
                        }
                        phase += 2.0 * PI * freq / sampleRate
                        if (phase >= 2.0 * PI) phase -= 2.0 * PI
                        val wave = sin(phase) * 0.85 + sin(phase * 2.0) * 0.15
                        pcm[i] = (wave * gain * 30000.0).toInt().coerceIn(-32767, 32767).toShort()
                        totalSamples++
                    }
                    track.write(pcm, 0, bufSamples)
                }
            } catch (_: Exception) {
            } finally {
                try {
                    track.stop()
                    track.release()
                } catch (_: Exception) {
                }
            }
        }, "DespertarREM-Siren").apply { start() }
    }

    private fun getVibrator(): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun startVibration() {
        val vib = getVibrator() ?: return
        if (!vib.hasVibrator()) return
        val pattern = longArrayOf(0, 650, 180, 650, 180)
        val effect = VibrationEffect.createWaveform(pattern, 0)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val vAttrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, vAttrs)
            } else {
                val aAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, aAttrs)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopVibration() {
        try {
            getVibrator()?.cancel()
        } catch (_: Exception) {
        }
    }
}

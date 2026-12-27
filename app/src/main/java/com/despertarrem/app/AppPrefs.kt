package com.despertarrem.app

import android.content.Context
import android.media.MediaRecorder

enum class DetectionPreset(
    val id: String,
    val deltaDb: Float,
    val minAbsoluteDb: Float,
    val minDurationMs: Long,
    val maxDurationMs: Long,
    val minGapMs: Long,
    val windowMs: Long
) {
    LIGHT(
        id = "light",
        deltaDb = 6.5f,
        minAbsoluteDb = -54f,
        minDurationMs = 70L,
        maxDurationMs = 1150L,
        minGapMs = 150L,
        windowMs = 5500L
    ),
    DEFAULT(
        id = "default",
        deltaDb = 9.5f,
        minAbsoluteDb = -48f,
        minDurationMs = 80L,
        maxDurationMs = 950L,
        minGapMs = 160L,
        windowMs = 4500L
    ),
    STRONG(
        id = "strong",
        deltaDb = 13.5f,
        minAbsoluteDb = -42f,
        minDurationMs = 80L,
        maxDurationMs = 850L,
        minGapMs = 170L,
        windowMs = 4000L
    )
}

data class DetectorConfig(
    val presetId: String = DetectionPreset.DEFAULT.id,
    val deltaDb: Float = DetectionPreset.DEFAULT.deltaDb,
    val minAbsoluteDb: Float = DetectionPreset.DEFAULT.minAbsoluteDb,
    val minDurationMs: Long = DetectionPreset.DEFAULT.minDurationMs,
    val maxDurationMs: Long = DetectionPreset.DEFAULT.maxDurationMs,
    val minGapMs: Long = DetectionPreset.DEFAULT.minGapMs,
    val windowMs: Long = DetectionPreset.DEFAULT.windowMs,
    val requiredPuffs: Int = 3,
    val fadeIn: Boolean = false,
    val maxAlarmVolume: Boolean = true,
    val useSystemAlarm: Boolean = false,
    val audioSourceMode: Int = 0, // 0 = VOICE_RECOGNITION, 1 = UNPROCESSED, 2 = MIC
    val calibratedFloorDb: Float = -56f
) {
    fun resolveAudioSource(): Int = when (audioSourceMode) {
        1 -> MediaRecorder.AudioSource.UNPROCESSED
        2 -> MediaRecorder.AudioSource.MIC
        else -> MediaRecorder.AudioSource.VOICE_RECOGNITION
    }
}

object AppPrefs {
    private const val NAME = "despertar_rem_prefs"

    /** Marcacoes simples do guia de preparo (passos que o Android nao deixa verificar). */
    fun getFlag(context: Context, key: String): Boolean =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).getBoolean(key, false)

    fun setFlag(context: Context, key: String, value: Boolean) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit().putBoolean(key, value).apply()
    }

    fun load(context: Context): DetectorConfig {
        val sp = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        val def = DetectionPreset.DEFAULT
        return DetectorConfig(
            presetId = sp.getString("presetId", def.id) ?: def.id,
            deltaDb = sp.getFloat("deltaDb", def.deltaDb),
            minAbsoluteDb = sp.getFloat("minAbsoluteDb", def.minAbsoluteDb),
            minDurationMs = sp.getLong("minDurationMs", def.minDurationMs),
            maxDurationMs = sp.getLong("maxDurationMs", def.maxDurationMs),
            minGapMs = sp.getLong("minGapMs", def.minGapMs),
            windowMs = sp.getLong("windowMs", def.windowMs),
            requiredPuffs = sp.getInt("requiredPuffs", 3).coerceIn(2, 5),
            fadeIn = sp.getBoolean("fadeIn", false),
            maxAlarmVolume = sp.getBoolean("maxAlarmVolume", true),
            useSystemAlarm = sp.getBoolean("useSystemAlarm", false),
            audioSourceMode = sp.getInt("audioSourceMode", 0).coerceIn(0, 2),
            calibratedFloorDb = sp.getFloat("calibratedFloorDb", -56f)
        )
    }

    fun save(context: Context, cfg: DetectorConfig) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("presetId", cfg.presetId)
            .putFloat("deltaDb", cfg.deltaDb)
            .putFloat("minAbsoluteDb", cfg.minAbsoluteDb)
            .putLong("minDurationMs", cfg.minDurationMs)
            .putLong("maxDurationMs", cfg.maxDurationMs)
            .putLong("minGapMs", cfg.minGapMs)
            .putLong("windowMs", cfg.windowMs)
            .putInt("requiredPuffs", cfg.requiredPuffs)
            .putBoolean("fadeIn", cfg.fadeIn)
            .putBoolean("maxAlarmVolume", cfg.maxAlarmVolume)
            .putBoolean("useSystemAlarm", cfg.useSystemAlarm)
            .putInt("audioSourceMode", cfg.audioSourceMode)
            .putFloat("calibratedFloorDb", cfg.calibratedFloorDb)
            .apply()
    }
}

package com.despertarrem.app

import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

data class FrameResult(
    val db: Double,
    val floorDb: Double,
    val thresholdDb: Double,
    val puffCount: Int,
    val requiredPuffs: Int,
    val isInPuff: Boolean,
    val calibrating: Boolean,
    val calibrationProgress: Float,
    val alarmTriggered: Boolean,
    val calibrationFinishedFloor: Double? = null,
    val eventMessage: String? = null
)

class PuffDetector(
    @Volatile private var config: DetectorConfig,
    private val sampleRate: Int = 16000
) {
    private enum class State { IDLE, IN_PUFF, COOLDOWN_LONG }

    private var state = State.IDLE
    private var noiseFloorDb = config.calibratedFloorDb.toDouble().coerceIn(-75.0, -25.0)
    private var puffStartMs = 0L
    private var peakDb = -90.0
    private var belowCount = 0
    private var lastAcceptedMs = 0L
    private var pauseUntilMs = 0L
    private val acceptedTimestamps = ArrayDeque<Long>()

    private var calibrating = false
    private var calibStartMs = 0L
    private val calibSamples = ArrayList<Double>(160)
    private val calibDurationMs = 4000L

    fun updateConfig(newConfig: DetectorConfig) {
        config = newConfig
    }

    fun startCalibration(nowMs: Long) {
        calibrating = true
        calibStartMs = nowMs
        calibSamples.clear()
        state = State.IDLE
        acceptedTimestamps.clear()
    }

    fun setCooldown(nowMs: Long, durationMs: Long = 1800L) {
        pauseUntilMs = nowMs + durationMs
        state = State.IDLE
        acceptedTimestamps.clear()
        belowCount = 0
    }

    fun processFrame(samples: ShortArray, count: Int, nowMs: Long): FrameResult {
        val cfg = config
        val safeCount = count.coerceAtLeast(1)
        val frameMs = safeCount * 1000.0 / sampleRate

        var sumSq = 0.0
        var diffSq = 0.0
        var prev = samples[0].toDouble() / 32768.0
        for (i in 0 until safeCount) {
            val s = samples[i].toDouble() / 32768.0
            sumSq += s * s
            if (i > 0) {
                val d = s - prev
                diffSq += d * d
                prev = s
            }
        }
        val rms = sqrt(sumSq / safeCount)
        val db = (20.0 * log10(max(rms, 1e-5))).coerceIn(-90.0, 0.0)
        val diffRms = if (safeCount > 1) sqrt(diffSq / (safeCount - 1)) else 0.0
        val hfRatio = diffRms / max(rms, 1e-5)

        var eventMsg: String? = null
        var finishedFloor: Double? = null
        var triggered = false

        // Calibration mode (measures ambient noise floor over 4s, skips first 200ms tap click)
        if (calibrating) {
            val elapsed = nowMs - calibStartMs
            if (elapsed > 200L) {
                calibSamples.add(db)
            }
            if (elapsed >= calibDurationMs) {
                calibrating = false
                if (calibSamples.isNotEmpty()) {
                    val sorted = calibSamples.sorted()
                    val idx = ((sorted.size - 1) * 0.60).toInt()
                    noiseFloorDb = sorted[idx].coerceIn(-75.0, -25.0)
                    finishedFloor = noiseFloorDb
                    eventMsg = String.format(
                        Locale.US,
                        "Calibrado: ruido ambiente = %.1f dB",
                        noiseFloorDb
                    )
                } else {
                    eventMsg = "Calibracao concluida sem amostras."
                }
            }
            val thresholdNow = max(noiseFloorDb + cfg.deltaDb, cfg.minAbsoluteDb.toDouble())
            return FrameResult(
                db = db,
                floorDb = noiseFloorDb,
                thresholdDb = thresholdNow,
                puffCount = 0,
                requiredPuffs = cfg.requiredPuffs,
                isInPuff = false,
                calibrating = calibrating,
                calibrationProgress = (elapsed.toFloat() / calibDurationMs.toFloat()).coerceIn(0f, 1f),
                alarmTriggered = false,
                calibrationFinishedFloor = finishedFloor,
                eventMessage = eventMsg
            )
        }

        // Remove expired timestamps outside window
        while (acceptedTimestamps.isNotEmpty() && (nowMs - acceptedTimestamps.first()) > cfg.windowMs) {
            acceptedTimestamps.removeFirst()
        }

        val thresholdDb = max(noiseFloorDb + cfg.deltaDb, cfg.minAbsoluteDb.toDouble())
        val releaseDb = thresholdDb - 2.5

        if (nowMs < pauseUntilMs) {
            return FrameResult(
                db = db,
                floorDb = noiseFloorDb,
                thresholdDb = thresholdDb,
                puffCount = acceptedTimestamps.size,
                requiredPuffs = cfg.requiredPuffs,
                isInPuff = false,
                calibrating = false,
                calibrationProgress = 0f,
                alarmTriggered = false
            )
        }

        when (state) {
            State.IDLE -> {
                if (db >= thresholdDb) {
                    state = State.IN_PUFF
                    puffStartMs = nowMs
                    peakDb = db
                    belowCount = 0
                } else if (acceptedTimestamps.isEmpty()) {
                    // Gently adapt baseline when room is quiet and no active sequence
                    if (db < noiseFloorDb) {
                        noiseFloorDb += (db - noiseFloorDb) * 0.08
                    } else if (db < releaseDb) {
                        noiseFloorDb += (db - noiseFloorDb) * 0.008
                    }
                    noiseFloorDb = noiseFloorDb.coerceIn(-75.0, -22.0)
                }
            }

            State.IN_PUFF -> {
                if (db > peakDb) peakDb = db
                if (db < releaseDb) {
                    belowCount++
                } else {
                    belowCount = 0
                }
                val durMs = (nowMs - puffStartMs)

                if (belowCount >= 2) {
                    val effectiveDur = (durMs - frameMs).toLong().coerceAtLeast(1L)
                    state = State.IDLE
                    val deltaOverFloor = peakDb - noiseFloorDb

                    when {
                        effectiveDur < cfg.minDurationMs -> {
                            eventMsg = String.format(
                                Locale.US,
                                "Ignorado (curto: %dms, +%.1fdB)",
                                effectiveDur, deltaOverFloor
                            )
                        }
                        effectiveDur > cfg.maxDurationMs -> {
                            eventMsg = String.format(
                                Locale.US,
                                "Ignorado (longo: %dms, +%.1fdB)",
                                effectiveDur, deltaOverFloor
                            )
                        }
                        lastAcceptedMs > 0L && (puffStartMs - lastAcceptedMs) < cfg.minGapMs -> {
                            eventMsg = String.format(
                                Locale.US,
                                "Ignorado (muito proximo: %dms)",
                                puffStartMs - lastAcceptedMs
                            )
                        }
                        else -> {
                            acceptedTimestamps.addLast(nowMs)
                            lastAcceptedMs = nowMs
                            eventMsg = String.format(
                                Locale.US,
                                "BUFADA %d/%d (%dms, +%.1fdB, hf %.2f)",
                                acceptedTimestamps.size, cfg.requiredPuffs,
                                effectiveDur, deltaOverFloor, hfRatio
                            )
                            if (acceptedTimestamps.size >= cfg.requiredPuffs) {
                                triggered = true
                                acceptedTimestamps.clear()
                                eventMsg = "ALARME DISPARADO (${cfg.requiredPuffs} bufadas!)"
                            }
                        }
                    }
                } else if (durMs > cfg.maxDurationMs + 300L) {
                    state = State.COOLDOWN_LONG
                    belowCount = 0
                    eventMsg = "Som continuo detectado — ignorado ate baixar"
                }
            }

            State.COOLDOWN_LONG -> {
                // If steady noise lasts (e.g. fan turned on), let floor creep slightly
                noiseFloorDb += (db - noiseFloorDb) * 0.004
                noiseFloorDb = noiseFloorDb.coerceIn(-75.0, -22.0)

                if (db < releaseDb) {
                    belowCount++
                    if (belowCount >= 3) {
                        state = State.IDLE
                        belowCount = 0
                    }
                } else {
                    belowCount = 0
                }
            }
        }

        val updatedThreshold = max(noiseFloorDb + cfg.deltaDb, cfg.minAbsoluteDb.toDouble())
        return FrameResult(
            db = db,
            floorDb = noiseFloorDb,
            thresholdDb = updatedThreshold,
            puffCount = acceptedTimestamps.size,
            requiredPuffs = cfg.requiredPuffs,
            isInPuff = (state == State.IN_PUFF),
            calibrating = false,
            calibrationProgress = 0f,
            alarmTriggered = triggered,
            eventMessage = eventMsg
        )
    }
}

package com.despertarrem.app

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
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

/** Passa-altas Butterworth de 4a ordem: tira o ronco grave do ventilador e do vento no microfone. */
private class HighPass(cutoffHz: Double, sampleRate: Int) {
    private class Biquad(cutoffHz: Double, sampleRate: Int, q: Double) {
        private val b0: Double
        private val b1: Double
        private val a1: Double
        private val a2: Double
        private var z1 = 0.0
        private var z2 = 0.0

        init {
            val w = 2.0 * PI * cutoffHz / sampleRate
            val alpha = sin(w) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = (1.0 + cos(w)) / 2.0 / a0
            b1 = -(1.0 + cos(w)) / a0
            a1 = -2.0 * cos(w) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b0 * x - a2 * y
            return y
        }
    }

    private val first = Biquad(cutoffHz, sampleRate, 0.5412)
    private val second = Biquad(cutoffHz, sampleRate, 1.3066)
    fun process(x: Double): Double = second.process(first.process(x))
}

/**
 * Detecta uma sequencia de sopros curtos.
 *
 * O gatilho acompanha o ruido do quarto por dois valores: o nivel tipico (mediana) e os picos
 * normais dele (percentil 95). Assim um ventilador que oscila levanta o gatilho em vez de dispara-lo.
 */
class PuffDetector(
    @Volatile private var config: DetectorConfig,
    private val sampleRate: Int = 16000
) {
    private companion object {
        const val HIGH_PASS_HZ = 400.0
        const val FILTER_LOSS_DB = 4.0      // energia do sopro que o filtro tira, em media
        const val TRACK_STEP_DB = 0.05      // ~1,5 dB por segundo
        const val TRACK_STEP_LOUD_DB = 0.12 // mais rapido quando o ruido mudou de vez
        const val MAX_RISE_MS = 170L        // sopro sobe rapido; rajada de vento sobe devagar
        const val MAX_LEARNED_DB = 6.0
        const val LEARN_DB = 1.0
        const val FORGET_DB_PER_MS = 1.0 / (10 * 60_000.0) // esquece 1 dB a cada 10 min
        const val CALIB_MS = 8000L
        const val CALIB_SKIP_MS = 700L      // ignora o barulho do toque na tela
        const val MIN_DB = -85.0
        const val MAX_FLOOR_DB = -18.0
    }

    private enum class State { IDLE, IN_PUFF, COOLDOWN_LONG }

    private val highPass = HighPass(HIGH_PASS_HZ, sampleRate)
    private var state = State.IDLE
    private var noiseFloorDb = config.calibratedFloorDb.toDouble().coerceIn(MIN_DB, MAX_FLOOR_DB)
    private var noisePeakDb = noiseFloorDb + 2.0
    private var learnedDb = 0.0
    private var lastFrameMs = 0L
    private var lastQuietMs = 0L
    private var puffStartMs = 0L
    private var puffRiseMs = 0L
    private var peakDb = -90.0
    private var belowCount = 0
    private var lastAcceptedMs = 0L
    private var pauseUntilMs = 0L
    private val acceptedTimestamps = ArrayDeque<Long>()

    private var calibrating = false
    private var calibStartMs = 0L
    private val calibSamples = ArrayList<Double>(300)

    fun updateConfig(newConfig: DetectorConfig) {
        config = newConfig
    }

    fun startCalibration(nowMs: Long) {
        calibrating = true
        calibStartMs = nowMs
        calibSamples.clear()
        state = State.IDLE
        learnedDb = 0.0
        acceptedTimestamps.clear()
    }

    fun setCooldown(nowMs: Long, durationMs: Long = 1800L) {
        pauseUntilMs = nowMs + durationMs
        state = State.IDLE
        acceptedTimestamps.clear()
        belowCount = 0
    }

    private fun threshold(cfg: DetectorConfig): Double =
        maxOf(
            noiseFloorDb + cfg.deltaDb,
            noisePeakDb + 1.0 + 0.45 * cfg.deltaDb, // folga tambem acima dos picos normais do ruido
            cfg.minAbsoluteDb - FILTER_LOSS_DB
        ) + learnedDb

    /** Mediana e percentil 95 seguidos quadro a quadro, sem guardar historico. */
    private fun trackNoise(db: Double, step: Double) {
        noiseFloorDb += if (db > noiseFloorDb) step * 0.5 else -step * 0.5
        noisePeakDb += if (db > noisePeakDb) step * 0.95 else -step * 0.05
        noiseFloorDb = noiseFloorDb.coerceIn(MIN_DB, MAX_FLOOR_DB)
        noisePeakDb = noisePeakDb.coerceIn(noiseFloorDb, MAX_FLOOR_DB + 10.0)
    }

    private fun learnFalseEvent() {
        learnedDb = (learnedDb + LEARN_DB).coerceAtMost(MAX_LEARNED_DB)
    }

    fun processFrame(samples: ShortArray, count: Int, nowMs: Long): FrameResult {
        val cfg = config
        val safeCount = count.coerceAtLeast(1)
        val frameMs = safeCount * 1000.0 / sampleRate

        var sumSq = 0.0
        for (i in 0 until safeCount) {
            val s = highPass.process(samples[i].toDouble() / 32768.0)
            sumSq += s * s
        }
        val rms = sqrt(sumSq / safeCount)
        val db = (20.0 * log10(max(rms, 1e-5))).coerceIn(-90.0, 0.0)

        if (lastFrameMs > 0L) {
            learnedDb = (learnedDb - (nowMs - lastFrameMs) * FORGET_DB_PER_MS).coerceAtLeast(0.0)
        }
        lastFrameMs = nowMs

        if (calibrating) return calibrate(cfg, db, nowMs)

        var eventMsg: String? = null
        var triggered = false

        // Sequencia que venceu sem completar = provavel ruido: exige um pouco mais das proximas
        var expired = false
        while (acceptedTimestamps.isNotEmpty() && (nowMs - acceptedTimestamps.first()) > cfg.windowMs) {
            acceptedTimestamps.removeFirst()
            expired = true
        }
        if (expired && acceptedTimestamps.isEmpty() && learnedDb < MAX_LEARNED_DB - 0.01) {
            learnFalseEvent()
            eventMsg = String.format(Locale.US, "Som isolado — gatilho subiu (+%.0f dB)", learnedDb)
        }

        val thresholdDb = threshold(cfg)
        val releaseDb = thresholdDb - max(3.0, 0.35 * (thresholdDb - noiseFloorDb))

        if (nowMs < pauseUntilMs) {
            lastQuietMs = nowMs
            return result(cfg, db, thresholdDb, eventMsg)
        }

        when (state) {
            State.IDLE -> {
                if (db >= thresholdDb) {
                    state = State.IN_PUFF
                    puffStartMs = nowMs
                    puffRiseMs = nowMs - lastQuietMs
                    peakDb = db
                    belowCount = 0
                } else {
                    if (db < releaseDb) lastQuietMs = nowMs
                    if (acceptedTimestamps.isEmpty()) trackNoise(db, TRACK_STEP_DB)
                }
            }

            State.IN_PUFF -> {
                if (db > peakDb) peakDb = db
                if (db < releaseDb) belowCount++ else belowCount = 0
                val durMs = nowMs - puffStartMs

                if (belowCount >= 2) {
                    val effectiveDur = (durMs - frameMs).toLong().coerceAtLeast(1L)
                    state = State.IDLE
                    lastQuietMs = nowMs
                    val over = peakDb - noiseFloorDb

                    val rejected = when {
                        effectiveDur < cfg.minDurationMs -> "curto"
                        effectiveDur > cfg.maxDurationMs -> "longo"
                        puffRiseMs > MAX_RISE_MS -> "subiu devagar"
                        lastAcceptedMs > 0L && (puffStartMs - lastAcceptedMs) < cfg.minGapMs -> "muito proximo"
                        else -> null
                    }
                    if (rejected != null) {
                        eventMsg = String.format(Locale.US, "Ignorado (%s: %dms, +%.1fdB)", rejected, effectiveDur, over)
                    } else {
                        acceptedTimestamps.addLast(nowMs)
                        lastAcceptedMs = nowMs
                        eventMsg = String.format(
                            Locale.US, "BUFADA %d/%d (%dms, +%.1fdB)",
                            acceptedTimestamps.size, cfg.requiredPuffs, effectiveDur, over
                        )
                        if (acceptedTimestamps.size >= cfg.requiredPuffs) {
                            triggered = true
                            acceptedTimestamps.clear()
                            eventMsg = "ALARME DISPARADO (${cfg.requiredPuffs} bufadas!)"
                        }
                    }
                } else if (durMs > cfg.maxDurationMs + 300L) {
                    state = State.COOLDOWN_LONG
                    belowCount = 0
                    acceptedTimestamps.clear()
                    eventMsg = "Som continuo detectado — ignorado ate baixar"
                }
            }

            State.COOLDOWN_LONG -> {
                trackNoise(db, TRACK_STEP_LOUD_DB)
                if (db < releaseDb) {
                    belowCount++
                    if (belowCount >= 3) {
                        state = State.IDLE
                        belowCount = 0
                        lastQuietMs = nowMs
                    }
                } else {
                    belowCount = 0
                }
            }
        }

        return result(cfg, db, threshold(cfg), eventMsg, triggered)
    }

    private fun calibrate(cfg: DetectorConfig, db: Double, nowMs: Long): FrameResult {
        val elapsed = nowMs - calibStartMs
        var finishedFloor: Double? = null
        var msg: String? = null
        if (elapsed > CALIB_SKIP_MS) calibSamples.add(db)
        if (elapsed >= CALIB_MS) {
            calibrating = false
            lastQuietMs = nowMs
            if (calibSamples.isNotEmpty()) {
                val sorted = calibSamples.sorted()
                noiseFloorDb = sorted[(sorted.size - 1) / 2].coerceIn(MIN_DB, MAX_FLOOR_DB)
                noisePeakDb = sorted[((sorted.size - 1) * 0.97).toInt()].coerceIn(noiseFloorDb, MAX_FLOOR_DB + 10.0)
                finishedFloor = noiseFloorDb
                msg = String.format(
                    Locale.US, "Calibrado: ruido %.1f dB, oscila +%.1f dB, gatilho %.1f dB",
                    noiseFloorDb, noisePeakDb - noiseFloorDb, threshold(cfg)
                )
            } else {
                msg = "Calibracao concluida sem amostras."
            }
        }
        return FrameResult(
            db = db,
            floorDb = noiseFloorDb,
            thresholdDb = threshold(cfg),
            puffCount = 0,
            requiredPuffs = cfg.requiredPuffs,
            isInPuff = false,
            calibrating = calibrating,
            calibrationProgress = (elapsed.toFloat() / CALIB_MS).coerceIn(0f, 1f),
            alarmTriggered = false,
            calibrationFinishedFloor = finishedFloor,
            eventMessage = msg
        )
    }

    private fun result(
        cfg: DetectorConfig,
        db: Double,
        thresholdDb: Double,
        eventMsg: String?,
        triggered: Boolean = false
    ) = FrameResult(
        db = db,
        floorDb = noiseFloorDb,
        thresholdDb = thresholdDb,
        puffCount = acceptedTimestamps.size,
        requiredPuffs = cfg.requiredPuffs,
        isInPuff = state == State.IN_PUFF,
        calibrating = false,
        calibrationProgress = 0f,
        alarmTriggered = triggered,
        eventMessage = eventMsg
    )
}

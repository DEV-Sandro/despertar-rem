package com.despertarrem.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class LevelMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val historySize = 52
    private val history = FloatArray(historySize) { -75f }
    private var floorDb = -56f
    private var thresholdDb = -46f
    private var alarm = false

    private val minDb = -75f
    private val maxDb = -5f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0A0F16.toInt() }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E293B.toInt()
        strokeWidth = 2f
    }
    private val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF59E0B.toInt()
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val threshPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF22D3EE.toInt()
        strokeWidth = 3.5f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF64748B.toInt()
        textSize = 24f
    }
    private val rect = RectF()

    fun pushSample(db: Double, floor: Double, threshold: Double, alarmRinging: Boolean) {
        System.arraycopy(history, 1, history, 0, historySize - 1)
        history[historySize - 1] = db.toFloat().coerceIn(minDb, maxDb)
        floorDb = floor.toFloat().coerceIn(minDb, maxDb)
        thresholdDb = threshold.toFloat().coerceIn(minDb, maxDb)
        alarm = alarmRinging
        invalidate()
    }

    private fun dbToY(db: Float, h: Float): Float {
        val norm = ((db - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
        return h - norm * (h - 16f) - 8f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, 18f, 18f, bgPaint)

        // Subtle horizontal dB grid lines
        listOf(-60f, -40f, -20f).forEach { lvl ->
            val y = dbToY(lvl, h)
            canvas.drawLine(0f, y, w, y, gridPaint)
            canvas.drawText("${lvl.toInt()}", 10f, y - 5f, textPaint)
        }

        // Bars
        val padLeft = 58f
        val plotW = (w - padLeft - 10f).coerceAtLeast(10f)
        val step = plotW / historySize
        val barW = (step * 0.72f).coerceAtLeast(2f)

        for (i in 0 until historySize) {
            val v = history[i]
            val yTop = dbToY(v, h)
            val x = padLeft + i * step
            barPaint.color = when {
                alarm -> 0xFFEF4444.toInt()
                v >= thresholdDb -> 0xFF22D3EE.toInt()
                v >= thresholdDb - 4f -> 0xFFF59E0B.toInt()
                else -> 0xFF334155.toInt()
            }
            rect.set(x, yTop, x + barW, h - 6f)
            canvas.drawRoundRect(rect, 4f, 4f, barPaint)
        }

        // Noise floor (dashed amber)
        val yFloor = dbToY(floorDb, h)
        canvas.drawLine(padLeft, yFloor, w - 8f, yFloor, floorPaint)

        // Threshold (solid cyan)
        val yThresh = dbToY(thresholdDb, h)
        canvas.drawLine(padLeft, yThresh, w - 8f, yThresh, threshPaint)
    }
}

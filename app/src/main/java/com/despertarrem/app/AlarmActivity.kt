package com.despertarrem.app

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlarmActivity : Activity() {

    private var flashAnim: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWakeScreen()
        setContentView(R.layout.activity_alarm)

        val root = findViewById<View>(R.id.alarmRoot)
        root.padForSystemBars(extraPx = 28)

        val tvClock = findViewById<TextView>(R.id.tvAlarmClock)
        tvClock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        // Flash bright red / pale white-pink to wake quickly
        flashAnim = ValueAnimator.ofObject(
            ArgbEvaluator(),
            0xFF991B1B.toInt(),
            0xFFEF4444.toInt(),
            0xFFFCA5A5.toInt(),
            0xFF991B1B.toInt()
        ).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                root.setBackgroundColor(anim.animatedValue as Int)
            }
            start()
        }

        findViewById<Button>(R.id.btnDismissResume).setOnClickListener {
            sendAction(MonitorService.ACTION_DISMISS_RESUME)
            finish()
        }

        findViewById<Button>(R.id.btnFalseAlarm).setOnClickListener {
            sendAction(MonitorService.ACTION_FALSE_ALARM)
            finish()
        }

        findViewById<Button>(R.id.btnDismissStopAll).setOnClickListener {
            sendAction(MonitorService.ACTION_STOP)
            finish()
        }
    }

    // Prevent accidental back press while half-asleep
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Intentionally ignored
    }

    private fun configureWakeScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lp = window.attributes
        lp.screenBrightness = 1.0f
        window.attributes = lp
    }

    private fun sendAction(action: String) {
        val intent = Intent(this, MonitorService::class.java).apply { this.action = action }
        startService(intent)
    }

    override fun onDestroy() {
        flashAnim?.cancel()
        super.onDestroy()
    }
}

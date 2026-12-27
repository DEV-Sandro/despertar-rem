package com.despertarrem.app

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlarmActivity : AppCompatActivity() {

    private var flashAnim: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWakeScreen()
        setContentView(R.layout.activity_alarm)

        val root = findViewById<View>(R.id.alarmRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sys.left + 28, sys.top + 28, sys.right + 28, sys.bottom + 28)
            insets
        }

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

        findViewById<Button>(R.id.btnDismissStopAll).setOnClickListener {
            sendAction(MonitorService.ACTION_STOP)
            finish()
        }

        // Prevent accidental back press while half-asleep
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Intentionally ignored
            }
        })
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

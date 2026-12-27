package com.despertarrem.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), MonitorService.Listener {

    private companion object {
        const val FLAG_ASKED_PERMS = "askedPermissionsOnce"
        const val FLAG_STEP3 = "guideHyperOsDone"
        const val FLAG_STEP4 = "guideLockDone"
    }

    private lateinit var rootContainer: View
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvDbReadout: TextView
    private lateinit var tvPuffCount: TextView
    private lateinit var tvCalibStatus: TextView
    private lateinit var levelMeterView: LevelMeterView
    private lateinit var dotsContainer: LinearLayout
    private lateinit var btnToggleMonitor: Button
    private lateinit var btnCalibrate: Button
    private lateinit var btnTestAlarm: Button
    private lateinit var btnNightMode: Button
    private lateinit var btnPresetLight: Button
    private lateinit var btnPresetDefault: Button
    private lateinit var btnPresetStrong: Button
    private lateinit var tvDeltaLabel: TextView
    private lateinit var sbDeltaDb: SeekBar
    private lateinit var tvCountLabel: TextView
    private lateinit var sbRequiredPuffs: SeekBar
    private lateinit var tvWindowLabel: TextView
    private lateinit var sbWindowSec: SeekBar
    private lateinit var spAudioSource: Spinner
    private lateinit var swFadeIn: Switch
    private lateinit var swMaxVolume: Switch
    private lateinit var swSystemAlarm: Switch
    private lateinit var tvChecklist: TextView
    private lateinit var btnBatterySettings: Button
    private lateinit var btnFullScreenSettings: Button
    private lateinit var btnAppInfo: Button
    private lateinit var btnPermissions: Button
    private lateinit var btnAutoStart: Button
    private lateinit var tvStep1: TextView
    private lateinit var tvStep2: TextView
    private lateinit var tvStep3: TextView
    private lateinit var tvStep4: TextView
    private lateinit var cbStep3: CheckBox
    private lateinit var cbStep4: CheckBox
    private lateinit var tvLog: TextView
    private lateinit var btnClearLog: TextView

    private lateinit var nightOverlay: LinearLayout
    private lateinit var tvNightStatus: TextView
    private lateinit var tvNightClock: TextView
    private lateinit var tvNightPuffs: TextView

    private var config = DetectorConfig()
    private var dotViews = mutableListOf<View>()
    private var suppressSpinnerEvent = true
    private var pendingStartAfterPerm = false
    private var openSettingsIfDenied = false

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val clockTick = object : Runnable {
        override fun run() {
            if (nightOverlay.visibility == View.VISIBLE) {
                tvNightClock.text = clockFmt.format(Date())
                clockHandler.postDelayed(this, 10000L)
            }
        }
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true || hasMicPermission()
        val shouldStart = pendingStartAfterPerm
        val allOk = micOk && hasNotifPermission()
        pendingStartAfterPerm = false
        if (micOk && shouldStart) {
            startMonitorService()
        } else if (!micOk) {
            Toast.makeText(this, "Permissao de microfone obrigatoria.", Toast.LENGTH_LONG).show()
        }
        // Depois de duas recusas o Android nao mostra mais o pedido: abre as configs do app.
        if (openSettingsIfDenied && !allOk) openAppDetails()
        openSettingsIfDenied = false
        updateChecklist()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        config = AppPrefs.load(this)
        bindViews()
        applyEdgeToEdgeInsets()
        setupControls()
        renderConfigToUi()
        refreshLogsFromService()
        updateChecklist()

        if (!AppPrefs.getFlag(this, FLAG_ASKED_PERMS)) {
            AppPrefs.setFlag(this, FLAG_ASKED_PERMS, true)
            requestMissingPermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        MonitorService.addListener(this)
    }

    override fun onResume() {
        super.onResume()
        updateChecklist()
    }

    override fun onStop() {
        MonitorService.removeListener(this)
        clockHandler.removeCallbacks(clockTick)
        super.onStop()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvDbReadout = findViewById(R.id.tvDbReadout)
        tvPuffCount = findViewById(R.id.tvPuffCount)
        tvCalibStatus = findViewById(R.id.tvCalibStatus)
        levelMeterView = findViewById(R.id.levelMeterView)
        dotsContainer = findViewById(R.id.dotsContainer)
        btnToggleMonitor = findViewById(R.id.btnToggleMonitor)
        btnCalibrate = findViewById(R.id.btnCalibrate)
        btnTestAlarm = findViewById(R.id.btnTestAlarm)
        btnNightMode = findViewById(R.id.btnNightMode)
        btnPresetLight = findViewById(R.id.btnPresetLight)
        btnPresetDefault = findViewById(R.id.btnPresetDefault)
        btnPresetStrong = findViewById(R.id.btnPresetStrong)
        tvDeltaLabel = findViewById(R.id.tvDeltaLabel)
        sbDeltaDb = findViewById(R.id.sbDeltaDb)
        tvCountLabel = findViewById(R.id.tvCountLabel)
        sbRequiredPuffs = findViewById(R.id.sbRequiredPuffs)
        tvWindowLabel = findViewById(R.id.tvWindowLabel)
        sbWindowSec = findViewById(R.id.sbWindowSec)
        spAudioSource = findViewById(R.id.spAudioSource)
        swFadeIn = findViewById(R.id.swFadeIn)
        swMaxVolume = findViewById(R.id.swMaxVolume)
        swSystemAlarm = findViewById(R.id.swSystemAlarm)
        tvChecklist = findViewById(R.id.tvChecklist)
        btnBatterySettings = findViewById(R.id.btnBatterySettings)
        btnFullScreenSettings = findViewById(R.id.btnFullScreenSettings)
        btnAppInfo = findViewById(R.id.btnAppInfo)
        btnPermissions = findViewById(R.id.btnPermissions)
        btnAutoStart = findViewById(R.id.btnAutoStart)
        tvStep1 = findViewById(R.id.tvStep1)
        tvStep2 = findViewById(R.id.tvStep2)
        tvStep3 = findViewById(R.id.tvStep3)
        tvStep4 = findViewById(R.id.tvStep4)
        cbStep3 = findViewById(R.id.cbStep3)
        cbStep4 = findViewById(R.id.cbStep4)
        tvLog = findViewById(R.id.tvLog)
        btnClearLog = findViewById(R.id.btnClearLog)

        nightOverlay = findViewById(R.id.nightOverlay)
        tvNightStatus = findViewById(R.id.tvNightStatus)
        tvNightClock = findViewById(R.id.tvNightClock)
        tvNightPuffs = findViewById(R.id.tvNightPuffs)
    }

    private fun applyEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupControls() {
        val sourceLabels = listOf(
            "VOICE_RECOGNITION (padrao)",
            "UNPROCESSED (bruto)",
            "MIC (normal)"
        )
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sourceLabels)
        spAudioSource.adapter = adapter
        spAudioSource.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (suppressSpinnerEvent || pos == config.audioSourceMode) return
                config = config.copy(audioSourceMode = pos)
                saveAndNotifyService()
                Toast.makeText(
                    this@MainActivity,
                    "Fonte trocada. Se estiver rodando, pare e inicie novamente.",
                    Toast.LENGTH_SHORT
                ).show()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        btnToggleMonitor.setOnClickListener {
            if (MonitorService.isRunning) {
                sendServiceAction(MonitorService.ACTION_STOP)
            } else {
                requestPermissionsAndStart()
            }
        }

        btnCalibrate.setOnClickListener {
            if (!MonitorService.isRunning) {
                Toast.makeText(this, "Inicie o monitoramento primeiro para calibrar.", Toast.LENGTH_SHORT).show()
            } else {
                sendServiceAction(MonitorService.ACTION_CALIBRATE)
            }
        }

        btnTestAlarm.setOnClickListener {
            if (!hasMicPermission()) {
                requestPermissionsAndStart()
                return@setOnClickListener
            }
            sendServiceAction(MonitorService.ACTION_TEST_ALARM)
        }

        btnNightMode.setOnClickListener { enterNightMode() }

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                exitNightMode()
                return true
            }
        })
        nightOverlay.setOnTouchListener { _, ev ->
            gestureDetector.onTouchEvent(ev)
            true
        }

        btnPresetLight.setOnClickListener { applyPreset(DetectionPreset.LIGHT) }
        btnPresetDefault.setOnClickListener { applyPreset(DetectionPreset.DEFAULT) }
        btnPresetStrong.setOnClickListener { applyPreset(DetectionPreset.STRONG) }

        sbDeltaDb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val delta = 4.0f + progress / 10.0f // 4.0 .. 20.0 dB
                tvDeltaLabel.text = String.format(Locale.US, "Folga acima do ruido do quarto: +%.1f dB", delta)
                if (fromUser) {
                    config = config.copy(presetId = "custom", deltaDb = delta)
                    updatePresetChips()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { saveAndNotifyService() }
        })

        sbRequiredPuffs.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val req = 2 + progress // 2..5
                tvCountLabel.text = "Bufadas seguidas para disparar: $req"
                if (fromUser) {
                    config = config.copy(requiredPuffs = req)
                    rebuildDots(req)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { saveAndNotifyService() }
        })

        sbWindowSec.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val sec = 2.5f + progress * 0.5f // 2.5 .. 8.0s
                tvWindowLabel.text = String.format(Locale.US, "Janela de tempo maxima: %.1f s", sec)
                if (fromUser) {
                    config = config.copy(windowMs = (sec * 1000L).toLong())
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { saveAndNotifyService() }
        })

        swFadeIn.setOnCheckedChangeListener { _, checked ->
            config = config.copy(fadeIn = checked)
            saveAndNotifyService()
        }
        swMaxVolume.setOnCheckedChangeListener { _, checked ->
            config = config.copy(maxAlarmVolume = checked)
            saveAndNotifyService()
        }
        swSystemAlarm.setOnCheckedChangeListener { _, checked ->
            config = config.copy(useSystemAlarm = checked)
            saveAndNotifyService()
        }

        btnBatterySettings.setOnClickListener { openBatteryOptimizationSettings() }
        btnFullScreenSettings.setOnClickListener { openFullScreenIntentSettings() }
        btnAppInfo.setOnClickListener { openAppDetails() }
        btnAutoStart.setOnClickListener { openAutoStartSettings() }
        btnPermissions.setOnClickListener {
            openSettingsIfDenied = true
            requestMissingPermissions()
        }

        cbStep3.isChecked = AppPrefs.getFlag(this, FLAG_STEP3)
        cbStep4.isChecked = AppPrefs.getFlag(this, FLAG_STEP4)
        cbStep3.setOnCheckedChangeListener { _, checked ->
            AppPrefs.setFlag(this, FLAG_STEP3, checked)
            updateChecklist()
        }
        cbStep4.setOnCheckedChangeListener { _, checked ->
            AppPrefs.setFlag(this, FLAG_STEP4, checked)
            updateChecklist()
        }

        btnClearLog.setOnClickListener {
            MonitorService.clearLogs()
            tvLog.text = "Log limpo."
        }
    }

    private fun applyPreset(preset: DetectionPreset) {
        config = config.copy(
            presetId = preset.id,
            deltaDb = preset.deltaDb,
            minAbsoluteDb = preset.minAbsoluteDb,
            minDurationMs = preset.minDurationMs,
            maxDurationMs = preset.maxDurationMs,
            minGapMs = preset.minGapMs,
            windowMs = preset.windowMs
        )
        renderConfigToUi()
        saveAndNotifyService()
    }

    private fun renderConfigToUi() {
        val deltaProgress = ((config.deltaDb - 4.0f) * 10f).toInt().coerceIn(0, 160)
        sbDeltaDb.progress = deltaProgress
        tvDeltaLabel.text = String.format(Locale.US, "Folga acima do ruido do quarto: +%.1f dB", config.deltaDb)

        sbRequiredPuffs.progress = (config.requiredPuffs - 2).coerceIn(0, 3)
        tvCountLabel.text = "Bufadas seguidas para disparar: ${config.requiredPuffs}"

        val winSec = config.windowMs / 1000f
        sbWindowSec.progress = ((winSec - 2.5f) / 0.5f).toInt().coerceIn(0, 11)
        tvWindowLabel.text = String.format(Locale.US, "Janela de tempo maxima: %.1f s", winSec)

        suppressSpinnerEvent = true
        spAudioSource.setSelection(config.audioSourceMode.coerceIn(0, 2))
        suppressSpinnerEvent = false

        swFadeIn.isChecked = config.fadeIn
        swMaxVolume.isChecked = config.maxAlarmVolume
        swSystemAlarm.isChecked = config.useSystemAlarm

        rebuildDots(config.requiredPuffs)
        updatePresetChips()
    }

    private fun updatePresetChips() {
        btnPresetLight.setBackgroundResource(
            if (config.presetId == DetectionPreset.LIGHT.id) R.drawable.bg_chip_active else R.drawable.bg_chip_idle
        )
        btnPresetDefault.setBackgroundResource(
            if (config.presetId == DetectionPreset.DEFAULT.id) R.drawable.bg_chip_active else R.drawable.bg_chip_idle
        )
        btnPresetStrong.setBackgroundResource(
            if (config.presetId == DetectionPreset.STRONG.id) R.drawable.bg_chip_active else R.drawable.bg_chip_idle
        )
    }

    private fun rebuildDots(count: Int) {
        dotsContainer.removeAllViews()
        dotViews.clear()
        val sizePx = (24 * resources.displayMetrics.density).toInt()
        val marginPx = (10 * resources.displayMetrics.density).toInt()
        for (i in 0 until count) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    setMargins(marginPx, 0, marginPx, 0)
                }
                setBackgroundResource(R.drawable.bg_dot_off)
            }
            dotsContainer.addView(v)
            dotViews.add(v)
        }
    }

    private fun saveAndNotifyService() {
        AppPrefs.save(this, config)
        if (MonitorService.isRunning) {
            sendServiceAction(MonitorService.ACTION_UPDATE_CONFIG)
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasNotifPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

    private fun missingPermissions(): List<String> {
        val needed = mutableListOf<String>()
        if (!hasMicPermission()) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission()) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return needed
    }

    private fun requestMissingPermissions() {
        val needed = missingPermissions()
        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray())
    }

    private fun requestPermissionsAndStart() {
        // So o microfone e obrigatorio para iniciar; recusar notificacoes nao trava o botao.
        if (!hasMicPermission()) {
            pendingStartAfterPerm = true
            requestMissingPermissions()
        } else {
            startMonitorService()
        }
    }

    private fun startMonitorService() {
        val intent = Intent(this, MonitorService::class.java).apply {
            action = MonitorService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, MonitorService::class.java).apply {
            this.action = action
        }
        if (action == MonitorService.ACTION_TEST_ALARM || action == MonitorService.ACTION_START) {
            ContextCompat.startForegroundService(this, intent)
        } else {
            startService(intent)
        }
    }

    private fun openBatteryOptimizationSettings() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(i)
            } else {
                Toast.makeText(this, "Otimizacao de bateria ja esta liberada!", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            openAppDetails()
        }
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val i = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(i)
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(this, "Disponivel automaticamente nesta versao do Android.", Toast.LENGTH_SHORT).show()
    }

    private fun openAppDetails() {
        try {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private fun openAutoStartSettings() {
        // Tela de Inicio automatico da MIUI/HyperOS; em outros aparelhos cai nas configs do app.
        try {
            startActivity(
                Intent().setComponent(
                    ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"
                    )
                )
            )
        } catch (_: Exception) {
            openAppDetails()
        }
    }

    private fun updateChecklist() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        val fullScreenOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()
        } else true

        val step1 = hasMicPermission() && hasNotifPermission()
        val step2 = batteryOk && fullScreenOk
        val step3 = cbStep3.isChecked
        val step4 = cbStep4.isChecked

        renderStep(tvStep1, "1. Microfone e notificações", step1)
        renderStep(tvStep2, "2. Bateria e tela cheia", step2)
        renderStep(tvStep3, "3. Configurações do HyperOS", step3)
        renderStep(tvStep4, "4. Cadeado nos Recentes", step4)

        btnPermissions.visibility = if (step1) View.GONE else View.VISIBLE
        btnBatterySettings.visibility = if (batteryOk) View.GONE else View.VISIBLE
        btnFullScreenSettings.visibility = if (fullScreenOk) View.GONE else View.VISIBLE

        val done = listOf(step1, step2, step3, step4).count { it }
        tvChecklist.text = if (done == 4) "Tudo pronto para a noite" else "$done de 4 passos concluídos"
        tvChecklist.setTextColor(
            ContextCompat.getColor(this, if (done == 4) R.color.accent_green else R.color.accent_amber)
        )
    }

    private fun renderStep(view: TextView, label: String, done: Boolean) {
        view.text = if (done) "✓ $label" else label
        view.setTextColor(ContextCompat.getColor(this, if (done) R.color.accent_green else R.color.text_primary))
    }

    private fun enterNightMode() {
        nightOverlay.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lp = window.attributes
        lp.screenBrightness = 0.02f
        window.attributes = lp
        tvNightClock.text = clockFmt.format(Date())
        clockHandler.postDelayed(clockTick, 10000L)
    }

    private fun exitNightMode() {
        nightOverlay.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        clockHandler.removeCallbacks(clockTick)
    }

    private fun refreshLogsFromService() {
        val logs = MonitorService.getLogs()
        tvLog.text = if (logs.isEmpty()) "Aguardando leituras..." else logs.joinToString("\n")
    }

    override fun onSnapshot(snapshot: MonitorSnapshot) {
        if (snapshot.alarmRinging) {
            tvStatusBadge.text = "ALARME!"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.accent_red))
            tvStatusBadge.setBackgroundResource(R.drawable.bg_chip_idle)
            tvNightStatus.text = "ALARME!"
        } else if (snapshot.calibrating) {
            tvStatusBadge.text = "CALIBRANDO"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
            tvStatusBadge.setBackgroundResource(R.drawable.bg_chip_idle)
            val pct = (snapshot.calibrationProgress * 100).toInt()
            tvCalibStatus.text = "Fique em silencio... calibrando ruido do quarto ($pct%)"
        } else if (snapshot.running) {
            tvStatusBadge.text = "MONITORANDO"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
            tvStatusBadge.setBackgroundResource(R.drawable.bg_chip_active)
            tvCalibStatus.text = "Pode bloquear a tela. Deixe o celular proximo ao travesseiro."
            tvNightStatus.text = "MONITORANDO"
        } else {
            tvStatusBadge.text = "PARADO"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            tvStatusBadge.setBackgroundResource(R.drawable.bg_chip_idle)
            tvCalibStatus.text = snapshot.errorText ?: "Toque em Iniciar para armar o microfone antes de dormir."
            tvNightStatus.text = "PARADO"
        }

        if (snapshot.running) {
            btnToggleMonitor.text = "PARAR MONITORAMENTO"
            btnToggleMonitor.setBackgroundResource(R.drawable.bg_button_danger)
            tvDbReadout.text = String.format(
                Locale.US,
                "Nivel: %.1f dB | Ruido: %.1f dB | Gatilho: %.1f dB",
                snapshot.db, snapshot.floorDb, snapshot.thresholdDb
            )
            levelMeterView.pushSample(snapshot.db, snapshot.floorDb, snapshot.thresholdDb, snapshot.alarmRinging)
        } else {
            btnToggleMonitor.text = "INICIAR MONITORAMENTO"
            btnToggleMonitor.setBackgroundResource(R.drawable.bg_button_primary)
            tvDbReadout.text = "Nivel: -- dB | Ruido: -- dB | Gatilho: -- dB"
        }

        if (dotViews.size != snapshot.requiredPuffs) {
            rebuildDots(snapshot.requiredPuffs)
        }
        for (i in dotViews.indices) {
            val res = when {
                snapshot.alarmRinging -> R.drawable.bg_dot_alarm
                i < snapshot.puffCount -> R.drawable.bg_dot_on
                else -> R.drawable.bg_dot_off
            }
            dotViews[i].setBackgroundResource(res)
        }
        tvPuffCount.text = "${snapshot.puffCount} / ${snapshot.requiredPuffs}"
        tvNightPuffs.text = "${snapshot.puffCount} / ${snapshot.requiredPuffs}"
    }

    override fun onLog(line: String) {
        refreshLogsFromService()
    }
}

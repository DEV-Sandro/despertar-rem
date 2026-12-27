package com.despertarrem.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MonitorSnapshot(
    val running: Boolean = false,
    val alarmRinging: Boolean = false,
    val calibrating: Boolean = false,
    val calibrationProgress: Float = 0f,
    val db: Double = -75.0,
    val floorDb: Double = -56.0,
    val thresholdDb: Double = -46.0,
    val puffCount: Int = 0,
    val requiredPuffs: Int = 3,
    val isInPuff: Boolean = false,
    val errorText: String? = null
)

class MonitorService : Service() {

    interface Listener {
        fun onSnapshot(snapshot: MonitorSnapshot)
        fun onLog(line: String)
    }

    companion object {
        const val ACTION_START = "com.despertarrem.app.START"
        const val ACTION_STOP = "com.despertarrem.app.STOP"
        const val ACTION_CALIBRATE = "com.despertarrem.app.CALIBRATE"
        const val ACTION_TEST_ALARM = "com.despertarrem.app.TEST_ALARM"
        const val ACTION_DISMISS_RESUME = "com.despertarrem.app.DISMISS_RESUME"
        const val ACTION_FALSE_ALARM = "com.despertarrem.app.FALSE_ALARM"
        const val ACTION_UPDATE_CONFIG = "com.despertarrem.app.UPDATE_CONFIG"

        private const val CHANNEL_MONITOR = "despertar_rem_monitor"
        private const val CHANNEL_ALARM = "despertar_rem_alarm"
        private const val NOTIF_MONITOR_ID = 1001
        private const val NOTIF_ALARM_ID = 1002
        private const val NOTIF_STOPPED_ID = 1003

        private const val SAMPLE_RATE = 16000
        private const val FRAME_SAMPLES = 512 // 32ms per frame

        @Volatile var isRunning = false
            private set
        @Volatile var isAlarmRinging = false
            private set
        @Volatile var currentSnapshot = MonitorSnapshot()
            private set

        private val listeners = LinkedHashSet<Listener>()
        private val logBuffer = ArrayDeque<String>()
        private val mainHandler = Handler(Looper.getMainLooper())
        private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        fun addListener(l: Listener) {
            mainHandler.post {
                listeners.add(l)
                l.onSnapshot(currentSnapshot)
            }
        }

        fun removeListener(l: Listener) {
            mainHandler.post { listeners.remove(l) }
        }

        fun getLogs(): List<String> = synchronized(logBuffer) { logBuffer.toList() }

        fun clearLogs() {
            synchronized(logBuffer) { logBuffer.clear() }
        }

        private fun appendLog(msg: String) {
            val line = "[${timeFmt.format(Date())}] $msg"
            synchronized(logBuffer) {
                logBuffer.addFirst(line)
                while (logBuffer.size > 30) {
                    logBuffer.removeLast()
                }
            }
            mainHandler.post {
                listeners.forEach { it.onLog(line) }
            }
        }

        private fun emit(snap: MonitorSnapshot) {
            currentSnapshot = snap
            mainHandler.post {
                listeners.forEach { it.onSnapshot(snap) }
            }
        }
    }

    private lateinit var alarmController: AlarmController
    private var config = DetectorConfig()
    private var detector: PuffDetector? = null
    private var recordThread: Thread? = null
    @Volatile private var keepRecording = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        alarmController = AlarmController(this)
        config = AppPrefs.load(this)
        createChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                config = AppPrefs.load(this)
                if (!isRunning) {
                    startMonitoring()
                }
            }
            ACTION_STOP -> {
                stopAllAndFinish()
            }
            ACTION_CALIBRATE -> {
                detector?.startCalibration(SystemClock.elapsedRealtime())
                appendLog("Calibrando o ruido por 8s...")
            }
            ACTION_TEST_ALARM -> {
                config = AppPrefs.load(this)
                ensureForeground()
                triggerAlarm("Teste manual")
            }
            ACTION_DISMISS_RESUME -> {
                dismissAlarm(resumeMonitoring = true)
            }
            ACTION_FALSE_ALARM -> {
                val raised = (config.deltaDb + 2f).coerceAtMost(20f)
                config = config.copy(presetId = "custom", deltaDb = raised)
                AppPrefs.save(this, config)
                detector?.updateConfig(config)
                appendLog(String.format(Locale.US, "Alarme falso: folga subiu para +%.1f dB", raised))
                dismissAlarm(resumeMonitoring = true)
            }
            ACTION_UPDATE_CONFIG -> {
                config = AppPrefs.load(this)
                detector?.updateConfig(config)
                appendLog("Configuracoes atualizadas.")
            }
            else -> {
                if (!isRunning) {
                    config = AppPrefs.load(this)
                    startMonitoring()
                }
            }
        }
        return START_STICKY
    }

    private fun createChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val monitorCh = NotificationChannel(
            CHANNEL_MONITOR,
            getString(R.string.channel_monitor_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_monitor_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(monitorCh)

        val alarmCh = NotificationChannel(
            CHANNEL_ALARM,
            getString(R.string.channel_alarm_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.channel_alarm_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
            // Sound & vibration are driven directly by AlarmController (USAGE_ALARM)
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(alarmCh)
    }

    private fun ensureForeground() {
        val notif = buildMonitoringNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_MONITOR_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_MONITOR_ID, notif)
        }
    }

    private fun notificationAction(title: String, intent: PendingIntent): Notification.Action =
        Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notification), title, intent
        ).build()

    private fun buildMonitoringNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, MonitorService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = if (isAlarmRinging) {
            "ALARME DISPARADO — toque para desligar"
        } else {
            "Ouvindo ${config.requiredPuffs} bufadas curtas (tela bloqueada OK)"
        }

        return Notification.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Despertar REM ativo")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(notificationAction("Parar", stopPi))
            .build()
    }

    private fun startMonitoring() {
        try {
            ensureForeground()
        } catch (e: Exception) {
            // Android 14+ proibe religar o microfone em segundo plano (ex.: sistema matou o app).
            appendLog("ERRO: o Android bloqueou o microfone (${e.javaClass.simpleName}).")
            notifyMonitoringStopped()
            emit(MonitorSnapshot(running = false, errorText = "Monitoramento interrompido. Toque em Iniciar."))
            stopSelf()
            return
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_STOPPED_ID)
        acquireWakeLock()

        isRunning = true
        isAlarmRinging = false
        keepRecording = true
        // Calibra sempre ao iniciar: o ruido (ventilador, rua) muda de uma noite para outra
        detector = PuffDetector(config, SAMPLE_RATE).apply {
            startCalibration(SystemClock.elapsedRealtime())
        }

        appendLog("Monitoramento iniciado (fonte: ${audioSourceLabel(config.audioSourceMode)}).")
        startAudioLoop()
    }

    private fun notifyMonitoringStopped() {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Monitoramento interrompido")
            .setContentText("O sistema fechou o app. Toque para abrir e iniciar de novo.")
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_STOPPED_ID, notif)
    }

    private fun audioSourceLabel(mode: Int): String = when (mode) {
        1 -> "UNPROCESSED"
        2 -> "MIC"
        else -> "VOICE_RECOGNITION"
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "DespertarREM::MicWakeLock"
        ).apply {
            // 12 hours timeout covers a full night's sleep safely
            acquire(12L * 60L * 60L * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecordWithFallback(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufSize = maxOf(minBuf, FRAME_SAMPLES * 2 * 6)

        val candidates = listOf(
            config.resolveAudioSource(),
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        ).distinct()

        for (src in candidates) {
            try {
                val rec = AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec
                }
                rec.release()
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun startAudioLoop() {
        recordThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var audioRecord = createAudioRecordWithFallback()
            if (audioRecord == null) {
                appendLog("ERRO: nao foi possivel abrir o microfone.")
                mainHandler.post { stopAllAndFinish("Falha ao abrir microfone") }
                return@Thread
            }

            val frame = ShortArray(FRAME_SAMPLES)
            var lastUiPush = 0L
            var readFailures = 0

            try {
                audioRecord.startRecording()
                while (keepRecording && !Thread.currentThread().isInterrupted) {
                    val read = audioRecord?.read(frame, 0, FRAME_SAMPLES) ?: -1
                    if (read <= 0) {
                        SystemClock.sleep(50)
                        // Microfone travou (~2s sem audio): reabre em vez de seguir "surdo".
                        if (++readFailures >= 40) {
                            readFailures = 0
                            appendLog("Microfone sem resposta — reabrindo.")
                            audioRecord?.release()
                            audioRecord = createAudioRecordWithFallback()
                            audioRecord?.startRecording()
                        }
                        continue
                    }
                    readFailures = 0

                    // Do not let the alarm siren feed back into detector
                    if (isAlarmRinging) {
                        SystemClock.sleep(80)
                        continue
                    }

                    val nowMs = SystemClock.elapsedRealtime()
                    val det = detector ?: continue
                    val res = det.processFrame(frame, read, nowMs)

                    res.calibrationFinishedFloor?.let { newFloor ->
                        config = config.copy(calibratedFloorDb = newFloor.toFloat())
                        AppPrefs.save(this@MonitorService, config)
                    }

                    res.eventMessage?.let { appendLog(it) }

                    if (res.alarmTriggered) {
                        mainHandler.post { triggerAlarm("Sequencia de bufadas detectada") }
                    }

                    if (nowMs - lastUiPush >= 55L || res.eventMessage != null || res.alarmTriggered) {
                        lastUiPush = nowMs
                        emit(
                            MonitorSnapshot(
                                running = true,
                                alarmRinging = isAlarmRinging,
                                calibrating = res.calibrating,
                                calibrationProgress = res.calibrationProgress,
                                db = res.db,
                                floorDb = res.floorDb,
                                thresholdDb = res.thresholdDb,
                                puffCount = res.puffCount,
                                requiredPuffs = res.requiredPuffs,
                                isInPuff = res.isInPuff
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                appendLog("Loop de audio interrompido.")
                if (keepRecording) {
                    mainHandler.post {
                        notifyMonitoringStopped()
                        stopAllAndFinish("Microfone interrompido. Toque em Iniciar.")
                    }
                }
            } finally {
                try {
                    audioRecord?.stop()
                } catch (_: Exception) {
                }
                try {
                    audioRecord?.release()
                } catch (_: Exception) {
                }
            }
        }, "DespertarREM-Audio").apply { start() }
    }

    private fun triggerAlarm(reason: String) {
        if (isAlarmRinging) return
        isAlarmRinging = true
        appendLog("DISPARO: $reason")

        alarmController.start(
            fadeIn = config.fadeIn,
            maxAlarmVolume = config.maxAlarmVolume,
            useSystemAlarm = config.useSystemAlarm
        )

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_MONITOR_ID, buildMonitoringNotification())

        val alarmIntent = Intent(this, AlarmActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val fullScreenPi = PendingIntent.getActivity(
            this, 10, alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissPi = PendingIntent.getService(
            this, 11,
            Intent(this, MonitorService::class.java).apply { action = ACTION_DISMISS_RESUME },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 12,
            Intent(this, MonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val alarmNotif = Notification.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("ACORDE! — Despertar REM")
            .setContentText(reason)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .addAction(notificationAction("Desligar (vigiar)", dismissPi))
            .addAction(notificationAction("Parar tudo", stopPi))
            .build()

        nm.notify(NOTIF_ALARM_ID, alarmNotif)

        // Try direct launch as well (works immediately when screen is awake or allowed)
        try {
            startActivity(alarmIntent)
        } catch (_: Exception) {
        }

        emit(currentSnapshot.copy(alarmRinging = true))
    }

    private fun dismissAlarm(resumeMonitoring: Boolean) {
        alarmController.stop()
        isAlarmRinging = false

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ALARM_ID)

        if (resumeMonitoring && isRunning) {
            detector?.setCooldown(SystemClock.elapsedRealtime(), 2200L)
            nm.notify(NOTIF_MONITOR_ID, buildMonitoringNotification())
            appendLog("Alarme desligado — monitoramento continua ativo.")
            emit(currentSnapshot.copy(alarmRinging = false, puffCount = 0))
        } else {
            stopAllAndFinish()
        }
    }

    private fun stopAllAndFinish(errorText: String? = null) {
        keepRecording = false
        alarmController.stop()
        isAlarmRinging = false
        isRunning = false

        recordThread?.interrupt()
        try {
            recordThread?.join(250)
        } catch (_: InterruptedException) {
        }
        recordThread = null

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ALARM_ID)

        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        appendLog("Monitoramento encerrado.")
        emit(
            MonitorSnapshot(
                running = false,
                alarmRinging = false,
                requiredPuffs = config.requiredPuffs,
                errorText = errorText
            )
        )
        stopSelf()
    }

    override fun onDestroy() {
        keepRecording = false
        alarmController.stop()
        releaseWakeLock()
        isRunning = false
        isAlarmRinging = false
        super.onDestroy()
    }
}

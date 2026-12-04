package com.bhavyanamam.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class KrishnaListenerService : Service(), TextToSpeech.OnInitListener, RecognitionListener {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        private const val CHANNEL_ID = "bhavya_namam_channel"
        private const val NOTIFICATION_ID = 108
        private const val SAMPLE_RATE = 16000.0f
        private const val MODEL_ASSET_DIR = "model-en-in"
        // Restricted grammar: only listens for Krishna variations, ignores all other speech
        private const val KRISHNA_GRAMMAR = "[\"krishna\", \"krishana\", \"krishn\", \"krsna\", \"[unk]\"]"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null

    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    @Volatile
    private var isResponding = false
    @Volatile
    private var lastTriggerTimeMs = 0L

    override fun onCreate() {
        super.onCreate()
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        ChantRepository.init(this)
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopListeningAndSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundWithNotification("Starting offline listener...")
                initOfflineEngineAndListen()
            }
        }
        return START_STICKY
    }

    private fun startForegroundWithNotification(subtitle: String? = null) {
        val stats = ChantRepository.stats.value
        val notification = buildNotification(stats.todayCount, stats.allTimeCount, subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun initOfflineEngineAndListen() {
        if (speechService != null) return

        ChantRepository.updateStatus(true, "Preparing offline voice engine...")

        serviceScope.launch {
            try {
                val modelDir = ensureModelUnpacked()
                val loadedModel = Model(modelDir.absolutePath)
                val loadedRecognizer = Recognizer(loadedModel, SAMPLE_RATE, KRISHNA_GRAMMAR)
                val service = SpeechService(loadedRecognizer, SAMPLE_RATE)

                model = loadedModel
                recognizer = loadedRecognizer
                speechService = service

                service.startListening(this@KrishnaListenerService)

                ChantRepository.updateStatus(
                    true,
                    "Listening for \"Krishna\" • You can lock your screen"
                )
                updateNotification()
            } catch (e: Exception) {
                Log.e("BhavyaNamam", "Failed to start Vosk engine", e)
                ChantRepository.updateStatus(false, "Error: ${e.message}")
                stopListeningAndSelf()
            }
        }
    }

    private fun ensureModelUnpacked(): File {
        val targetDir = File(filesDir, MODEL_ASSET_DIR)
        val readyMarker = File(targetDir, ".ready_v2")
        if (readyMarker.exists()) {
            return targetDir
        }

        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        copyAssetFolder(MODEL_ASSET_DIR, targetDir)
        readyMarker.createNewFile()
        return targetDir
    }

    private fun copyAssetFolder(assetPath: String, destDir: File) {
        val entries = assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            // It's a file
            destDir.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            destDir.mkdirs()
            for (entry in entries) {
                copyAssetFolder("$assetPath/$entry", File(destDir, entry))
            }
        }
    }

    override fun onPartialResult(hypothesis: String?) {
        checkHypothesis(hypothesis, "partial")
    }

    override fun onResult(hypothesis: String?) {
        checkHypothesis(hypothesis, "text")
    }

    override fun onFinalResult(hypothesis: String?) {
        checkHypothesis(hypothesis, "text")
    }

    override fun onError(exception: Exception?) {
        Log.e("BhavyaNamam", "Vosk recognition error", exception)
    }

    override fun onTimeout() {}

    private fun checkHypothesis(jsonStr: String?, key: String) {
        if (isResponding || jsonStr.isNullOrBlank()) return

        val now = System.currentTimeMillis()
        if (now - lastTriggerTimeMs < 1800L) return

        val text = try {
            JSONObject(jsonStr).optString(key, "").lowercase(Locale.ROOT)
        } catch (_: Exception) {
            ""
        }

        if (text.contains("krishna") || text.contains("krishana") || text.contains("krishn") || text.contains("krsna")) {
            lastTriggerTimeMs = now
            onKrishnaDetected()
        }
    }

    private fun onKrishnaDetected() {
        if (isResponding) return
        isResponding = true

        // Pause microphone immediately to prevent hearing our own "Hare Krishna" response
        speechService?.setPause(true)

        val updated = ChantRepository.increment(this)
        updateNotification(updated.todayCount, updated.allTimeCount)

        mainHandler.post {
            playHareKrishnaResponse()
        }
    }

    private fun playHareKrishnaResponse() {
        val resId = resources.getIdentifier("hare_krishna", "raw", packageName)
        if (resId != 0) {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer.create(this, resId)?.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setOnCompletionListener {
                    resumeListeningWithCooldown()
                }
                start()
            }
        } else if (isTtsReady) {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) = resumeListeningWithCooldown()
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = resumeListeningWithCooldown()
            })
            tts?.speak("Hare Krishna", TextToSpeech.QUEUE_FLUSH, null, "HARE_KRISHNA_UTTERANCE")
        } else {
            resumeListeningWithCooldown()
        }
    }

    private fun resumeListeningWithCooldown() {
        mainHandler.postDelayed({
            try {
                recognizer?.reset()
                speechService?.setPause(false)
            } catch (e: Exception) {
                Log.e("BhavyaNamam", "Error resuming listener", e)
            }
            isResponding = false
        }, 700L)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            tts?.setSpeechRate(0.92f)
            isTtsReady = true
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bhavya Namam Background Listener",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps offline Krishna detection active all day"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun updateNotification(
        today: Long = ChantRepository.stats.value.todayCount,
        allTime: Long = ChantRepository.stats.value.allTimeCount
    ) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(today, allTime, null))
    }

    private fun buildNotification(today: Long, allTime: Long, overrideText: String?): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, KrishnaListenerService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        val content = overrideText ?: "Today: %,d  |  ∞ Total: %,d".format(today, allTime)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Bhavya Namam • Listening for \"Krishna\"")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun stopListeningAndSelf() {
        ChantRepository.updateStatus(false, "Paused • Tap below to start")
        try {
            speechService?.stop()
            speechService?.shutdown()
        } catch (_: Exception) {}
        speechService = null
        try {
            recognizer?.close()
            model?.close()
        } catch (_: Exception) {}
        recognizer = null
        model = null

        mediaPlayer?.release()
        mediaPlayer = null
        tts?.shutdown()
        serviceScope.cancel()

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopListeningAndSelf()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

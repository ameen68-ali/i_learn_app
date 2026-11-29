package com.ilearn.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ilearn.app.ILearnApp
import com.ilearn.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps offline yt-dlp downloads, FFmpeg muxing, and batch AI translations alive as a foreground
 * dataSync service whenever background work is running in [CourseRepository].
 */
class DownloadAndTranslationService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastNotifyAtMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = (application as? ILearnApp)?.repository
        if (intent?.action == ACTION_CANCEL_ALL) {
            repo?.cancelAllBackgroundTasks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val initial = buildNotification(
            title = "جاري تجهيز المهام في الخلفية…",
            text = "متابعة التحميل أو الترجمة",
            progressPercent = -1
        )
        startInForegroundCompat(initial)

        if (repo == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (observerJob == null) {
            observerJob = serviceScope.launch {
                combine(
                    repo.lessonDownloads,
                    repo.courseDownloads,
                    repo.translatingLessons
                ) { lessons, courses, translations ->
                    Triple(lessons, courses, translations)
                }.collect { (lessons, courses, translations) ->
                    val totalActive = lessons.size + courses.size + translations.size
                    if (totalActive == 0) {
                        ServiceCompat.stopForeground(
                            this@DownloadAndTranslationService,
                            ServiceCompat.STOP_FOREGROUND_REMOVE
                        )
                        stopSelf()
                        return@collect
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastNotifyAtMs < 400L && lastNotifyAtMs != 0L) return@collect
                    lastNotifyAtMs = now

                    val featured = courses.values.firstOrNull()
                        ?: lessons.values.firstOrNull()
                        ?: translations.values.firstOrNull()
                    val title = if (totalActive > 1) {
                        "جاري تنفيذ $totalActive مهام (تحميل / ترجمة)"
                    } else if (translations.isNotEmpty() && lessons.isEmpty() && courses.isEmpty()) {
                        "ترجمة الدرس بالذكاء الاصطناعي"
                    } else {
                        "تحميل وتجهيز الدرس أوفلاين"
                    }
                    val stageText = featured?.stage?.takeIf { it.isNotBlank() } ?: "جاري العمل…"
                    val progressPct = featured?.progress?.let { p ->
                        if (p > 0f) (p * 100).toInt().coerceIn(0, 100) else -1
                    } ?: -1

                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.notify(NOTIFICATION_ID, buildNotification(title, stageText, progressPct))
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun startInForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "التحميلات والترجمة",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "تحديثات تحميل الدروس أوفلاين والترجمة بالذكاء الاصطناعي"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String, progressPercent: Int): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, DownloadAndTranslationService::class.java).apply { action = ACTION_CANCEL_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إلغاء الكل", cancelIntent)
            .apply {
                if (progressPercent in 0..100) {
                    setProgress(100, progressPercent, false)
                } else {
                    setProgress(0, 0, true)
                }
            }
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ilearn_background_work"
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_START = "com.ilearn.app.service.ACTION_START"
        private const val ACTION_CANCEL_ALL = "com.ilearn.app.service.ACTION_CANCEL_ALL"

        fun ensureRunning(context: Context) {
            val appContext = context.applicationContext
            if (appContext !is ILearnApp) return
            runCatching {
                val intent = Intent(appContext, DownloadAndTranslationService::class.java).apply {
                    action = ACTION_START
                }
                ContextCompat.startForegroundService(appContext, intent)
            }
        }
    }
}

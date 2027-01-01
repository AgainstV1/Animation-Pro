package com.animationpro.core.enginebridge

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
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Android ForegroundService (`foregroundServiceType="dataSync"`) keeping the embedded
 * Blender 5.3.1 in-app MCP server and active MP4 render jobs alive when the user switches
 * to an external MCP client app on the tablet.
 */
class McpForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_MCP -> {
                isRunning = false
                onStopRequested?.invoke()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_UPDATE_STATUS -> {
                val statusText = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: DEFAULT_STATUS_TEXT
                val progress = intent.getIntExtra(EXTRA_PROGRESS, -1)
                val notification = buildNotification(statusText, progress)
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, notification)
                return START_STICKY
            }

            else -> {
                val host = intent?.getStringExtra(EXTRA_HOST) ?: "127.0.0.1"
                val port = intent?.getIntExtra(EXTRA_PORT, 9876) ?: 9876
                val lanEnabled = intent?.getBooleanExtra(EXTRA_LAN_ENABLED, false) ?: false
                val modeLabel = if (lanEnabled) "LAN" else "Loopback"
                val text = "MCP server active ($modeLabel) on $host:$port"
                isRunning = true
                acquireWakeLock()
                val notification = buildNotification(text, -1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The task was swiped away from recents: stay in the foreground so the process,
        // the Blender runtime and the MCP server keep running in RAM.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLock()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Animation Pro MCP Server",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps the in-app Blender MCP server and MP4 render jobs running."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String, progress: Int): Notification {
        val stopIntent = Intent(this, McpForegroundService::class.java).apply {
            action = ACTION_STOP_MCP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Animation Pro MCP")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop",
                stopPendingIntent,
            )

        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        }
        return builder.build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        // WAKE_LOCK is declared in the manifest; guard anyway so a missing permission can
        // never take the app down from onStartCommand.
        runCatching {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure { Log.w(TAG, "Wake lock unavailable: ${it.message}") }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "AnimationProMcpService"
        const val CHANNEL_ID = "animation_pro_mcp_service"
        const val NOTIFICATION_ID = 9876
        const val ACTION_START_MCP = "com.animationpro.action.START_MCP"
        const val ACTION_STOP_MCP = "com.animationpro.action.STOP_MCP"
        const val ACTION_UPDATE_STATUS = "com.animationpro.action.UPDATE_MCP_STATUS"

        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_LAN_ENABLED = "extra_lan_enabled"
        const val EXTRA_STATUS_TEXT = "extra_status_text"
        const val EXTRA_PROGRESS = "extra_progress"

        private const val DEFAULT_STATUS_TEXT = "MCP server active"
        private const val WAKE_LOCK_TAG = "AnimationPro:McpForegroundService"

        @Volatile
        var onStopRequested: (() -> Unit)? = null

        /** True while the keep-alive foreground service is running. */
        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, host: String, port: Int, lanEnabled: Boolean) {
            val intent = Intent(context, McpForegroundService::class.java).apply {
                action = ACTION_START_MCP
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_LAN_ENABLED, lanEnabled)
            }
            context.startForegroundService(intent)
        }

        fun updateStatus(context: Context, text: String, progress: Int = -1) {
            val intent = Intent(context, McpForegroundService::class.java).apply {
                action = ACTION_UPDATE_STATUS
                putExtra(EXTRA_STATUS_TEXT, text)
                putExtra(EXTRA_PROGRESS, progress)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, McpForegroundService::class.java).apply {
                action = ACTION_STOP_MCP
            }
            context.startService(intent)
        }
    }
}

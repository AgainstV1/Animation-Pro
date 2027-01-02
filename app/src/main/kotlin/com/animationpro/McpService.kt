package com.animationpro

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

/** Foreground service that owns the headless MCP server (keeps it alive in the background). */
class McpService : Service() {

    private var engine: McpEngine? = null
    private var relay: RelayClient? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Animation Pro MCP", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (engine == null) {
            val e = McpEngine(applicationContext)
            try {
                e.start()
                engine = e
                running = true
            } catch (_: Exception) {
                engine = null
                running = false
            }
        }
        if (relay == null && engine != null) {
            val r = RelayClient(Prefs.deviceId(applicationContext), Prefs.RELAY_BASE, { req ->
                engine!!.handleRequest(req)
            }, { ok -> relayConnected = ok })
            r.start()
            relay = r
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        acquireWakeLock()
        return START_STICKY
    }

    override fun onDestroy() {
        relay?.stop()
        relay = null
        engine?.stop()
        engine = null
        running = false
        releaseWakeLock()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, McpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Animation Pro MCP")
            .setContentText("Scene server on 127.0.0.1:${Prefs.port(this)}")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AnimationPro:mcp").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    companion object {
        const val ACTION_STOP = "com.animationpro.action.STOP_MCP"
        const val CHANNEL_ID = "animation_pro_mcp"
        const val NOTIF_ID = 9876

        @Volatile
        var running: Boolean = false

        @Volatile
        var relayConnected: Boolean = false

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, McpService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, McpService::class.java).setAction(ACTION_STOP))
        }
    }
}

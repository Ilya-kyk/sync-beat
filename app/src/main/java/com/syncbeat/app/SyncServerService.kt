package com.syncbeat.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class SyncServerService : Service() {
    companion object {
        const val ACTION_START = "com.syncbeat.app.action.START_SERVER"
        const val ACTION_STOP = "com.syncbeat.app.action.STOP_SERVER"
        private const val CHANNEL_ID = "syncbeat_server"
        private const val NOTIFICATION_ID = 4102

        @Volatile var runningServer: EmbeddedSyncServer? = null
            private set
        @Volatile var ipAddress: String = ""
            private set
        @Volatile var lastError: String = ""
            private set
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                createChannel()
                startForeground(NOTIFICATION_ID, notification())
                if (runningServer == null) {
                    lastError = ""
                    try {
                        val server = EmbeddedSyncServer()
                        server.startServer()
                        runningServer = server
                        ipAddress = server.wifiIpv4Address().orEmpty()
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
                    } catch (e: Exception) {
                        lastError = e.message ?: "Не удалось запустить локальный сервер"
                        stopServer()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return START_NOT_STICKY
                    }
                }
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_syncbeat)
            .setContentTitle("SyncBeat — сервер команды")
            .setContentText(if (ipAddress.isBlank()) "Локальный сервер работает" else "Адрес: $ipAddress:8080")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "SyncBeat — сервер", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Показывает, что телефон лидера раздаёт метроном и песни" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopServer() {
        try { runningServer?.stopServer() } catch (_: Exception) {}
        runningServer = null
        ipAddress = ""
    }

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }
}

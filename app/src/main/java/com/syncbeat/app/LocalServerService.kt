package com.syncbeat.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import java.net.NetworkInterface

class LocalServerService : Service() {
    private var cpuLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    companion object {
        const val ACTION_START = "com.syncbeat.app.LOCAL_SERVER_START"
        const val ACTION_STOP = "com.syncbeat.app.LOCAL_SERVER_STOP"
        const val CHANNEL_ID = "sync_beat_local_server"
        @Volatile var running: Boolean = false
            private set
        @Volatile var server: LocalSyncServer? = null
            private set
        fun localIpv4(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { when (it.name.lowercase()) { "wlan0" -> 0; "ap0" -> 1; "eth0" -> 2; else -> 3 } }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
        } catch (_: Exception) { null }
    }

    override fun onCreate() { super.onCreate(); createChannel() }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopServer()
            else -> startServer()
        }
        return START_NOT_STICKY
    }
    private fun startServer() {
        if (server != null) return
        startForeground(41, notification("Запуск локального сервера…"))
        try {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SYNCBEAT:LocalServer").also { it.acquire() }
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SYNCBEAT:WiFiServer").also { it.acquire() }
            val s = LocalSyncServer()
            s.start()
            server = s
            running = true
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(41, notification("Сервер работает · порт 8080"))
        } catch (e: Exception) {
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
    private fun stopServer() {
        try { server?.stop(1000) } catch (_: Exception) {}
        server = null; running = false
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "SYNC BEAT local server", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }
    private fun notification(text: String): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_upload_done)
        .setContentTitle("SYNC BEAT · Локальный сервер")
        .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).build()
    private fun releaseLocks() {
        try { if (cpuLock?.isHeld == true) cpuLock?.release() } catch (_: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        cpuLock = null; wifiLock = null
    }
    override fun onDestroy() { try { server?.stop(500) } catch (_: Exception) {}; server = null; running = false; releaseLocks(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}

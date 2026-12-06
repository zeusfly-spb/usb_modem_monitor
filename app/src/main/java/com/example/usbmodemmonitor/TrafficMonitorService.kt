package com.example.usbmodemmonitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class TrafficMonitorService : Service() {

    companion object {
        private const val CHANNEL_ID = "usb_monitor_channel"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "USBMonitor"
        private const val USB_STATE = "android.hardware.usb.action.USB_STATE"
        private const val IFACE = "rndis0"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitoringJob: Job? = null

    @Volatile private var usbConnected = false
    @Volatile private var usbConfigured = false
    @Volatile private var usbRndis = false
    @Volatile private var rndisActive = false

    private var receiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            usbConnected = intent.getBooleanExtra("connected", false)
            usbConfigured = intent.getBooleanExtra("configured", false)
            usbRndis = intent.getBooleanExtra("rndis", false)
            rndisActive = usbConnected && usbConfigured && usbRndis

            Log.i(
                TAG,
                "USB: connected=$usbConnected, configured=$usbConfigured, " +
                    "rndis=$usbRndis, active=$rndisActive"
            )

            if (!rndisActive) {
                publishIdle()
                updateNotification(idleNotificationText())
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerUsbReceiver()
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter(USB_STATE)
        val stickyIntent = if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(usbReceiver, filter)
        }

        receiverRegistered = true
        stickyIntent?.let { usbReceiver.onReceive(this, it) }
        Log.i(TAG, "USB_STATE receiver registered")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, createNotification(idleNotificationText()))

        if (monitoringJob?.isActive != true) {
            startMonitoring()
        }

        return START_STICKY
    }

    private fun startMonitoring() {
        monitoringJob = serviceScope.launch {
            var sessionStarted = false
            var startRx = 0L
            var startTx = 0L
            var previousRx = 0L
            var previousTx = 0L
            var startTime = 0L
            var previousTime = 0L

            while (isActive) {
                delay(1000)

                if (!rndisActive || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    sessionStarted = false
                    publishIdle()
                    updateNotification(idleNotificationText())
                    continue
                }

                val currentRx = TrafficStats.getRxBytes(IFACE)
                val currentTx = TrafficStats.getTxBytes(IFACE)

                if (currentRx < 0 || currentTx < 0) {
                    sessionStarted = false
                    publishIdle()
                    updateNotification(idleNotificationText())
                    continue
                }

                val currentTime = SystemClock.elapsedRealtime()

                if (!sessionStarted) {
                    startRx = currentRx
                    startTx = currentTx
                    previousRx = currentRx
                    previousTx = currentTx
                    startTime = currentTime
                    previousTime = currentTime
                    sessionStarted = true

                    val stats = usbBaseStats().copy(active = true)
                    MonitorRepository.update(stats)
                    updateNotification(notificationText(stats))
                    continue
                }

                val deltaTime = (currentTime - previousTime).coerceAtLeast(1L)

                // С точки зрения ПК: Rx модема = upload, Tx = download
                val uploadedBytes = (currentRx - startRx).coerceAtLeast(0L)
                val downloadedBytes = (currentTx - startTx).coerceAtLeast(0L)

                val uploadMbps = if (currentRx >= previousRx) {
                    (currentRx - previousRx) * 8.0 / deltaTime / 1000.0
                } else {
                    0.0
                }

                val downloadMbps = if (currentTx >= previousTx) {
                    (currentTx - previousTx) * 8.0 / deltaTime / 1000.0
                } else {
                    0.0
                }

                val stats = usbBaseStats().copy(
                    active = true,
                    downloadMbps = downloadMbps,
                    uploadMbps = uploadMbps,
                    downloadedBytes = downloadedBytes,
                    uploadedBytes = uploadedBytes,
                    elapsedSeconds = (currentTime - startTime) / 1000L
                )

                MonitorRepository.update(stats)
                updateNotification(notificationText(stats))

                previousRx = currentRx
                previousTx = currentTx
                previousTime = currentTime
            }
        }
    }

    private fun usbBaseStats(): MonitorStats = MonitorStats(
        connected = usbConnected,
        configured = usbConfigured,
        rndis = usbRndis
    )

    private fun publishIdle() {
        MonitorRepository.update(usbBaseStats())
    }

    private fun idleNotificationText(): String = when {
        !usbConnected -> "USB отключён"
        !usbConfigured -> "USB: настройка..."
        usbRndis && Build.VERSION.SDK_INT < Build.VERSION_CODES.S ->
            "RNDIS активен (нужен Android 12+)"
        usbRndis -> "RNDIS активен, ожидание трафика"
        else -> "USB подключён, модем не обнаружен"
    }

    private fun notificationText(stats: MonitorStats): String {
        if (!stats.active) return idleNotificationText()
        return "↓ ${formatMbps(stats.downloadMbps)}  ↑ ${formatMbps(stats.uploadMbps)}"
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "USB Modem Monitor",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun createNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("USB Modem Monitor")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, createNotification(text))
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(usbReceiver)
            receiverRegistered = false
        }
        serviceScope.cancel()
        MonitorRepository.update(MonitorStats())
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

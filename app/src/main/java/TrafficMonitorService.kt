
package com.example.usbmodemmonitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MonitorStats(
    val active: Boolean = false,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val elapsedSeconds: Long = 0L
)

object MonitorRepository {

    private val _stats = MutableStateFlow(MonitorStats())

    val stats: StateFlow<MonitorStats> = _stats.asStateFlow()

    fun update(value: MonitorStats) {
        _stats.value = value
    }
}

class TrafficMonitorService : Service() {

    companion object {
        private const val CHANNEL_ID = "usb_monitor_channel"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "USBMonitor"
        private const val USB_STATE =
            "android.hardware.usb.action.USB_STATE"
    }

    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO
    )

    private var monitoringJob: kotlinx.coroutines.Job? = null

    @Volatile
    private var rndisActive = false

    private var receiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val connected = intent.getBooleanExtra("connected", false)
            val configured = intent.getBooleanExtra("configured", false)
            val rndis = intent.getBooleanExtra("rndis", false)

            rndisActive = connected && configured && rndis
            android.util.Log.i(
                TAG,
                "Service USB receiver: connected=$connected, " +
                        "configured=$configured, rndis=$rndis, " +
                        "active=$rndisActive"
            )

            if (!rndisActive) {
                MonitorRepository.update(MonitorStats())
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
            registerReceiver(
                usbReceiver,
                filter,
                Context.RECEIVER_EXPORTED
            )
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(usbReceiver, filter)
        }

        receiverRegistered = true

        stickyIntent?.let {
            usbReceiver.onReceive(this, it)
        }

        android.util.Log.i(TAG, "Service USB receiver registered")
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        startForeground(
            NOTIFICATION_ID,
            createNotification("Ожидание USB-модема")
        )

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

                if (!rndisActive ||
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                ) {
                    sessionStarted = false
                    MonitorRepository.update(MonitorStats())
                    continue
                }

                val currentRx = TrafficStats.getRxBytes("rndis0")
                val currentTx = TrafficStats.getTxBytes("rndis0")

                if (currentRx < 0 || currentTx < 0) {
                    sessionStarted = false
                    MonitorRepository.update(MonitorStats())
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

                    MonitorRepository.update(
                        MonitorStats(active = true)
                    )

                    continue
                }

                val deltaTime =
                    (currentTime - previousTime).coerceAtLeast(1L)

                val uploadedBytes =
                    (currentRx - startRx).coerceAtLeast(0L)

                val downloadedBytes =
                    (currentTx - startTx).coerceAtLeast(0L)

                val uploadMbps =
                    if (currentRx >= previousRx) {
                        (currentRx - previousRx) * 8.0 /
                                deltaTime / 1000.0
                    } else {
                        0.0
                    }

                val downloadMbps =
                    if (currentTx >= previousTx) {
                        (currentTx - previousTx) * 8.0 /
                                deltaTime / 1000.0
                    } else {
                        0.0
                    }

                val elapsedSeconds =
                    (currentTime - startTime) / 1000L

                MonitorRepository.update(
                    MonitorStats(
                        active = true,
                        downloadMbps = downloadMbps,
                        uploadMbps = uploadMbps,
                        downloadedBytes = downloadedBytes,
                        uploadedBytes = uploadedBytes,
                        elapsedSeconds = elapsedSeconds
                    )
                )

                previousRx = currentRx
                previousTx = currentTx
                previousTime = currentTime
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "USB Modem Monitor",
                NotificationManager.IMPORTANCE_LOW
            )

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("USB Modem Monitor")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(usbReceiver)
            receiverRegistered = false
        }

        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

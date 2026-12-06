
package com.example.usbmodemmonitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.usbmodemmonitor.ui.theme.USBModemMonitorTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "USBMonitor"
        private const val USB_STATE =
            "android.hardware.usb.action.USB_STATE"
    }

    private var usbConnected by mutableStateOf(false)
    private var usbConfigured by mutableStateOf(false)
    private var rndisActive by mutableStateOf(false)

    private var receiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            usbConnected = intent.getBooleanExtra("connected", false)
            usbConfigured = intent.getBooleanExtra("configured", false)
            rndisActive = intent.getBooleanExtra("rndis", false)
            if (rndisActive) {
                val serviceIntent = Intent(
                    this@MainActivity,
                    TrafficMonitorService::class.java
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            } else {
                stopService(
                    Intent(
                        this@MainActivity,
                        TrafficMonitorService::class.java
                    )
                )
            }

            Log.i(
                TAG,
                "USB: connected=$usbConnected, " +
                        "configured=$usbConfigured, rndis=$rndisActive"
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        registerUsbReceiver()

        setContent {
            USBModemMonitorTheme {
                MonitorScreen(
                    connected = usbConnected,
                    configured = usbConfigured,
                    rndis = rndisActive
                )
            }
        }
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

        Log.i(TAG, "USB_STATE receiver registered")

        stickyIntent?.let {
            usbReceiver.onReceive(this, it)
        } ?: Log.i(TAG, "No sticky USB_STATE broadcast")
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(usbReceiver)
            receiverRegistered = false
        }

        super.onDestroy()
    }
}

@Composable
fun MonitorScreen(
    connected: Boolean,
    configured: Boolean,
    rndis: Boolean
) {
    var downloadMbps by remember { mutableStateOf(0.0) }
    var uploadMbps by remember { mutableStateOf(0.0) }

    var downloadedBytes by remember { mutableStateOf(0L) }
    var uploadedBytes by remember { mutableStateOf(0L) }

    var elapsedSeconds by remember { mutableStateOf(0L) }

    // Мониторинг USB RNDIS
    LaunchedEffect(rndis) {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !rndis) {
            downloadMbps = 0.0
            uploadMbps = 0.0
            downloadedBytes = 0L
            uploadedBytes = 0L
            elapsedSeconds = 0L

            return@LaunchedEffect
        }

        // Начальные системные счётчики
        val startRx = TrafficStats.getRxBytes("rndis0")
        val startTx = TrafficStats.getTxBytes("rndis0")

        if (startRx < 0 || startTx < 0) {
            return@LaunchedEffect
        }

        var previousRx = startRx
        var previousTx = startTx

        val startTime = SystemClock.elapsedRealtime()
        var previousTime = startTime

        while (true) {
            delay(1000)

            val currentRx = TrafficStats.getRxBytes("rndis0")
            val currentTx = TrafficStats.getTxBytes("rndis0")
            val currentTime = SystemClock.elapsedRealtime()

            if (currentRx < 0 || currentTx < 0) {
                continue
            }

            val deltaTime =
                (currentTime - previousTime).coerceAtLeast(1L)

            // RX телефона — Upload компьютера
            uploadedBytes =
                (currentRx - startRx).coerceAtLeast(0L)

            // TX телефона — Download компьютера
            downloadedBytes =
                (currentTx - startTx).coerceAtLeast(0L)

            uploadMbps = if (currentRx >= previousRx) {
                (currentRx - previousRx) * 8.0 /
                        deltaTime / 1000.0
            } else {
                0.0
            }

            downloadMbps = if (currentTx >= previousTx) {
                (currentTx - previousTx) * 8.0 /
                        deltaTime / 1000.0
            } else {
                0.0
            }

            elapsedSeconds =
                (currentTime - startTime) / 1000L

            previousRx = currentRx
            previousTx = currentTx
            previousTime = currentTime
        }
    }

    // Состояние USB
    val status = when {
        !connected -> "USB отключён"
        !configured -> "USB подключён, настройка..."
        rndis -> "USB RNDIS активен"
        else -> "USB подключён, модем не обнаружен"
    }

    // Форматирование скорости Download
    val downloadSpeedText = if (downloadMbps < 1.0) {
        "%.2f Кбит/с".format(downloadMbps * 1000.0)
    } else {
        "%.2f Мбит/с".format(downloadMbps)
    }

    // Форматирование скорости Upload
    val uploadSpeedText = if (uploadMbps < 1.0) {
        "%.2f Кбит/с".format(uploadMbps * 1000.0)
    } else {
        "%.2f Мбит/с".format(uploadMbps)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize()
    ) { innerPadding ->

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(12.dp),
            contentAlignment = Alignment.TopCenter
        ) {

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant
                ),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {

                    // Заголовок
                    Text(
                        text = "USB Modem Monitor",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    HorizontalDivider()

                    // Время сессии
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Время сессии",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "%02d:%02d:%02d".format(
                                elapsedSeconds / 3600,
                                (elapsedSeconds % 3600) / 60,
                                elapsedSeconds % 60
                            ),
                            style = MaterialTheme.typography.headlineMedium
                        )
                    }

                    HorizontalDivider()

                    // Скорость Download / Upload
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp)
                    ) {

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Download",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = downloadSpeedText,
                                style = MaterialTheme.typography.titleLarge
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Upload",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = uploadSpeedText,
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                    }

                    HorizontalDivider()

                    // Объём трафика
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {

                        Column {
                            Text(
                                text = "Получено",
                                style = MaterialTheme.typography.titleSmall
                            )

                            Text(
                                text = "%.2f МБ".format(
                                    downloadedBytes / (1024.0 * 1024.0)
                                )
                            )
                        }

                        Column {
                            Text(
                                text = "Отправлено",
                                style = MaterialTheme.typography.titleSmall
                            )

                            Text(
                                text = "%.2f МБ".format(
                                    uploadedBytes / (1024.0 * 1024.0)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

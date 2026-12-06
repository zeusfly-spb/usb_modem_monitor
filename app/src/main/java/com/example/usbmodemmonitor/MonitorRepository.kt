package com.example.usbmodemmonitor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SpeedPoint(
    val downloadMbps: Double,
    val uploadMbps: Double,
)

data class MonitorStats(
    val connected: Boolean = false,
    val configured: Boolean = false,
    val rndis: Boolean = false,
    val active: Boolean = false,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val maxDownloadMbps: Double = 0.0,
    val maxUploadMbps: Double = 0.0,
    val speedHistory: List<SpeedPoint> = emptyList(),
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val elapsedSeconds: Long = 0L,
) {
    val rndisActive: Boolean
        get() = connected && configured && rndis

    val statusText: String
        get() = when {
            !connected -> "USB отключён"
            !configured -> "USB подключён, настройка..."
            rndis -> "USB RNDIS активен"
            else -> "USB подключён, модем не обнаружен"
        }
}

object MonitorRepository {

    private val _stats = MutableStateFlow(MonitorStats())

    val stats: StateFlow<MonitorStats> = _stats.asStateFlow()

    fun update(value: MonitorStats) {
        _stats.value = value
    }
}

fun formatMbps(mbps: Double): String =
    if (mbps < 1.0) {
        "%.2f кбит/с".format(mbps * 1000.0)
    } else {
        "%.2f Мбит/с".format(mbps)
    }

fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb < 1024.0) {
        "%.2f МБ".format(mb)
    } else {
        "%.2f ГБ".format(mb / 1024.0)
    }
}

fun formatSessionTime(elapsedSeconds: Long): String =
    "%02d:%02d:%02d".format(
        elapsedSeconds / 3600,
        (elapsedSeconds % 3600) / 60,
        elapsedSeconds % 60,
    )

package com.example.usbmodemmonitor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MonitorStats(
    val connected: Boolean = false,
    val configured: Boolean = false,
    val rndis: Boolean = false,
    val active: Boolean = false,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val elapsedSeconds: Long = 0L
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
        "%.2f Кбит/с".format(mbps * 1000.0)
    } else {
        "%.2f Мбит/с".format(mbps)
    }

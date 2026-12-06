package com.example.usbmodemmonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun rndisActive_requiresAllUsbFlags() {
        assertFalse(MonitorStats(connected = true).rndisActive)
        assertFalse(
            MonitorStats(connected = true, configured = true).rndisActive
        )
        assertTrue(
            MonitorStats(
                connected = true,
                configured = true,
                rndis = true
            ).rndisActive
        )
    }

    @Test
    fun statusText_reflectsUsbState() {
        assertEquals("USB отключён", MonitorStats().statusText)
        assertEquals(
            "USB подключён, настройка...",
            MonitorStats(connected = true).statusText
        )
        assertEquals(
            "USB подключён, модем не обнаружен",
            MonitorStats(connected = true, configured = true).statusText
        )
        assertEquals(
            "USB RNDIS активен",
            MonitorStats(
                connected = true,
                configured = true,
                rndis = true
            ).statusText
        )
    }

    @Test
    fun formatMbps_switchesUnits() {
        assertEquals("%.2f Кбит/с".format(500.0), formatMbps(0.5))
        assertEquals("%.2f Мбит/с".format(1.5), formatMbps(1.5))
    }
}

package com.bmshud.app.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashRecorderTest {
    @Test
    fun `crash record keeps exception chain and app stack`() {
        val cause = ClassNotFoundException("missing map class")
        cause.stackTrace = arrayOf(
            StackTraceElement("com.tencent.map.MapView", "create", "MapView.java", 42),
            StackTraceElement("com.bmshud.app.ui.components.TrackPlotKt", "TrackPlot", "TrackPlot.kt", 66),
        )
        val failure = NoClassDefFoundError("com/tencent/map/Missing").apply {
            initCause(cause)
            stackTrace = arrayOf(
                StackTraceElement("com.bmshud.app.MainActivity", "onCreate", "MainActivity.kt", 88),
            )
        }

        val record = buildAppCrashRecord(failure, timestamp = 123L, threadName = "main")

        assertEquals(123L, record.timestamp)
        assertEquals("main", record.threadName)
        assertTrue(record.exceptionType.contains("NoClassDefFoundError"))
        assertTrue(record.exceptionType.contains("ClassNotFoundException"))
        assertTrue(record.appStack.any { it.contains("MainActivity.kt:88") })
        assertTrue(record.appStack.any { it.contains("TrackPlot.kt:66") })
        assertTrue(record.appStack.any { it.contains("com.tencent.map.MapView.create") })
    }
}

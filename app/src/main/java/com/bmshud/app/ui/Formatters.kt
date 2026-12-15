package com.bmshud.app.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

internal fun formatNumber(value: Double?, digits: Int): String =
    value?.takeIf(Double::isFinite)?.let { String.format(Locale.US, "%.${digits}f", it) }
        ?: "--"

internal fun formatValue(value: Double?, digits: Int): String =
    value?.takeIf(Double::isFinite)?.let { String.format(Locale.US, "%.${digits}f", it) } ?: "--"

internal fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0) / 1000)
    val hours = totalSeconds / 3600
    val minutes = totalSeconds % 3600 / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}

internal fun formatDate(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

internal fun formatSigned(value: Double?, digits: Int): String {
    val number = value ?: return "--"
    if (!number.isFinite()) return "--"
    val prefix = if (number > 0) "+" else if (abs(number) < 0.000001) "" else "-"
    return prefix + String.format(Locale.US, "%.${digits}f", abs(number))
}

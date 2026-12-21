package com.focusflow.app.data.repository

import com.focusflow.app.algorithms.HrReading
import com.focusflow.app.data.db.HeartRateSampleEntity

fun HeartRateSampleEntity.toReading(): HrReading = HrReading(
    timestamp = timestamp,
    bpm = bpm,
    rrIntervalsMs = rrIntervalsMs?.split(",")?.mapNotNull { it.toFloatOrNull() } ?: emptyList(),
    contactDetected = contactDetected
)

fun List<Float>.joinToStringOrNull(): String? =
    if (isEmpty()) null else joinToString(",") { it.toString() }

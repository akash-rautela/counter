package com.scrollless.tracking

import android.os.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Injectable clock abstraction so timers, midnight splits, and recovery logic
 * are pure Kotlin and deterministic in unit tests.
 */
interface Clock {
    fun elapsedRealtimeMs(): Long
    fun wallClockMs(): Long
    fun zoneId(): ZoneId
    fun localDate(): LocalDate = Instant.ofEpochMilli(wallClockMs()).atZone(zoneId()).toLocalDate()
}

class SystemClockProvider : Clock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
    override fun wallClockMs(): Long = System.currentTimeMillis()
    override fun zoneId(): ZoneId = ZoneId.systemDefault()
}

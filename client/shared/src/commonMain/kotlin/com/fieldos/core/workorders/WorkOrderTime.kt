package com.fieldos.core.workorders

import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Display time zone: the organization's current UTC offset (Settings → Saat dilimi), set after sign-in.
 * An offset rather than a zone avoids shipping a time-zone database to Kotlin/Wasm; the default is
 * Europe/Istanbul's fixed UTC+3.
 */
var DisplayTimeZone: TimeZone = UtcOffset(hours = 3).asTimeZone()
    private set

fun setDisplayOffset(minutes: Int) {
    DisplayTimeZone = UtcOffset(hours = minutes / 60, minutes = minutes % 60).asTimeZone()
}

@OptIn(ExperimentalTime::class)
fun Instant.hhmm(zone: TimeZone = DisplayTimeZone): String {
    val t = toLocalDateTime(zone)
    return "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
}

@OptIn(ExperimentalTime::class)
fun Instant.ddMMhhmm(zone: TimeZone = DisplayTimeZone): String {
    val t = toLocalDateTime(zone)
    return "${t.day.toString().padStart(2, '0')}.${t.month.ordinal.plus(1).toString().padStart(2, '0')} ${hhmm(zone)}"
}

/** SLA urgency used for colors and the "SLA risk" view. */
enum class SlaState { Overdue, AtRisk, Ok }

/** Two-hour window, kept in sync with the backend summary. */
val SlaRiskWindow: Duration = Duration.parse("2h")

fun slaState(remaining: Duration): SlaState = when {
    remaining.isNegative() -> SlaState.Overdue
    remaining < SlaRiskWindow -> SlaState.AtRisk
    else -> SlaState.Ok
}

/** "1 sa 12 dk" / "45 dk" / "2 g 3 sa" (locale-neutral units are added by the caller's string resources). */
fun Duration.hoursMinutes(): Triple<Long, Long, Long> {
    val abs = absoluteValue
    return Triple(abs.inWholeDays, abs.inWholeHours % 24, abs.inWholeMinutes % 60)
}

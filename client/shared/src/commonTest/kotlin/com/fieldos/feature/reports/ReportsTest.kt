package com.fieldos.feature.reports

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class ReportsTest {
    private val wednesday = LocalDate(2026, 10, 7)

    @Test
    fun periodsEndTodayAndStartWhereExpected() {
        assertEquals(LocalDate(2026, 10, 5) to wednesday, ReportPeriod.ThisWeek.range(wednesday, null)) // Monday
        assertEquals(LocalDate(2026, 10, 1) to wednesday, ReportPeriod.ThisMonth.range(wednesday, null))
        assertEquals(LocalDate(2026, 9, 8) to wednesday, ReportPeriod.Last30.range(wednesday, null))
        val custom = LocalDate(2026, 1, 1) to LocalDate(2026, 3, 31)
        assertEquals(custom, ReportPeriod.Custom.range(wednesday, custom))
    }

    @Test
    fun csvIsExcelFriendly() {
        val csv = csvOf(listOf(listOf("Ekip", "SLA"), listOf("Kadıköy \"A\"", "%95")))
        assertEquals("﻿\"Ekip\";\"SLA\"\r\n\"Kadıköy \"\"A\"\"\";\"%95\"", csv)
    }
}

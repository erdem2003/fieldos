package com.fieldos.feature.assets

import com.fieldos.core.assets.Asset
import com.fieldos.core.assets.AssetStatus
import com.fieldos.core.assets.MaintenanceState
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AssetsStateTest {
    private val assets = listOf(
        Asset("1", "A-AAAAA", "Trafo TM-14 Moda", "Trafo", AssetStatus.Faulty, serial = "SN 4471", region = "Kadıköy", maintenance = MaintenanceState.Ok),
        Asset("2", "A-BBBBB", "OG Kesici K-08", "Kesici", region = "Kadıköy", maintenance = MaintenanceState.Due),
        Asset("3", "A-CCCCC", "Pano DP-221", "Pano", region = "Ataşehir", maintenance = MaintenanceState.Overdue),
    )

    @Test
    fun tabsCountMaintenanceAndFaults() {
        val s = AssetsState(assets = assets)
        assertEquals(listOf(3, 1, 1, 1), AssetTab.entries.map { s.count(it) })
        assertEquals(listOf("3"), s.copy(tab = AssetTab.Overdue).visible.map { it.id })
        assertEquals(listOf("1"), s.copy(tab = AssetTab.Faulty).visible.map { it.id })
    }

    @Test
    fun searchAndFiltersCombine() {
        val s = AssetsState(assets = assets)
        assertEquals(listOf("1"), s.copy(query = "4471").visible.map { it.id }) // serial
        assertEquals(listOf("3"), s.copy(query = "a-ccc").visible.map { it.id }) // code, any case
        assertEquals(listOf("1", "2"), s.copy(region = "Kadıköy").visible.map { it.id })
        assertEquals(emptyList(), s.copy(region = "Kadıköy", category = "Pano").visible.map { it.id })
        assertEquals(listOf("Ataşehir", "Kadıköy"), s.regions)
    }

    @Test
    fun datesParseInTurkishAndIsoFormats() {
        assertEquals(LocalDate(2026, 11, 14), parseDisplayDate("14.11.2026"))
        assertEquals(LocalDate(2026, 11, 14), parseDisplayDate("2026-11-14"))
        assertEquals("04.01.2027", LocalDate(2027, 1, 4).display())
        assertNull(parseDisplayDate("31.02.2026"))
        assertNull(parseDisplayDate(" "))
    }
}

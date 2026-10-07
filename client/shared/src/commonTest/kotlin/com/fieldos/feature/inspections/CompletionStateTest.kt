package com.fieldos.feature.inspections

import com.fieldos.core.inspections.ChecklistTemplate
import com.fieldos.core.inspections.CompletionReport
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompletionStateTest {
    private val template = ChecklistTemplate("Trafo", listOf("KKD", "Topraklama"), minPhotos = 1)

    @Test
    fun sendNeedsEveryItemAPhotoAndANote() {
        val empty = CompletionState(template = template, loading = false)
        assertFalse(empty.canSend)
        val ticked = empty.copy(checked = setOf("KKD", "Topraklama"), note = "Uç değiştirildi")
        assertFalse(ticked.canSend) // photo missing
        val ready = ticked.copy(report = CompletionReport(photoIds = listOf("p1")))
        assertTrue(ready.canSend)
        assertFalse(ready.copy(note = "  ").canSend)
        assertFalse(ready.copy(busy = true).canSend)
    }

    @Test
    fun noTemplateOnlyNeedsANote() {
        assertTrue(CompletionState(loading = false, note = "Tamam").canSend)
    }
}

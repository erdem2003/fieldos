package com.fieldos.feature.messaging

import com.fieldos.core.messaging.ChatMessage
import com.fieldos.core.messaging.ChatThread
import com.fieldos.core.messaging.Conversation
import com.fieldos.core.messaging.MessagingApi
import com.fieldos.core.messaging.ReadMarker
import com.fieldos.feature.workorders.WorkOrderChanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private class FakeMessagingApi : MessagingApi {
    val sent = mutableListOf<Pair<String, String>>()
    val readCalls = mutableListOf<String>()
    var convs = listOf(
        Conversation("team-t1", "team", "Kadıköy-2", unread = 2, seq = 2, lastText = "Merhaba", lastAtIso = "2026-10-06T09:00:00Z"),
        Conversation("wo-1", "work_order", "WO-0001 · Trafo", unread = 0, seq = 1, lastAtIso = "2026-10-06T08:00:00Z"),
    )
    val messages = mutableMapOf(
        "team-t1" to mutableListOf(
            ChatMessage(1, null, "WO-0001 · Yolda", "2026-10-06T08:59:00Z", mapOf("type" to "status", "status" to "ON_THE_WAY", "number" to "WO-0001")),
            ChatMessage(2, "u-ops", "Merhaba", "2026-10-06T09:00:00Z"),
        ),
    )

    override suspend fun conversations() = convs
    override suspend fun thread(id: String, before: Int?): ChatThread {
        val conv = convs.first { it.id == id }
        val msgs = messages[id].orEmpty().filter { before == null || it.seq < before }
        return ChatThread(conv, msgs, listOf(ReadMarker("u-ops", conv.seq)), mapOf("u-ops" to "Selin Kaya"))
    }
    override suspend fun sendPhoto(id: String, bytes: ByteArray, mimeType: String, caption: String, clientId: String?): ChatMessage {
        sent += id to "[photo] $caption"
        val m = ChatMessage((messages[id]?.size ?: 0) + 1, "u-me", caption, "2026-10-06T09:06:00Z", photoId = "p1")
        messages.getOrPut(id) { mutableListOf() } += m
        return m
    }
    override suspend fun send(id: String, text: String, clientId: String?): ChatMessage {
        sent += id to text
        val m = ChatMessage((messages[id]?.size ?: 0) + 1, "u-me", text, "2026-10-06T09:05:00Z")
        messages.getOrPut(id) { mutableListOf() } += m
        convs = convs.map { if (it.id == id) it.copy(seq = m.seq) else it }
        return m
    }
    override suspend fun markRead(id: String) {
        readCalls += id
        convs = convs.map { if (it.id == id) it.copy(unread = 0) else it }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MessagesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMessagingApi()

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val hints = MutableSharedFlow<String>(extraBufferCapacity = 4)

    private fun vm() = MessagesViewModel(api, hints, WorkOrderChanges(), me = { "u-me" })

    @Test
    fun tabsSplitTeamAndJobChatsAndCountUnread() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.unreadTotal)
        vm.selectTab(ChatTab.WorkOrders)
        assertEquals(listOf("wo-1"), vm.uiState.value.visible.map { it.id })
        assertEquals(2, vm.uiState.value.unread(ChatTab.Teams))
    }

    @Test
    fun openingAVisibleChatLoadsItAndMarksItRead() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.open("team-t1")
        advanceUntilIdle()
        assertEquals(listOf(1, 2), vm.uiState.value.thread?.messages?.map { it.seq })
        assertEquals(listOf("team-t1"), api.readCalls)
        assertEquals(0, vm.uiState.value.unreadTotal)
    }

    @Test
    fun preselectingDoesNotMarkRead() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.open("team-t1", visible = false)
        advanceUntilIdle()
        assertEquals(emptyList(), api.readCalls)
    }

    @Test
    fun sendPostsTrimmedTextClearsTheDraftAndShowsTheMessage() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.open("team-t1")
        vm.updateDraft("  Yoldayız  ")
        vm.send()
        advanceUntilIdle()
        assertEquals(listOf("team-t1" to "Yoldayız"), api.sent)
        assertEquals("", vm.uiState.value.draft)
        assertEquals("u-me", vm.uiState.value.thread?.messages?.last()?.senderUid)
    }


    @Test
    fun aLiveHintForTheOpenChatReloadsIt() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.open("team-t1")
        advanceUntilIdle()
        api.messages.getValue("team-t1") += ChatMessage(3, "u-ops", "Neredesiniz?", "2026-10-06T09:10:00Z")
        api.convs = api.convs.map { if (it.id == "team-t1") it.copy(seq = 3, unread = 1) else it }
        hints.emit("team-t1")
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.thread?.messages?.last()?.seq)
        assertEquals(listOf("team-t1", "team-t1"), api.readCalls)
    }
}

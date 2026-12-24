package dev.heeler.android.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PerChatStreamReducerTest {
    @Test
    fun appendAndReplaceBuildDraftAndDropStaleSeq() {
        val reducer = PerChatStreamReducer()
        reducer.applyDelta(1, ChatDeltaDto(op = "replace", rowId = "s:1", seq = 1, text = "Hello", phase = "streaming"))
        reducer.applyDelta(1, ChatDeltaDto(op = "append", rowId = "s:1", seq = 2, text = " world", phase = "streaming"))
        // Stale seq 1 must be ignored.
        reducer.applyDelta(1, ChatDeltaDto(op = "replace", rowId = "s:1", seq = 1, text = "STALE", phase = "streaming"))

        val draft = reducer.streams.value[1]?.activeDraft
        assertNotNull(draft)
        assertEquals("Hello world", draft?.text)
        assertEquals(2, draft?.lastSeq)
    }

    @Test
    fun handoffBeforeSnapshotHoldsDraftUntilRealRowArrives() {
        val reducer = PerChatStreamReducer()
        reducer.applyDelta(1, ChatDeltaDto(op = "replace", rowId = "s:1", seq = 1, text = "Answer", phase = "streaming"))
        reducer.applyDelta(1, ChatDeltaDto(op = "handoff", rowId = "s:1", handoffTo = "row:42", seq = 2, phase = "settling"))

        // Target row has not landed yet -> activeDraft must remain visible (no flash-blank).
        val waiting = reducer.streams.value[1]
        assertEquals("Answer", waiting?.activeDraft?.text)
        assertEquals("row:42", waiting?.pendingHandoff?.targetRowId)
        assertNull(waiting?.committedHandoff)

        // Snapshot without row:42 keeps waiting.
        reducer.onSnapshotCommitted(1, setOf("row:41"))
        assertEquals("Answer", reducer.streams.value[1]?.activeDraft?.text)

        // Snapshot WITH row:42 atomically clears draft and publishes committedHandoff.
        reducer.onSnapshotCommitted(1, setOf("row:41", "row:42"))
        val settled = reducer.streams.value[1]
        assertNull(settled?.activeDraft)
        assertNull(settled?.pendingHandoff)
        assertEquals("row:42", settled?.committedHandoff?.targetRowId)
        assertEquals("Answer", settled?.committedHandoff?.draftText)

        reducer.consumeCommittedHandoff(1, "row:42")
        assertNull(reducer.streams.value[1]?.committedHandoff)
    }

    @Test
    fun handoffAfterSnapshotCommitsImmediately() {
        val reducer = PerChatStreamReducer()
        reducer.onSnapshotCommitted(1, setOf("row:99"))
        reducer.applyDelta(1, ChatDeltaDto(op = "replace", rowId = "s:1", seq = 5, text = "Done", phase = "streaming"))
        reducer.applyDelta(1, ChatDeltaDto(op = "handoff", rowId = "s:1", handoffTo = "row:99", seq = 6, phase = "settling"))

        val state = reducer.streams.value[1]
        assertNull(state?.activeDraft)
        assertNull(state?.pendingHandoff)
        assertEquals("row:99", state?.committedHandoff?.targetRowId)
        assertEquals("Done", state?.committedHandoff?.draftText)
    }

    @Test
    fun clearAndForgetResetState() {
        val reducer = PerChatStreamReducer()
        reducer.applyDelta(1, ChatDeltaDto(op = "replace", rowId = "s:1", seq = 10, text = "Draft", phase = "streaming"))
        reducer.applyDelta(1, ChatDeltaDto(op = "clear", rowId = "s:1", seq = 11, phase = "settling"))
        assertNull(reducer.streams.value[1]?.activeDraft)

        reducer.forgetChat(1)
        assertNull(reducer.streams.value[1])
    }

    @Test
    fun decodesCompactDeltaBytesSafely() {
        val bytes = """{"op":"append","rowId":"streaming:1:2","seq":7,"text":"你好","phase":"streaming"}""".encodeToByteArray()
        val dto = PerChatStreamReducer.decodeDelta(bytes)
        assertNotNull(dto)
        assertEquals("append", dto?.op)
        assertEquals("你好", dto?.text)
        assertEquals(7, dto?.seq)

        assertNull(PerChatStreamReducer.decodeDelta("not json".encodeToByteArray()))
    }
}

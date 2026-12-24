package dev.heeler.android.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Compact real-time delta received via Direct JNI `onChatDelta(chat, bytes)`.
 */
@Serializable
data class ChatDeltaDto(
    val op: String,
    val rowId: String,
    val handoffTo: String? = null,
    val seq: Int,
    val text: String? = null,
    val phase: String? = null,
)

enum class StreamPhase { THINKING, STREAMING, SETTLING }

data class ActiveStreamDraft(
    val rowId: String,
    val text: String,
    val phase: StreamPhase,
    val lastSeq: Int,
)

data class PendingHandoff(
    val draftRowId: String,
    val targetRowId: String,
    val draftText: String,
    val seq: Int,
)

data class CommittedHandoff(
    val targetRowId: String,
    val draftText: String,
)

data class ChatStreamState(
    val activeDraft: ActiveStreamDraft? = null,
    val pendingHandoff: PendingHandoff? = null,
    val committedHandoff: CommittedHandoff? = null,
    val lastSeq: Int = 0,
)

/**
 * Serialized, race-free per-chat reducer that merges both `"chat"` snapshots
 * (decoded on `Dispatchers.Default`) and high-frequency Direct JNI `onChatDelta`
 * updates into a single ordered state machine.
 *
 * Guarantees:
 * - Out-of-order/stale deltas (`seq <= lastSeq`) are dropped cleanly.
 * - If `op == "handoff"` arrives BEFORE the snapshot containing `handoffTo`,
 *   the draft stays visible under `pendingHandoff` until that snapshot lands,
 *   then atomically transfers progress into `committedHandoff` (zero flash-blank).
 */
class PerChatStreamReducer {
    private val _streams = MutableStateFlow<Map<Int, ChatStreamState>>(emptyMap())
    val streams: StateFlow<Map<Int, ChatStreamState>> = _streams.asStateFlow()

    /** Latest known row IDs per chat, updated atomically with snapshot commits. */
    private val knownRowIds = mutableMapOf<Int, Set<String>>()
    private val lock = Any()

    companion object {
        val json: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        fun decodeDelta(bytes: ByteArray): ChatDeltaDto? = runCatching {
            json.decodeFromString(ChatDeltaDto.serializer(), bytes.decodeToString())
        }.getOrNull()

        fun parsePhase(raw: String?): StreamPhase = when (raw) {
            "thinking" -> StreamPhase.THINKING
            "settling" -> StreamPhase.SETTLING
            else -> StreamPhase.STREAMING
        }
    }

    /** Applies one Direct JNI `ChatDeltaDto` to [chat]'s ordered stream state. */
    fun applyDelta(chat: Int, delta: ChatDeltaDto) {
        synchronized(lock) {
            val current = _streams.value[chat] ?: ChatStreamState()
            if (delta.op != "clear" && delta.seq <= current.lastSeq) {
                return
            }
            val next = reduceDelta(current, delta, knownRowIds[chat].orEmpty())
            _streams.update { it + (chat to next) }
        }
    }

    /**
     * Reconciles a freshly decoded `"chat"` snapshot's row IDs with any active
     * or pending handoff state for [chat].
     */
    fun onSnapshotCommitted(chat: Int, rowIds: Set<String>) {
        synchronized(lock) {
            knownRowIds[chat] = rowIds
            val current = _streams.value[chat] ?: return
            val pending = current.pendingHandoff ?: return
            if (pending.targetRowId in rowIds) {
                val next = current.copy(
                    activeDraft = null,
                    pendingHandoff = null,
                    committedHandoff = CommittedHandoff(
                        targetRowId = pending.targetRowId,
                        draftText = pending.draftText,
                    ),
                )
                _streams.update { it + (chat to next) }
            }
        }
    }

    /** Marks a [CommittedHandoff] as consumed by the UI typewriter engine. */
    fun consumeCommittedHandoff(chat: Int, targetRowId: String) {
        synchronized(lock) {
            val current = _streams.value[chat] ?: return
            if (current.committedHandoff?.targetRowId == targetRowId) {
                _streams.update { it + (chat to current.copy(committedHandoff = null)) }
            }
        }
    }

    fun forgetChat(chat: Int) {
        synchronized(lock) {
            knownRowIds.remove(chat)
            _streams.update { it - chat }
        }
    }

    private fun reduceDelta(
        current: ChatStreamState,
        delta: ChatDeltaDto,
        rowIds: Set<String>,
    ): ChatStreamState {
        val lastSeq = maxOf(current.lastSeq, delta.seq)
        return when (delta.op) {
            "clear" -> ChatStreamState(
                activeDraft = null,
                pendingHandoff = null,
                committedHandoff = current.committedHandoff,
                lastSeq = lastSeq,
            )
            "replace" -> {
                val text = delta.text.orEmpty()
                val phase = parsePhase(delta.phase)
                ChatStreamState(
                    activeDraft = ActiveStreamDraft(
                        rowId = delta.rowId,
                        text = text,
                        phase = phase,
                        lastSeq = delta.seq,
                    ),
                    pendingHandoff = null,
                    committedHandoff = current.committedHandoff,
                    lastSeq = lastSeq,
                )
            }
            "append" -> {
                val chunk = delta.text.orEmpty()
                val prev = current.activeDraft
                val mergedText = if (prev != null && prev.rowId == delta.rowId) prev.text + chunk else chunk
                ChatStreamState(
                    activeDraft = ActiveStreamDraft(
                        rowId = delta.rowId,
                        text = mergedText,
                        phase = parsePhase(delta.phase),
                        lastSeq = delta.seq,
                    ),
                    pendingHandoff = current.pendingHandoff,
                    committedHandoff = current.committedHandoff,
                    lastSeq = lastSeq,
                )
            }
            "handoff" -> {
                val targetId = delta.handoffTo ?: return current.copy(lastSeq = lastSeq)
                val draftText = current.activeDraft?.text ?: delta.text.orEmpty()
                if (targetId in rowIds) {
                    ChatStreamState(
                        activeDraft = null,
                        pendingHandoff = null,
                        committedHandoff = CommittedHandoff(targetRowId = targetId, draftText = draftText),
                        lastSeq = lastSeq,
                    )
                } else {
                    // Target snapshot has not arrived yet: keep activeDraft visible until it does.
                    ChatStreamState(
                        activeDraft = current.activeDraft,
                        pendingHandoff = PendingHandoff(
                            draftRowId = delta.rowId,
                            targetRowId = targetId,
                            draftText = draftText,
                            seq = delta.seq,
                        ),
                        committedHandoff = current.committedHandoff,
                        lastSeq = lastSeq,
                    )
                }
            }
            else -> current.copy(lastSeq = lastSeq)
        }
    }
}

/**
 * Per-chat conflated background decoder pipeline for large `"chat"` snapshot JSON.
 * Ensures only the latest pending snapshot per chat is decoded off the main thread.
 */
class ChatSnapshotDecoderPipeline(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val decode: (String) -> dev.heeler.android.core.ChatState,
    private val onDecoded: (dev.heeler.android.core.ChatState) -> Unit,
) {
    private val channels = mutableMapOf<Int, Channel<String>>()
    private val lock = Any()

    fun submit(chatId: Int, rawJson: String) {
        val channel = synchronized(lock) {
            channels.getOrPut(chatId) {
                Channel<String>(capacity = Channel.CONFLATED).also { ch ->
                    scope.launch {
                        for (payload in ch) {
                            val decoded = runCatching { decode(payload) }.getOrNull() ?: continue
                            onDecoded(decoded)
                        }
                    }
                }
            }
        }
        channel.trySend(rawJson)
    }

    fun forget(chatId: Int) {
        synchronized(lock) {
            channels.remove(chatId)?.close()
        }
    }
}

import Foundation
import HeelerCore
import HeelerChatCore
import HeelerTransport

/// Compact real-time delta sent over Direct JNI `onChatDelta(chat, bytes)`.
package struct ChatLiveDelta: Sendable, Equatable, Encodable {
    package let op: String
    package let rowId: String
    package let handoffTo: String?
    package let seq: Int
    package let text: String?
    package let phase: String?

    package init(
        op: String,
        rowId: String,
        handoffTo: String? = nil,
        seq: Int,
        text: String? = nil,
        phase: String? = nil
    ) {
        self.op = op
        self.rowId = rowId
        self.handoffTo = handoffTo
        self.seq = seq
        self.text = text
        self.phase = phase
    }
}

/// Provides a live `.observe` stream for `herdr-core` agents, gated by `corePin`
/// and non-zero terminal dimensions. Nil on iOS / non-`herdr-core` backends.
package struct ChatLiveStreamIO: Sendable {
    package var canOpen: @MainActor @Sendable () -> Bool
    package var open: @MainActor @Sendable () async throws -> (session: TerminalAttachSession, columns: Int, rows: Int)

    package init(
        canOpen: @escaping @MainActor @Sendable () -> Bool,
        open: @escaping @MainActor @Sendable () async throws -> (session: TerminalAttachSession, columns: Int, rows: Int)
    ) {
        self.canOpen = canOpen
        self.open = open
    }
}

/// Two-step `herdr-core` live streaming controller:
/// - **Step 1a**: debounced (150ms) PTY output activity signal wakes `AgentChatStore.poll()` immediately.
/// - **Step 1b**: feeds `.observe` bytes through `MiniStyledScreen` + `LiveDraftExtractor`
///   to emit compact `ChatLiveDelta` updates and perform normalized handoff when the
///   authoritative JSONL row arrives.
@MainActor
package final class HerdrCoreLiveDraftController {
    private let program: ChatProgram
    private let io: ChatLiveStreamIO
    private let onWake: @MainActor () -> Void
    private let onDelta: @MainActor (ChatLiveDelta) -> Void

    private var streamTask: Task<Void, Never>?
    private var wakeTask: Task<Void, Never>?
    private var extractTask: Task<Void, Never>?
    private var firstPaintFallbackTask: Task<Void, Never>?
    private var deferredExtractTask: Task<Void, Never>?
    private var activeSession: TerminalAttachSession?
    private var styledScreen: MiniStyledScreen?
    private var isSeeded = false

    private var syncWaitSince: ContinuousClock.Instant?
    private var uncertainSince: ContinuousClock.Instant?
    private var pendingShrinkText: String?
    private var pendingShrinkSince: ContinuousClock.Instant?

    private static let syncWaitTimeout: Duration = .milliseconds(250)
    private static let uncertainGrace: Duration = .milliseconds(450)
    private static let shrinkGrace: Duration = .milliseconds(350)

    private var seq = 0
    private var generation = 0
    private var currentRowId: String?
    private var currentSegmentID: Int?
    private var emittedText = ""
    private var anchor = LiveDraftExtractor.Anchor()
    private var lastCommittedAssistantIDs: Set<ChatEntryID> = []
    private var isRunning = false
    private var hasPendingExtraction = false

    package init(
        program: ChatProgram,
        io: ChatLiveStreamIO,
        onWake: @escaping @MainActor () -> Void,
        onDelta: @escaping @MainActor (ChatLiveDelta) -> Void
    ) {
        self.program = program
        self.io = io
        self.onWake = onWake
        self.onDelta = onDelta
    }

    /// Starts or stops the `.observe` stream based on Chat visibility and agent state.
    package func updateConditions(
        isVisible: Bool,
        isHostConnected: Bool,
        isWorking: Bool,
        isBlocked: Bool
    ) {
        let shouldRun = isVisible && isHostConnected && isWorking && !isBlocked && io.canOpen()
        if shouldRun && !isRunning {
            start()
        } else if !shouldRun && isRunning {
            stop(emitClear: true)
        }
    }

    /// Updates anchors and triggers seamless handoff when a newly committed
    /// assistant message arrives in the transcript.
    package func observeTranscript(_ transcript: ChatTranscript) {
        anchor.lastUserPrompt = transcript.entries.reversed().lazy.compactMap { entry -> String? in
            guard case .user(let user) = entry.content else { return nil }
            let trimmed = user.text.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : String(trimmed.suffix(80))
        }.first

        let assistantEntries = transcript.entries.compactMap { entry -> (ChatEntryID, String)? in
            guard case .assistant(let msg) = entry.content else { return nil }
            return (entry.id, msg.text)
        }
        if let last = assistantEntries.last {
            let trimmed = last.1.trimmingCharacters(in: .whitespacesAndNewlines)
            anchor.lastCommittedAssistantTail = trimmed.isEmpty ? nil : String(trimmed.suffix(120))
        }

        let currentIDs = Set(assistantEntries.map(\.0))
        let newEntries = assistantEntries.filter { !lastCommittedAssistantIDs.contains($0.0) }
        lastCommittedAssistantIDs = currentIDs

        guard !emittedText.isEmpty, let rowId = currentRowId else { return }
        // Check if any newly committed assistant message matches our active draft.
        for (entryID, text) in newEntries.reversed() {
            let score = ChatStreamNormalizer.handoffOverlapScore(draft: emittedText, committedMarkdown: text)
            if score >= 0.75 {
                emit(ChatLiveDelta(
                    op: "handoff",
                    rowId: rowId,
                    handoffTo: entryID.rawValue,
                    seq: nextSeq(),
                    text: nil,
                    phase: "settling"))
                resetDraftState()
                styledScreen?.resetScrollback()
                break
            }
        }
    }

    package func stop(emitClear: Bool = false) {
        isRunning = false
        streamTask?.cancel()
        streamTask = nil
        wakeTask?.cancel()
        wakeTask = nil
        extractTask?.cancel()
        extractTask = nil
        firstPaintFallbackTask?.cancel()
        firstPaintFallbackTask = nil
        deferredExtractTask?.cancel()
        deferredExtractTask = nil
        hasPendingExtraction = false
        if let session = activeSession {
            activeSession = nil
            Task { await session.end() }
        }
        styledScreen = nil
        isSeeded = false
        syncWaitSince = nil
        if emitClear, let rowId = currentRowId {
            emit(ChatLiveDelta(op: "clear", rowId: rowId, seq: nextSeq(), phase: "settling"))
        }
        resetDraftState()
    }

    private func start() {
        isRunning = true
        generation += 1
        isSeeded = false
        styledScreen = nil
        syncWaitSince = nil
        uncertainSince = nil
        pendingShrinkText = nil
        pendingShrinkSince = nil
        let io = self.io
        streamTask = Task { [weak self] in
            guard let opened = try? await io.open() else {
                await MainActor.run { self?.isRunning = false }
                return
            }
            guard !Task.isCancelled else {
                await opened.session.end()
                return
            }
            await MainActor.run {
                guard let self, self.isRunning else {
                    Task { await opened.session.end() }
                    return
                }
                self.activeSession = opened.session
                self.styledScreen = MiniStyledScreen(columns: opened.columns, rows: opened.rows)
                self.emitThinkingIfIdle()
            }
            do {
                for try await chunk in opened.session.output {
                    opened.session.outputConsumed(chunk.count)
                    guard !Task.isCancelled else { break }
                    await MainActor.run {
                        self?.handleChunk(chunk)
                    }
                }
            } catch {}
            await opened.session.end()
            await MainActor.run {
                guard let self else { return }
                self.activeSession = nil
                self.isRunning = false
            }
        }
    }

    private func handleChunk(_ chunk: Data) {
        guard isRunning, !chunk.isEmpty else { return }
        scheduleWake()
        styledScreen?.feed(chunk)
        if !isSeeded {
            if styledScreen?.didFinishFirstPaint == true {
                isSeeded = true
                firstPaintFallbackTask?.cancel()
                firstPaintFallbackTask = nil
                scheduleExtraction()
            } else if firstPaintFallbackTask == nil {
                firstPaintFallbackTask = Task { [weak self] in
                    try? await Task.sleep(for: .milliseconds(350))
                    guard !Task.isCancelled, let self else { return }
                    self.firstPaintFallbackTask = nil
                    guard self.isRunning, !self.isSeeded else { return }
                    self.isSeeded = true
                    self.scheduleExtraction()
                }
            }
            return
        }
        scheduleExtraction()
    }

    /// Step 1a: debounce PTY output activity and wake `AgentChatStore.poll()`.
    private func scheduleWake() {
        guard wakeTask == nil else { return }
        wakeTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(150))
            guard !Task.isCancelled else { return }
            self?.wakeTask = nil
            self?.onWake()
        }
    }

    /// Step 1b: throttle live draft extraction to ~30Hz (33ms).
    private func scheduleExtraction() {
        hasPendingExtraction = true
        guard extractTask == nil else { return }
        extractTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(33))
            guard !Task.isCancelled else { return }
            guard let self else { return }
            self.extractTask = nil
            guard self.hasPendingExtraction else { return }
            self.hasPendingExtraction = false
            self.extractAndEmit()
        }
    }

    private func scheduleDeferredExtract(milliseconds: Int) {
        guard deferredExtractTask == nil else { return }
        deferredExtractTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(milliseconds))
            guard !Task.isCancelled, let self else { return }
            self.deferredExtractTask = nil
            guard self.isRunning else { return }
            self.extractAndEmit()
        }
    }

    private func extractAndEmit() {
        guard isRunning, let screen = styledScreen else { return }
        let now = ContinuousClock.now
        if screen.inSynchronizedUpdate {
            let start = syncWaitSince ?? now
            syncWaitSince = start
            if start.duration(to: now) < Self.syncWaitTimeout {
                scheduleDeferredExtract(milliseconds: 40)
                return
            }
        } else {
            syncWaitSince = nil
        }
        let buffer = screen.snapshot()
        switch LiveDraftExtractor.extract(program: program, buffer: buffer, anchor: anchor) {
        case .uncertain:
            if buffer.isAlternateScreen {
                if let rowId = currentRowId {
                    emit(ChatLiveDelta(op: "clear", rowId: rowId, seq: nextSeq(), phase: "thinking"))
                    resetDraftState()
                }
                return
            }
            handleTransientLoss(now: now)
        case .empty:
            if currentRowId == nil {
                uncertainSince = nil
                emitThinkingIfIdle()
            } else {
                handleTransientLoss(now: now)
            }
        case .draft(let draft):
            uncertainSince = nil
            if let prevSegment = currentSegmentID, prevSegment != draft.segmentID {
                // Tool call boundary split the turn: start a fresh draft row.
                if let rowId = currentRowId {
                    emit(ChatLiveDelta(op: "clear", rowId: rowId, seq: nextSeq(), phase: "streaming"))
                }
                resetDraftState()
            }
            if currentRowId == nil {
                generation += 1
                currentRowId = "streaming:\(generation):\(draft.segmentID)"
                currentSegmentID = draft.segmentID
            }
            guard let rowId = currentRowId else { return }
            if draft.text == emittedText {
                pendingShrinkText = nil
                pendingShrinkSince = nil
                return
            }
            // Anti-shrink guard within the same segment: transient mid-redraw truncation must persist before shrinking.
            if !emittedText.isEmpty,
                !draft.text.hasPrefix(emittedText),
                draft.text.count < Int(Double(emittedText.count) * 0.75)
            {
                if pendingShrinkText != draft.text {
                    pendingShrinkText = draft.text
                    pendingShrinkSince = now
                    scheduleDeferredExtract(milliseconds: 160)
                    return
                }
                if let since = pendingShrinkSince, since.duration(to: now) < Self.shrinkGrace {
                    scheduleDeferredExtract(milliseconds: 160)
                    return
                }
            }
            pendingShrinkText = nil
            pendingShrinkSince = nil
            if !emittedText.isEmpty, draft.text.hasPrefix(emittedText) {
                let suffix = String(draft.text.dropFirst(emittedText.count))
                emittedText = draft.text
                emit(ChatLiveDelta(
                    op: "append",
                    rowId: rowId,
                    seq: nextSeq(),
                    text: suffix,
                    phase: "streaming"))
            } else {
                emittedText = draft.text
                emit(ChatLiveDelta(
                    op: "replace",
                    rowId: rowId,
                    seq: nextSeq(),
                    text: draft.text,
                    phase: "streaming"))
            }
        }
    }

    private func handleTransientLoss(now: ContinuousClock.Instant) {
        guard let rowId = currentRowId else { return }
        let start = uncertainSince ?? now
        uncertainSince = start
        if start.duration(to: now) < Self.uncertainGrace {
            scheduleDeferredExtract(milliseconds: 150)
            return
        }
        emit(ChatLiveDelta(op: "clear", rowId: rowId, seq: nextSeq(), phase: "thinking"))
        resetDraftState()
    }

    private func emitThinkingIfIdle() {
        guard currentRowId == nil else { return }
        let rowId = "streaming:\(generation):thinking"
        emit(ChatLiveDelta(op: "replace", rowId: rowId, seq: nextSeq(), text: "", phase: "thinking"))
    }

    private func emit(_ delta: ChatLiveDelta) {
        onDelta(delta)
    }

    private func resetDraftState() {
        currentRowId = nil
        currentSegmentID = nil
        emittedText = ""
        uncertainSince = nil
        pendingShrinkText = nil
        pendingShrinkSince = nil
    }

    private func nextSeq() -> Int {
        seq += 1
        return seq
    }
}

import Foundation
import HeelerCore
import HeelerChatCore
import HeelerDomain

/// Chat's timeline as iOS builds it (BRIDGE.md, "Timeline"): the store's
/// entries marked with what the user answered and read again, fed to the
/// store's ChatTimelineModel, and its rows folded by ChatTimelineProjection
/// into finished turns and groups of tool calls.
///
/// The app opens and closes headers itself, so the snapshot carries every
/// row with every header open, each naming the header that folds it.
extension HeelerBridge {
    /// How many more entries each Load Earlier Messages shows.
    static let chatWindowStep = 200

    /// What iOS's AgentChatSurfaceView feeds its timeline (`timelineFeed`).
    struct TimelineFeed: Equatable {
        var generation: Int
        var revision: Int
        var history: BlockedHistory
        var outputs: ChatToolOutputs
        var shellCommands: ChatShellCommandHistory
        var pending: [ChatPendingEcho]
        var older: ChatOlderHistory
        var signals: ChatTurnSignals
        var isReady: Bool
        var window: Int
    }

    func timelineFeed(_ chat: BridgeChat, _ core: Core) -> TimelineFeed {
        let store = chat.store
        let conversation = store.conversation
        let pending = ChatComposerEchoes.pending(chat.composer.messages, statuses: store.sendStatuses)
        var isReady = !conversation.transcript.entries.isEmpty || !pending.isEmpty || !store.shellCommands.isEmpty
        if case .locating = conversation.phase {} else { isReady = true }
        let status = core.console.agents.first { $0.id == chat.agentID }?.agent.status
        let signals = ChatTurnSignals(
            activity: ChatAgentActivity(status),
            isBackgroundWorkRunning: store.isBackgroundWorkRunningForTurns,
            isLive: ChatTurnSignals.isLive(
                hostStatus: core.console.hostStatuses[chat.agentID.hostID], conversation: conversation),
            olderAwaitsUser: conversation.olderAwaitsUser || conversation.seeksLatestPrompt)
        return TimelineFeed(
            generation: store.conversationGeneration, revision: conversation.revision,
            history: store.blocked.history, outputs: store.outputs, shellCommands: store.shellCommands,
            pending: pending, older: conversation.older, signals: signals, isReady: isReady, window: chat.window)
    }

    /// Hands the feed to the store's timeline, as the iOS view does on each
    /// change, with the entries Load Earlier Messages has reached so far.
    func updateTimeline(_ chat: BridgeChat, _ feed: TimelineFeed) {
        let transcript = chat.store.conversation.transcript
        let marked = feed.outputs.marking(feed.history.marking(transcript.entries))
        let merged = feed.shellCommands.merging(into: marked, turns: transcript.turns)
        chat.entryCount = merged.entries.count
        let older: ChatOlderHistory =
            merged.entries.count > feed.window && feed.older != .loading ? .available : feed.older
        chat.store.timeline.updateIfNeeded(
            conversation: feed.generation,
            input: ChatTimelineInput(entries: Array(merged.entries.suffix(feed.window)), pending: feed.pending, older: older),
            turns: merged.turns, precedingTurnEnd: transcript.precedingTurnEnd, signals: feed.signals,
            isReady: feed.isReady)
    }

    /// Shows more of what is loaded, or reads further back once all of it shows.
    func loadOlder(_ chat: BridgeChat) {
        if chat.entryCount <= chat.window { chat.store.loadOlder() }
        chat.window = max(chat.window, chat.entryCount) + Self.chatWindowStep
        chat.timelineWatch?.resend()
    }

    /// The rows with every header open, each with the header that folds it.
    static func projectedRows(
        _ rows: [ChatRow], turns: [ChatTurn], precedingTurnEnd: ChatTurnEnd?, signals: ChatTurnSignals
    ) -> [(row: ChatRow, parent: ChatRowID?)] {
        func project(_ open: Set<ChatRowID>) -> ChatTimelineProjection.Output {
            ChatTimelineProjection.project(
                rows, turns: turns, precedingTurnEnd: precedingTurnEnd, signals: signals, open: open)
        }
        // Closed, each folded row names its turn or top-level group; with
        // the turns open, each call names its group inside the turn.
        let closed = project([])
        let turns = Set(closed.rows.map(\.id).filter { if case .turn = $0 { true } else { false } })
        let turnsOpen = project(turns)
        let groups = Set(turnsOpen.rows.map(\.id).filter {
            switch $0 {
            case .group, .liveGroup: true
            default: false
            }
        })
        return project(turns.union(groups)).rows.map { row in
            var candidates = [turnsOpen.owners[row.id], closed.owners[row.id]]
            // A group inside a turn folds with its calls.
            if case .group(let last) = row.id { candidates.append(closed.owners[.entry(last)]) }
            return (row, candidates.compactMap { $0 }.first { $0.isHeader })
        }
    }

    func timelineRows(_ chat: BridgeChat) -> (rows: [RowSnapshot], messages: [MessageSnapshot]) {
        var rows: [RowSnapshot] = []
        var messages: [MessageSnapshot] = []
        let state = chat.store.timeline.state
        let projected = Self.projectedRows(
            state.rows, turns: state.turns, precedingTurnEnd: state.precedingTurnEnd, signals: state.signals)
        for (row, parent) in projected {
            var snapshot = RowSnapshot(
                id: Self.wireID(row.id), kind: "message", spacing: Self.spacingKind(row.content),
                parent: parent.map(Self.wireID))
            if row.isNested { snapshot.nested = true }
            if row.isMuted { snapshot.muted = true }
            snapshot.copyText = row.copyText
            if row.selectsTextInPlace { snapshot.selectsInPlace = true }
            switch row.content {
            case .pending(let echo):
                snapshot.kind = "pending"
                snapshot.pending = PendingSnapshot(echo)
            case .olderHistory(let older):
                snapshot.kind = "older"
                snapshot.older = OlderSnapshot(older)
            case .turnHeader(let header):
                snapshot.kind = "turn"
                snapshot.turn = TurnSnapshot(header)
            case .toolGroup(let group):
                snapshot.kind = "group"
                snapshot.group = GroupSnapshot(group)
            default:
                guard case .entry(let id) = row.id, let message = message(row, id: id.rawValue, chat) else { continue }
                snapshot.message = id.rawValue
                messages.append(message)
            }
            rows.append(snapshot)
        }
        return (rows, messages)
    }

    private func message(_ row: ChatRow, id: String, _ chat: BridgeChat) -> MessageSnapshot? {
        switch row.content {
        case .user(let user):
            var message = MessageSnapshot(id: id, role: "user", text: user.displayText)
            message.user = UserSnapshot(user)
            return message
        case .assistant(let source, let blocks):
            var message = MessageSnapshot(id: id, role: "assistant", text: ChatMarkdown.plainText(source))
            message.blocks = bridgeBlocks(source, blocks, chat)
            return message
        case .reasoning(let reasoning):
            var message = MessageSnapshot(id: id, role: "reasoning", text: reasoning.text)
            message.durationMs = reasoning.durationMilliseconds
            return message
        case .tool(let tool):
            var message = MessageSnapshot(id: id, role: "tool", text: tool.title)
            message.tool = ToolSnapshot(tool, diffs: row.precomputedInlineDiffs)
            return message
        case .plan(let plan, let blocks):
            var message = MessageSnapshot(id: id, role: "plan", text: ChatMarkdown.plainText(plan.text))
            message.blocks = bridgeBlocks(plan.text, blocks, chat)
            message.plan = PlanSnapshot(
                status: plan.status.rawValue, cardAnswer: plan.cardAnswer.map(ToolSnapshot.answer), note: plan.note)
            return message
        case .questions(let questions):
            var message = MessageSnapshot(
                id: id, role: "questions", text: questions.map(\.text).joined(separator: "\n\n"))
            message.questions = questions.map(QuestionSnapshot.init)
            return message
        case .notice(let notice):
            var message = MessageSnapshot(
                id: id, role: "notice", text: [notice.title, notice.detail].compactMap(\.self).joined(separator: "\n"))
            message.notice = NoticeSnapshot(
                kind: notice.kind.rawValue, title: notice.title, detail: notice.detail,
                command: notice.userCommandText, questions: notice.questions.map(QuestionSnapshot.init))
            return message
        case .divider(let divider):
            var message = MessageSnapshot(id: id, role: "divider", text: divider.detail ?? divider.kind.rawValue)
            message.divider = DividerSnapshot(kind: divider.kind.rawValue, detail: divider.detail)
            return message
        case .pending, .olderHistory, .turnHeader, .toolGroup:
            return nil
        }
    }

    private func bridgeBlocks(_ source: String, _ blocks: [ChatMarkdownBlock], _ chat: BridgeChat) -> [BridgeBlock] {
        if let cached = chat.blocks[source] { return cached }
        let converted = blocks.map(BridgeBlock.init)
        chat.blocks[source] = converted
        return converted
    }

    static func wireID(_ id: ChatRowID) -> String {
        switch id {
        case .entry(let entry): entry.rawValue
        case .pending(let uuid): "pending:\(uuid.uuidString)"
        case .olderHistory: "older"
        case .liveTurn: "turn:live"
        case .turn(let entry): "turn:\(entry.rawValue)"
        case .group(let entry): "group:\(entry.rawValue)"
        case .liveGroup(let entry): "liveGroup:\(entry.rawValue)"
        }
    }

    /// What ChatRowBuilder.spacing reads of a row, so the app spaces each
    /// row from the one shown above it, which depends on what is open.
    static func spacingKind(_ content: ChatRow.Content) -> String {
        switch content {
        case .user, .pending: "user"
        case .notice(let notice) where notice.userCommandText != nil: "user"
        case .notice(let notice) where notice.kind == .information: "information"
        case .tool, .reasoning, .toolGroup: "step"
        case .turnHeader: "turn"
        case .divider: "divider"
        case .olderHistory: "older"
        case .assistant, .plan, .questions, .notice: "text"
        }
    }

    // MARK: Wire types

    struct RowSnapshot: Encodable {
        let id: String
        var kind: String
        /// `user`, `information`, `step`, `turn`, `divider`, `older` or `text`.
        let spacing: String
        var parent: String?
        var nested: Bool?
        var muted: Bool?
        var message: String?
        var pending: PendingSnapshot?
        var older: OlderSnapshot?
        var turn: TurnSnapshot?
        var group: GroupSnapshot?
        /// What Copy and Select Text take (`ChatRow.copyText`).
        var copyText: String?
        /// The row selects its text in place, with Copy Message beside the
        /// selection's Copy; other rows with `copyText` offer Copy and Select Text.
        var selectsInPlace: Bool?
    }

    struct MessageSnapshot: Encodable {
        let id: String
        let role: String
        let text: String
        var blocks: [BridgeBlock]?
        var tool: ToolSnapshot?
        var user: UserSnapshot?
        var durationMs: Int?
        var plan: PlanSnapshot?
        var questions: [QuestionSnapshot]?
        var notice: NoticeSnapshot?
        var divider: DividerSnapshot?
    }

    struct UserSnapshot: Encodable {
        var command: String?
        var arguments: String?
        var shellCommand: String?
        var sender: String?
        var imageCount: Int?
        var attachments: [String]?
        var queued: Bool?

        init(_ user: ChatUserMessage) {
            command = user.command?.name
            arguments = user.command?.arguments
            shellCommand = user.queuedShellCommand
            sender = user.sender
            if user.imageCount > 0 { imageCount = user.imageCount }
            if !user.attachmentLabels.isEmpty { attachments = user.attachmentLabels }
            if user.delivery == .queued { queued = true }
        }
    }

    struct ToolSnapshot: Encodable {
        let name: String
        let kind: String
        let title: String
        let subtitle: String?
        let status: String
        let exitCode: Int?
        /// The start of the output, or all of it once read again.
        let output: String?
        var subtitleIsProse: Bool?
        var note: String?
        var diff: DiffStatsSnapshot?
        var cardAnswer: String?
        var notUpdating: Bool?
        var expandable: Bool
        var ran: Bool
        var outputTruncated: Bool?
        var imageCount: Int?
        /// `loading`, `read`, `failed` or `unavailable`, with `outputReadMessage`.
        var outputRead: String?
        var outputReadMessage: String?
        /// The transcript holds the output, so `chat.loadOutput` can read it.
        var readsOutput: Bool?
        var questions: [QuestionSnapshot]?
        var imagePath: String?
        var subagent: SubagentSnapshot?
        var showsDiffAsOutput: Bool?
        var files: [FileSnapshot]?
        var fileNotes: [String]?

        init(_ tool: ChatToolActivity, diffs: [String: ChatFileDiff]) {
            name = tool.name
            kind = tool.kind.rawValue
            title = tool.title
            subtitle = tool.subtitle
            status = tool.status.rawValue
            exitCode = tool.exitCode
            output = tool.preview?.text
            subtitleIsProse = tool.subtitleIsProse
            note = tool.note
            diff = tool.diff.map { DiffStatsSnapshot(added: $0.added, removed: $0.removed) }
            cardAnswer = tool.cardAnswer.map(Self.answer)
            if tool.isNotUpdating { notUpdating = true }
            expandable = tool.hasExpandableDetails
            ran = tool.ran
            if tool.preview?.isTruncated == true { outputTruncated = true }
            if let count = tool.preview?.imageCount, count > 0 { imageCount = count }
            switch tool.outputRead {
            case .loading?: outputRead = "loading"
            case .read?: outputRead = "read"
            case .failed(let message)?:
                outputRead = "failed"
                outputReadMessage = message
            case .unavailable(let message)?:
                outputRead = "unavailable"
                outputReadMessage = message
            case nil: break
            }
            if tool.output != nil { readsOutput = true }
            if !tool.questions.isEmpty { questions = tool.questions.map(QuestionSnapshot.init) }
            imagePath = tool.imagePath
            subagent = tool.subagentActivity.map(SubagentSnapshot.init)
            if tool.showsDiffAsOutput { showsDiffAsOutput = true }
            if let changes = tool.fileChanges {
                if let note = changes.soleNote {
                    fileNotes = [note]
                } else {
                    files = changes.files.map { file in
                        FileSnapshot(file, path: changes.displayPath(of: file), diff: diffs[file.path])
                    }
                    if !changes.notes.isEmpty { fileNotes = changes.notes }
                }
            }
        }

        static func answer(_ answer: ChatToolActivity.CardAnswer) -> String {
            switch answer {
            case .allowed: "allowed"
            case .stopped: "stopped"
            }
        }
    }

    struct DiffStatsSnapshot: Encodable {
        let added: Int
        let removed: Int
    }

    /// A changed file: what happened to it, its path, its line counts and
    /// the start of its diff (`ChatFileChanges.rowLimits`).
    struct FileSnapshot: Encodable {
        let path: String
        let label: String
        let added: Int
        let removed: Int
        var lines: [DiffLineSnapshot]?
        var hiddenLines: Int?

        init(_ file: ChatFileChange, path: String, diff: ChatFileDiff?) {
            self.path = path
            label = file.kind.localizedLabel
            added = file.added
            removed = file.removed
            guard let diff else { return }
            lines = diff.flatRows.map { row in
                switch row {
                case .gap(_, let count): DiffLineSnapshot(kind: "gap", text: "", count: count)
                case .line(let line):
                    DiffLineSnapshot(kind: Self.kind(line.kind), text: line.text, old: line.oldNumber, new: line.newNumber)
                }
            }
            if diff.hiddenLines > 0 { hiddenLines = diff.hiddenLines }
        }

        private static func kind(_ kind: DiffLine.Kind) -> String {
            switch kind {
            case .added: "added"
            case .removed: "removed"
            case .context: "context"
            }
        }
    }

    struct DiffLineSnapshot: Encodable {
        let kind: String
        let text: String
        var count: Int?
        var old: Int?
        var new: Int?
    }

    struct SubagentSnapshot: Encodable {
        /// "name · status · N events", as the row's title reads.
        let title: String
        let path: String?
        let history: [String]

        init(_ activity: ChatSubagentActivity) {
            let presentation = ChatSubagentPresentation(activity: activity)
            title = [presentation.name, presentation.status, presentation.eventCount].joined(separator: " · ")
            path = activity.agentPath
            history = presentation.history.map(\.label)
        }
    }

    struct QuestionSnapshot: Encodable {
        let header: String?
        let text: String
        let answer: String?
        let queuedAnswer: String?
        let skipped: Bool

        init(_ question: ChatQuestion) {
            header = question.header
            text = question.text
            answer = question.answer
            queuedAnswer = question.queuedAnswer
            skipped = question.isSkipped
        }
    }

    struct PlanSnapshot: Encodable {
        let status: String
        let cardAnswer: String?
        let note: String?
    }

    struct NoticeSnapshot: Encodable {
        let kind: String
        let title: String
        let detail: String?
        /// The command the user typed, shown as their message.
        let command: String?
        let questions: [QuestionSnapshot]
    }

    struct DividerSnapshot: Encodable {
        let kind: String
        let detail: String?
    }

    struct PendingSnapshot: Encodable {
        let text: String
        /// ChatPendingEcho.State: `sending`, `sent`, `queued`, `unconfirmed`,
        /// `outcomeUnknown`, `failed`, `notDelivered`, `discarded`,
        /// `refused` or `misdirected`; `detail` with `failed` and `refused`.
        let state: String
        var detail: String?

        init(_ echo: ChatPendingEcho) {
            text = echo.text
            switch echo.state {
            case .sending: state = "sending"
            case .sent: state = "sent"
            case .queued: state = "queued"
            case .unconfirmed: state = "unconfirmed"
            case .outcomeUnknown: state = "outcomeUnknown"
            case .failed(let reason):
                state = "failed"
                detail = reason
            case .notDelivered: state = "notDelivered"
            case .discarded: state = "discarded"
            case .refused(let refusal):
                state = "refused"
                detail = refusal
            case .misdirected: state = "misdirected"
            }
        }
    }

    struct OlderSnapshot: Encodable {
        /// `available`, `loading` or `failed` (with `message`).
        let state: String
        var message: String?

        init(_ older: ChatOlderHistory) {
            switch older {
            case .available, .reachedStart: state = "available"
            case .loading: state = "loading"
            case .failed(let message):
                state = "failed"
                self.message = message
            }
        }
    }

    struct TurnSnapshot: Encodable {
        /// `working` (since `since`, milliseconds since 1970) or `worked`
        /// (for `duration` seconds, absent when the records give none).
        let state: String
        var since: Double?
        var duration: Double?
        let steps: Int

        init(_ header: ChatTurnHeader) {
            steps = header.stepCount
            switch header.state {
            case .working(let start):
                state = "working"
                since = (start.timeIntervalSince1970 * 1_000).rounded()
            case .worked(let duration):
                state = "worked"
                self.duration = duration
            }
        }
    }

    struct GroupSnapshot: Encodable {
        let summary: String
        let kind: String
        let added: Int?
        let removed: Int?
        let failed: Int
        let running: Bool
        let calls: Int

        init(_ group: ChatToolGroup) {
            summary = group.summary
            kind = group.kind.rawValue
            added = group.added
            removed = group.removed
            failed = group.failed
            running = group.isRunning
            calls = group.calls
        }
    }
}

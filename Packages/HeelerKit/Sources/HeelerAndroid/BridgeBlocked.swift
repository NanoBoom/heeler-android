import Foundation
import HeelerCore
import HeelerChatCore
import HeelerDomain

/// The agent's open dialog as iOS's BlockedCardView lays it out (BRIDGE.md,
/// "Blocked card"): what it asks, its answers arranged as the card arranges
/// them, the field it offers, and a question form's questions, so the app
/// draws the card and answers it with `chat.act` and `chat.submitForm`.
extension HeelerBridge {
    func performBlockedCommand(_ command: String, _ data: Data, _ chat: BridgeChat) async throws {
        let blocked = chat.store.blocked
        guard case .card(let card) = blocked.content else {
            throw BridgeError(code: "refused", message: "the agent shows no dialog Chat can answer")
        }
        switch command {
        case "chat.act":
            let arguments = try BridgeWire.decode(ChatAct.self, from: data)
            await blocked.perform(try arguments.dialogAction(), shownCard: card)
        case "chat.submitForm":
            let arguments = try BridgeWire.decode(ChatSubmitForm.self, from: data)
            guard let form = QuestionForm(card: card), arguments.answers.count == form.questions.count else {
                throw BridgeError(code: "refused", message: "the dialog is not a question form with these questions")
            }
            await blocked.submit(try arguments.answers.map { try $0.answer() }, shownCard: card)
        default:
            throw BridgeError.unknownCommand(command)
        }
    }

    func blockedSnapshot(_ store: BlockedCardStore) -> BlockedSnapshot? {
        switch store.content {
        case .none, .unreadable:
            return nil
        case .card(let card):
            return BlockedSnapshot(card: card, store: store)
        case .generic(let excerpt):
            var snapshot = BlockedSnapshot(
                kind: "generic", title: excerpt.reason, body: excerpt.displayLines ?? [],
                options: excerpt.numbered.keys.sorted().compactMap { number in
                    excerpt.numbered[number].map {
                        OptionSnapshot(
                            ordinal: number, number: number, label: $0, detail: nil, role: "answer", focused: false)
                    }
                },
                multiSelect: false)
            snapshot.cardTitle = excerpt.reason
            snapshot.state = Self.progress(store.progress)
            snapshot.ready = store.progress == .ready
            snapshot.canStop = store.canStop
            snapshot.notice = store.notice
            snapshot.choices = ChoicesSnapshot(style: "list", rest: snapshot.options.map(\.ordinal))
            snapshot.stopTitle = String(localized: "Stop")
            return snapshot
        }
    }

    static func progress(_ progress: BlockedCardStore.Progress) -> String {
        switch progress {
        case .ready: "ready"
        case .acting: "acting"
        case .unconfirmed: "unconfirmed"
        }
    }

    // MARK: Wire types

    struct BlockedSnapshot: Encodable {
        let kind: String
        let title: String
        let body: [String]
        var options: [OptionSnapshot]
        let multiSelect: Bool
        /// The card's title, as iOS words it ("Question", "Bash command").
        var cardTitle = ""
        /// An SF Symbol name for what the dialog asks about.
        var symbol = "ellipsis.rectangle"
        /// "2 of 3": the page a dialog of several shows.
        var detail: String?
        /// Who asked, when a subagent did.
        var source: String?
        /// What the card shows above its answers, in order.
        var content: [PieceSnapshot] = []
        var choices: ChoicesSnapshot?
        /// What sends a multi-select page's answers: `Next` or `Submit`.
        var selectionTitle: String?
        var entry: EntrySnapshot?
        /// The program's note under the answers.
        var note: String?
        /// `ready`, `acting` (keys going out) or `unconfirmed` (only Stop acts).
        var state = "ready"
        /// Whether the answers can be given now.
        var ready = false
        var canStop = false
        /// Set when the card offers Esc itself, as what it is named.
        var stopTitle: String?
        /// Claude's `Chat about this`, apart from the answers.
        var aside: OptionSnapshot?
        /// Why the last answer did not go out, or what to do instead.
        var notice: String?
        var answersHeld = false
        var form: FormSnapshot?

        init(
            kind: String, title: String, body: [String], options: [OptionSnapshot], multiSelect: Bool
        ) {
            self.kind = kind
            self.title = title
            self.body = body
            self.options = options
            self.multiSelect = multiSelect
        }

        @MainActor
        init(card: BlockedCard, store: BlockedCardStore) {
            let dialog = card.dialog
            self.init(
                kind: dialog.kind.rawValue, title: dialog.title, body: dialog.body,
                options: dialog.options.map { OptionSnapshot($0, program: dialog.program) },
                multiSelect: dialog.isMultiSelect)
            cardTitle = dialog.cardTitle
            symbol = dialog.symbol
            detail = dialog.positionLabel ?? dialog.pageLabel
            if let suffix = dialog.sourceSuffix, !suffix.isEmpty {
                source = suffix.prefix(1).uppercased() + suffix.dropFirst()
            }
            content = Self.content(card)
            note = dialog.note
            state = HeelerBridge.progress(store.progress)
            ready = store.progress == .ready && (!dialog.program.pinsComposerToSession || (card.target != nil
                && ([.devinWorkspaceTrust, .droidWorkspaceTrust].contains(dialog.kind) || card.request?.callID != nil)))
            canStop = store.canStop
            notice = store.notice
            answersHeld = dialog.answersHeld
            aside = dialog.options.first { $0.role == .chat }.map { OptionSnapshot($0, program: dialog.program) }
            if let form = QuestionForm(card: card) {
                self.form = FormSnapshot(form: form, card: card, store: store)
                cardTitle = String(localized: "Question")
                stopTitle = dialog.stopTitle
                return
            }
            stopTitle = dialog.stopsFromCard || (dialog.canStop && store.progress == .unconfirmed)
                ? (dialog.stopsFromCard ? dialog.stopTitle : String(localized: "Stop")) : nil
            choices = Self.choices(dialog)
            if dialog.isMultiSelect || choices?.style == "previews" { selectionTitle = Self.selectionTitle(dialog) }
            if choices?.style == "previews", let preview = Self.preview(card) {
                content.append(.init(kind: "preview", text: preview))
            }
            entry = Self.entry(dialog)
        }

        /// iOS's `content`, for the dialogs of the programs Chat answers
        /// most; any other shows its lines.
        private static func content(_ card: BlockedCard) -> [PieceSnapshot] {
            let dialog = card.dialog
            let subject = dialog.subject
            let request = card.request
            var pieces: [PieceSnapshot] = []
            func text(_ value: String?) { if let value, !value.isEmpty { pieces.append(.init(kind: "text", text: value)) } }
            func code(_ value: String, command: Bool = false) {
                pieces.append(.init(kind: "code", text: value, command: command ? true : nil))
            }
            switch dialog.kind {
            case .claudeBash:
                text(request?.detail ?? subject.commandDescription)
                code(request?.summary ?? subject.command ?? "", command: true)
            case .codexExec:
                text(subject.reason)
                code(subject.command ?? request?.summary ?? "", command: true)
            case .claudeFileEdit, .claudeFileCreate:
                code(request?.summary ?? subject.filePath ?? "")
                if !subject.changeLines.isEmpty {
                    pieces.append(.init(
                        kind: "changes", lines: subject.changeLines, marks: dialog.kind == .claudeFileEdit))
                }
            case .claudeFileRead:
                code(request?.summary ?? subject.filePath ?? "")
            case .codexPatch:
                if let description = dialog.body.first(where: { $0.hasPrefix("Description:") }) {
                    text(description.dropFirst("Description:".count).trimmingCharacters(in: .whitespaces))
                }
                code(subject.destinations.joined(separator: "\n"))
            case .claudeFetch:
                code(request?.summary ?? subject.url ?? "")
                text(request?.detail ?? subject.prompt)
            case .claudePlan:
                let shown = dialog.body.filter {
                    !$0.hasPrefix("Claude has written up a plan") && $0 != "Would you like to proceed?"
                }
                let plan = BlockedRequestMatch.claudePlanText(call: request?.summary, shownRows: shown)
                pieces.append(.init(kind: "plan", text: plan, blocks: ChatMarkdown.blocks(from: plan).map(BridgeBlock.init)))
            case .devinPlan, .droidSpec, .droidSpecAutonomy, .droidSpecFeedback:
                let plan = request?.summary ?? dialog.body.joined(separator: "\n")
                pieces.append(.init(kind: "plan", text: plan, blocks: ChatMarkdown.blocks(from: plan).map(BridgeBlock.init)))
            case .claudeQuestion, .codexQuestion, .codexAsyncQuestion, .ompQuestion, .grokQuestion, .openCodeQuestion,
                .agyQuestion:
                var question = PieceSnapshot(kind: "question", text: subject.question ?? dialog.title)
                if let progress = dialog.progress, dialog.kind != .codexAsyncQuestion, dialog.questionPage == nil {
                    question.progress = progress
                }
                pieces.append(question)
            case .claudeQuestionReview, .ompQuestionReview:
                pieces.append(.init(
                    kind: "review",
                    review: subject.reviewAnswers.map { ReviewSnapshot(question: $0.question, answer: $0.answer) }))
            case .claudeWorkspaceTrust, .codexWorkspaceTrust, .agyWorkspaceTrust, .devinWorkspaceTrust,
                .droidWorkspaceTrust:
                code(subject.workspacePath ?? "")
                for line in dialog.body where line != subject.workspacePath {
                    if line == subject.workspaceRoot { code(line) } else { text(line) }
                }
            default:
                if let command = subject.command {
                    text(subject.commandDescription ?? subject.reason)
                    code(request?.summary ?? command, command: true)
                } else if let path = subject.filePath {
                    code(request?.summary ?? path)
                } else if !dialog.asksInTitle {
                    for line in dialog.body { text(line) }
                }
            }
            return pieces
        }

        /// iOS's `choices`: a multi-select page's check boxes; else the first
        /// plain way to go on leads, with the first decline beside it and
        /// the rest folded under More Options; else every answer as a row.
        private static func choices(_ dialog: BlockedDialog) -> ChoicesSnapshot {
            if dialog.kind == .claudeQuestion, dialog.subject.showsPreviews {
                return ChoicesSnapshot(
                    style: "previews", rest: dialog.options.filter { $0.role == .answer }.map(\.ordinal))
            }
            if dialog.isMultiSelect {
                return ChoicesSnapshot(
                    style: "check", rest: dialog.options.filter { $0.role == .answer }.map(\.ordinal),
                    checked: dialog.focus.checked.sorted())
            }
            let buttons = dialog.options.filter { ![.otherText, .next, .chat].contains($0.role) }
            let lead = buttons.first { [.approve, .trust, .submit].contains($0.role) }
            let decline = lead == nil ? nil : buttons.first { $0.role == .decline }
            let rest = buttons.filter { $0.ordinal != lead?.ordinal && $0.ordinal != decline?.ordinal }
            return ChoicesSnapshot(
                style: lead == nil ? "list" : "decision", lead: lead?.ordinal, decline: decline?.ordinal,
                rest: rest.map(\.ordinal))
        }

        /// The focused answer's preview, as the call spells it out, else as
        /// the screen's box shows it (iOS's `shownPreview`).
        private static func preview(_ card: BlockedCard) -> String? {
            let dialog = card.dialog
            guard let focused = dialog.options.first(where: { $0.isFocused && $0.role == .answer }) else { return nil }
            let shown = DialogRowScanner.comparable(dialog.subject.question ?? dialog.title)
            if let asked = card.request?.questions.first(where: { DialogRowScanner.comparable($0.text) == shown }) {
                let label = DialogRowScanner.comparable(focused.label)
                return asked.options.first { DialogRowScanner.comparable($0.label) == label }?.preview
            }
            let lines = dialog.subject.previewLines
            return lines.isEmpty ? nil : lines.joined(separator: "\n")
        }

        private static func selectionTitle(_ dialog: BlockedDialog) -> String {
            if let button = dialog.options.first(where: { $0.role == .next }) { return button.label }
            if [.claudeQuestion, .ompQuestion].contains(dialog.kind), dialog.subject.questionHeaders.count > 1 {
                return String(localized: "Next")
            }
            return dialog.questionPage.map { $0.index < $0.count } == true
                ? String(localized: "Next")
                : String(localized: "Submit", comment: "Sends the chosen answers on a question's last page")
        }

        /// iOS's `textEntry`: a note on Claude's permissions, the plan's
        /// feedback, a question's own answer.
        private static func entry(_ dialog: BlockedDialog) -> EntrySnapshot? {
            let field = dialog.options.last { $0.role == .otherText && $0.input != nil }
            switch dialog.kind {
            case .claudeBash, .claudeFileEdit, .claudeFileCreate, .claudeFileRead, .agyCommand:
                return EntrySnapshot(
                    kind: "note",
                    placeholder: String(localized: "Tell \(dialog.program.chatName) what to do"),
                    allow: dialog.options.first { $0.role == .approve }?.ordinal,
                    decline: dialog.options.first { $0.role == .decline }?.ordinal)
            case .claudePlan:
                guard let field else { return nil }
                let approves = field.detail?.hasPrefix("shift+tab to approve") == true
                return EntrySnapshot(
                    kind: "planFeedback", placeholder: field.label, ordinal: field.ordinal,
                    approvalLabel: approves ? dialog.options.first { $0.role != .otherText }?.label : nil)
            case .claudeQuestion where !dialog.subject.showsPreviews, .devinQuestion, .droidQuestion,
                .droidSpecFeedback:
                guard !dialog.isMultiSelect, let field = dialog.options.first(where: {
                    $0.role == .otherText && $0.input != nil
                }) else { return nil }
                return EntrySnapshot(
                    kind: "answer",
                    placeholder: dialog.kind == .devinQuestion ? String(localized: "Type your own answer") : field.label,
                    ordinal: field.ordinal)
            case .codexQuestion:
                guard let field = dialog.options.first(where: { $0.role == .otherText }) else { return nil }
                return EntrySnapshot(
                    kind: "codexOther", placeholder: String(localized: "Add details"), ordinal: field.ordinal,
                    approvalLabel: field.label)
            default:
                return nil
            }
        }
    }

    struct OptionSnapshot: Encodable {
        let ordinal: Int
        let number: Int?
        let label: String
        let detail: String?
        let role: String
        let focused: Bool
        var checked: Bool?
        /// A text field row's typed text or hint.
        var input: String?
        /// `destructive`, or `caution` with `caution` saying what else it does.
        var emphasis: String?
        var caution: String?

        init(ordinal: Int, number: Int?, label: String, detail: String?, role: String, focused: Bool) {
            self.ordinal = ordinal
            self.number = number
            self.label = label
            self.detail = detail
            self.role = role
            self.focused = focused
        }

        init(_ option: DialogOption, program: ChatProgram) {
            self.init(
                ordinal: option.ordinal, number: option.number, label: option.label, detail: option.detail,
                role: option.role.rawValue, focused: option.isFocused)
            checked = option.isChecked
            switch option.input {
            case .placeholder(let hint)?: input = hint
            case .text(let typed)?: input = typed
            case nil: break
            }
            switch option.role {
            case .decline, .exitProgram: emphasis = "destructive"
            case .approvePersistent:
                emphasis = "caution"
                caution = option.persistenceNote(program: program)
            case .approveModeSwitch:
                emphasis = "caution"
                caution = String(localized: "Switches the permission mode.")
            default: break
            }
        }
    }

    struct PieceSnapshot: Encodable {
        /// `text`, `code` (with `command` for a shell command), `changes`
        /// (`lines`, `marks`), `plan` (`text`, `blocks`), `question` (`text`,
        /// `progress`) or `review`.
        let kind: String
        var text: String?
        var command: Bool?
        var lines: [String]?
        var marks: Bool?
        var blocks: [BridgeBlock]?
        var progress: String?
        var review: [ReviewSnapshot]?
    }

    struct ReviewSnapshot: Encodable {
        let question: String
        let answer: String
    }

    struct ChoicesSnapshot: Encodable {
        /// `decision` (`lead` filled beside `decline`, `rest` under More
        /// Options), `list` (`rest` as rows), `check` (`rest` with check
        /// boxes, `checked` at first) or `previews` (`rest` with marks).
        let style: String
        var lead: Int?
        var decline: Int?
        var rest: [Int] = []
        var checked: [Int]?
    }

    struct EntrySnapshot: Encodable {
        /// `note` (Allow or Decline with Note: `allow`, `decline`),
        /// `planFeedback` (Send Back the option `ordinal`, and Approve with
        /// Note picking `approvalLabel` when set), `answer` (`ordinal`'s
        /// typed answer) or `codexOther` (`ordinal`, its label `approvalLabel`).
        let kind: String
        let placeholder: String
        var ordinal: Int?
        var allow: Int?
        var decline: Int?
        var approvalLabel: String?
    }

    /// Several questions answered on the card and sent together
    /// (QuestionFormCard).
    struct FormSnapshot: Encodable {
        let questions: [Question]
        /// Answers already checked in the terminal on the first page.
        let checked: [Int]
        let typed: [String]
        let skipsPageByPage: Bool
        let writesInWithSelection: Bool

        struct Question: Encodable {
            let header: String?
            let text: String
            let multiSelect: Bool
            let options: [Option]
            let hasPreviews: Bool
        }

        struct Option: Encodable {
            let label: String
            let detail: String?
            let preview: String?
        }

        @MainActor
        init(form: QuestionForm, card: BlockedCard, store: BlockedCardStore) {
            questions = form.questions.map { question in
                Question(
                    header: question.header, text: question.text, multiSelect: question.isMultiSelect,
                    options: question.options.map { Option(label: $0.label, detail: $0.detail, preview: $0.preview) },
                    hasPreviews: question.hasPreviews)
            }
            let shown = card.dialog.options.filter { $0.role == .answer }
            checked = shown.indices.filter { card.dialog.focus.checked.contains(shown[$0].ordinal) }
            typed = form.questions.indices.map { store.typedAnswer(field: $0, on: card) }
            skipsPageByPage = form.skipsPageByPage
            writesInWithSelection = form.writesInWithSelection
        }
    }

    private struct ChatAct: Decodable {
        let chat: Int
        let action: String
        let ordinal: Int?
        let text: String?
        let ordinals: [Int]?

        func dialogAction() throws -> DialogAction {
            switch (action, ordinal, text) {
            case ("choose", let ordinal?, _): return .choose(ordinal: ordinal)
            case ("amend", let ordinal?, let note?): return .amend(ordinal: ordinal, note: note)
            case ("respond", let ordinal?, let text?): return .respond(ordinal: ordinal, text: text)
            case ("approvePlan", _, let note?): return .approvePlan(note: note)
            case ("submitSelection", _, _): return .submitSelection(Set(ordinals ?? []), text: text)
            case ("dismiss", _, _): return .dismiss
            case ("focus", let ordinal?, _): return .focus(ordinal: ordinal)
            default: throw BridgeError.badArguments("no action \(action) with these arguments")
            }
        }
    }

    private struct ChatSubmitForm: Decodable {
        let chat: Int
        let answers: [Answer]

        /// One of `option` (an index into the question's options), `options`
        /// (with an optional `text`), `text`, or `skipped`.
        struct Answer: Decodable {
            let option: Int?
            let options: [Int]?
            let text: String?
            let skipped: Bool?

            func answer() throws -> QuestionFormAnswer {
                if let option { return .option(option) }
                if let options { return .options(Set(options), text: text) }
                if let text { return .text(text) }
                if skipped == true { return .skipped }
                throw BridgeError.badArguments("an answer needs option, options, text or skipped")
            }
        }
    }
}

// iOS's presentation of a dialog (BlockedCardView), off SwiftUI.
extension BlockedDialog {
    var pageLabel: String? {
        guard let page = questionPage, page.count > 1 else { return nil }
        return String(localized: "\(page.index) of \(page.count)")
    }

    var cardTitle: String {
        switch kind {
        case .claudeQuestion, .codexQuestion, .codexAsyncQuestion, .ompQuestion, .grokQuestion, .openCodeQuestion,
            .agyQuestion, .devinQuestion:
            String(localized: "Question")
        case .codexAsyncCollapsed: String(localized: "Questions")
        case .ompApproval: subject.toolName.map { String(localized: "Allow \($0)") } ?? String(localized: "Allow Tool")
        case .grokCancelTurn: String(localized: "Subagents Still Running")
        case .claudeQuestionReview: String(localized: "Review your answers")
        case .ompQuestionReview: String(localized: "Review answers")
        default: title.hasSuffix(":") ? String(title.dropLast()) : title
        }
    }

    var canStop: Bool {
        ![.codexAsyncQuestion, .grokQuestion, .grokCancelTurn, .grokFork, .agyWorkspaceTrust].contains(kind)
    }

    var stopsFromCard: Bool {
        canStop && !options.contains { [.decline, .exitProgram, .cancel].contains($0.role) }
    }

    var symbol: String {
        switch kind {
        case .claudeBash, .codexExec, .agyCommand: "terminal"
        case .claudeFileEdit, .claudeFileCreate, .codexPatch, .agyFileEdit, .agyFileCreate: "pencil"
        case .claudeFileRead: "doc.text"
        case .claudeFetch, .codexNetwork: "globe"
        case .claudePlan, .devinPlan, .droidSpec, .droidSpecAutonomy, .droidSpecFeedback: "list.bullet"
        case .claudeQuestion, .claudeQuestionReview, .codexQuestion, .codexAsyncCollapsed, .codexAsyncQuestion,
            .ompQuestion, .ompQuestionReview, .grokQuestion, .openCodeQuestion, .agyQuestion, .devinQuestion,
            .droidQuestion, .droidQuestionReview:
            "questionmark.circle"
        case .claudeWorkspaceTrust, .codexWorkspaceTrust, .agyWorkspaceTrust, .devinWorkspaceTrust,
            .droidWorkspaceTrust:
            "folder"
        case .grokCancelTurn, .grokFork: "arrow.triangle.branch"
        case .ompApproval, .grokPermission, .openCodePermission, .devinPermission, .droidPermission:
            subject.command != nil ? "terminal" : subject.filePath != nil ? "doc.text" : "hand.raised"
        }
    }

    var stopTitle: String {
        switch kind {
        case .claudeWorkspaceTrust: String(localized: "Exit Claude Code")
        case .codexWorkspaceTrust: options.first { $0.role == .decline }?.label ?? String(localized: "Quit Codex")
        case .ompApproval, .grokPermission: String(localized: "Deny")
        case .openCodePermission: String(localized: "Reject")
        case .openCodeQuestion: String(localized: "Dismiss")
        case .devinQuestion: String(localized: "Cancel Question")
        case .agyQuestion: String(localized: "Skip")
        default: String(localized: "Stop")
        }
    }
}

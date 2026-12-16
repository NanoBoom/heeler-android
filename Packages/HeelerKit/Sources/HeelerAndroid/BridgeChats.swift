import Foundation
import HeelerCore
import HeelerChatCore
import HeelerDomain

/// One open Chat: the agent's AgentChatStore and Composer, shown to one
/// viewer, as AgentChatSurfaceView holds them.
@MainActor
final class BridgeChat {
    let number: Int
    let agentID: ConsoleAgent.ID
    let program: ChatProgram
    let store: AgentChatStore
    let composer: AgentComposerStore
    let viewer = UUID()
    var watches: [any Resendable] = []
    /// Markdown blocks by source text; a snapshot rebuild parses only what is new.
    var blocks: [String: [HeelerBridge.BlockSnapshot]] = [:]

    init(number: Int, agentID: ConsoleAgent.ID, program: ChatProgram, store: AgentChatStore, composer: AgentComposerStore) {
        self.number = number
        self.agentID = agentID
        self.program = program
        self.store = store
        self.composer = composer
    }

    var rules: ChatSendRules { ChatSendRules(program: program, commands: []) }
}

/// Chat (BRIDGE.md, "Chat").
extension HeelerBridge {
    /// How many of the newest transcript entries a snapshot carries.
    static let chatWindow = 200

    func performChatCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        switch command {
        case "chat.open":
            let arguments = try BridgeWire.decode(ChatOpen.self, from: data)
            return BridgeWire.encode(ChatOpened(chat: try openChat(arguments, core)))
        case "chat.send":
            let arguments = try BridgeWire.decode(ChatSend.self, from: data)
            let outcome = try await sendMessage(arguments.text, in: try chat(arguments.chat), core)
            return BridgeWire.encode(SendOutcome(outcome: outcome))
        case "chat.loadOlder":
            try chat(try BridgeWire.decode(ChatReference.self, from: data).chat).store.loadOlder()
        case "chat.choose":
            let arguments = try BridgeWire.decode(ChatChoice.self, from: data)
            let chat = try chat(arguments.chat)
            switch chat.store.blocked.content {
            case .card(let card):
                await chat.store.blocked.perform(.choose(ordinal: arguments.ordinal), shownCard: card)
            case .generic(let excerpt) where excerpt.numbered[arguments.ordinal] != nil:
                await chat.store.blocked.press(number: arguments.ordinal)
            default:
                throw BridgeError(code: "refused", message: "the agent shows no dialog with that option")
            }
        case "chat.dismiss":
            let chat = try chat(try BridgeWire.decode(ChatReference.self, from: data).chat)
            if case .card(let card) = chat.store.blocked.content {
                await chat.store.blocked.perform(.dismiss, shownCard: card)
            } else {
                await chat.store.blocked.sendKeys(["Escape"])
            }
        case "chat.close":
            let chat = try chat(try BridgeWire.decode(ChatReference.self, from: data).chat)
            chats[chat.number] = nil
            for watch in chat.watches { dropWatch(watch) }
            chat.store.hide(chat.viewer)
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    private func openChat(_ arguments: ChatOpen, _ core: Core) throws -> Int {
        let host = try record(arguments.hostId, core)
        let console = core.console
        guard let agent = console.agents.first(where: { $0.hostID == host.id && $0.agent.paneID == arguments.paneId }) else {
            throw BridgeError.notFound("agent in pane \(arguments.paneId) on host \(arguments.hostId)")
        }
        guard let program = console.chatProgram(for: agent), let store = console.chatStore(for: agent, program: program)
        else {
            throw BridgeError(code: "refused", message: "Chat is not available for this agent")
        }
        let composer = console.composerSession(for: agent).composer
        let chat = BridgeChat(
            number: takeNumber(), agentID: agent.id, program: program, store: store, composer: composer)
        chats[chat.number] = chat
        composer.open()
        store.show(chat.viewer)
        // What the Chat view does after each Composer change: the store
        // matches sent messages against the transcript.
        chat.watches.append(
            watch({ composer.messages.map(\.id) }) { _ in
                store.updateSends(ChatComposerEchoes.sentMessages(composer.messages, rules: chat.rules))
            })
        chat.watches.append(feed { [weak self, weak chat] in
            guard let self, let chat else { return Data() }
            return self.chatSnapshot(chat, core)
        })
        return chat.number
    }

    private func chat(_ number: Int) throws -> BridgeChat {
        guard let chat = chats[number] else { throw BridgeError.notFound("chat \(number)") }
        return chat
    }

    // MARK: Sending

    private func sendMessage(_ text: String, in chat: BridgeChat, _ core: Core) async throws -> String {
        let composer = chat.composer
        composer.replaceDraft(with: text)
        guard composer.canSend else {
            throw BridgeError(code: "refused", message: "the message cannot be sent now")
        }
        switch await composer.send(policy: sendPolicy(chat, core)) {
        case .refused(let refusal):
            composer.replaceDraft(with: "")
            throw BridgeError(code: "refused", message: refusal.message)
        case .failed:
            let message = composer.messages.last.flatMap { message -> String? in
                if case .failed(let reason) = message.state { return reason }
                return nil
            }
            throw BridgeError(code: "failed", message: message ?? "the message was not delivered")
        case .ignored:
            throw BridgeError(code: "refused", message: "the message cannot be sent now")
        case .outcomeUnknown:
            return "unknown"
        case .deliveredViaPrompt, .deliveredViaAttach, .pressedKey, .submittedViaAttach:
            return "delivered"
        }
    }

    /// Chat's send policy as AgentChatSurfaceView builds it for a program
    /// without Droid or Amp specifics: refuse while Blocked, read the screen
    /// for an empty input box, paste, and check the transcript took it.
    private func sendPolicy(_ chat: BridgeChat, _ core: Core) -> ComposerDeliveryPolicy {
        let console = core.console, store = chat.store, composer = chat.composer
        let agentID = chat.agentID, rules = chat.rules
        let activity: @MainActor () -> ChatAgentActivity = {
            ChatAgentActivity(console.agents.first { $0.id == agentID }?.agent.status)
        }
        let readScreen: @MainActor () async throws -> ANSIScreen = {
            try await console.readAgentScreen(agentID.paneID, on: agentID.hostID)
        }
        var confirmSession: (@MainActor () async -> String?)?
        if store.confirmsSessionBeforeSend {
            confirmSession = { @MainActor in await store.confirmSessionBeforeSend(for: composer) }
        }
        let heldSession: @MainActor () -> String? = { store.sessionRefusalBeforeCheck() }
        let sendConcern: @MainActor (String, ANSIScreen) -> String? = { text, screen in
            store.sendConcern(for: text, after: screen)
        }
        let willReadScreen: @MainActor () -> Void = {
            store.updateSends(ChatComposerEchoes.sentMessages(composer.messages, rules: rules))
        }
        let conversation: @MainActor () -> Int = { store.followGeneration }
        let onScreenConfirmed: @MainActor (ANSIScreen) -> Void = { screen in store.inputBoxWasRead(screen) }
        let isAlreadyConfirmed: @MainActor () -> Bool = {
            guard let id = ComposerDeliveryVerificationContext.messageID else { return false }
            return composer.isMessageConfirmed(id) || store.isSendRecorded(id)
        }
        let pressKeys: @MainActor ([String], @escaping @Sendable (ANSIScreen) async -> Bool) async throws -> Void = {
            keys, stillShows in
            try await store.screenIO.type(.keys(keys), whileShowing: stillShows)
        }
        var policy = ComposerDeliveryPolicy.chat(
            rules: rules, activity: activity, readScreen: readScreen, confirmSession: confirmSession,
            heldSession: heldSession, sendConcern: sendConcern, willReadScreen: willReadScreen,
            conversation: conversation, parallelPreflight: true, onScreenConfirmed: onScreenConfirmed,
            isAlreadyConfirmed: isAlreadyConfirmed, confirmNotDeliveredDelay: DeliveryCheck.confirmNotDeliveredDelay,
            pressKeys: pressKeys)
        policy.sessionWrite = store.composerWriteCheck(for: composer)
        return policy
    }

    // MARK: Snapshot

    func chatSnapshot(_ chat: BridgeChat, _ core: Core) -> Data {
        let conversation = chat.store.conversation
        var snapshot = ChatSnapshot(
            chat: chat.number, hostId: chat.agentID.hostID.uuidString, paneId: chat.agentID.paneID,
            phase: "locating", title: conversation.transcript.title,
            modelLine: AgentSessionSettings(
                model: conversation.transcript.model, effort: conversation.transcript.effort
            ).modelLine,
            hasOlder: chat.store.canLoadOlder)
        switch conversation.phase {
        case .locating: snapshot.phase = "locating"
        case .following: snapshot.phase = "following"
        case .unavailable(let reason):
            snapshot.phase = "unavailable"
            snapshot.reason = reason.title
        }
        snapshot.messages = conversation.transcript.entries.suffix(Self.chatWindow).map { message($0, chat) }
        snapshot.blocked = blockedSnapshot(chat.store.blocked.content)
        snapshot.sending = chat.composer.messages.compactMap { message in
            guard chat.store.sendStatuses[message.id] != .recorded else { return nil }
            return SendingSnapshot(text: message.text, state: Self.deliveryState(message.state))
        }
        return BridgeWire.encode(Event(type: "chat", body: snapshot))
    }

    private func message(_ entry: ChatEntry, _ chat: BridgeChat) -> MessageSnapshot {
        let id = entry.id.rawValue
        switch entry.content {
        case .user(let user):
            return MessageSnapshot(id: id, role: "user", text: user.displayText)
        case .assistant(let assistant):
            return MessageSnapshot(
                id: id, role: "assistant", text: ChatMarkdown.plainText(assistant.text),
                blocks: blocks(assistant.text, chat))
        case .reasoning(let reasoning):
            return MessageSnapshot(id: id, role: "reasoning", text: reasoning.text)
        case .tool(let tool):
            return MessageSnapshot(
                id: id, role: "tool", text: tool.title,
                tool: ToolSnapshot(
                    name: tool.name, kind: tool.kind.rawValue, title: tool.title, subtitle: tool.subtitle,
                    status: tool.status.rawValue, exitCode: tool.exitCode, output: tool.preview?.text))
        case .plan(let plan):
            return MessageSnapshot(
                id: id, role: "plan", text: ChatMarkdown.plainText(plan.text), blocks: blocks(plan.text, chat))
        case .questions(let set):
            let text = set.questions.map { question in
                ([question.text] + question.options.map { "- " + $0.label }
                    + (question.answer.map { ["Answer: " + $0] } ?? [])).joined(separator: "\n")
            }.joined(separator: "\n\n")
            return MessageSnapshot(id: id, role: "questions", text: text)
        case .notice(let notice):
            return MessageSnapshot(
                id: id, role: "notice", text: [notice.title, notice.detail].compactMap(\.self).joined(separator: "\n"))
        case .divider(let divider):
            return MessageSnapshot(id: id, role: "divider", text: divider.detail ?? divider.kind.rawValue)
        }
    }

    private func blocks(_ source: String, _ chat: BridgeChat) -> [BlockSnapshot] {
        if let cached = chat.blocks[source] { return cached }
        let parsed = ChatMarkdown.blocks(from: source).map { block in
            var snapshot = BlockSnapshot(kind: "paragraph", text: block.text)
            switch block.kind {
            case .paragraph: break
            case .heading(let level):
                snapshot.kind = "heading"
                snapshot.level = level
            case .listItem:
                snapshot.kind = "listItem"
                snapshot.depth = block.listDepth
            case .code(let language):
                snapshot.kind = "code"
                snapshot.language = language
            case .table: snapshot.kind = "table"
            case .thematicBreak: snapshot.kind = "thematicBreak"
            case .html: snapshot.kind = "html"
            }
            if block.quoteDepth > 0 { snapshot.quoteDepth = block.quoteDepth }
            return snapshot
        }
        chat.blocks[source] = parsed
        return parsed
    }

    private func blockedSnapshot(_ content: BlockedCardStore.Content) -> BlockedSnapshot? {
        switch content {
        case .none, .unreadable:
            return nil
        case .card(let card):
            let dialog = card.dialog
            return BlockedSnapshot(
                kind: dialog.kind.rawValue, title: dialog.title, body: dialog.body,
                options: dialog.options.map { option in
                    OptionSnapshot(
                        ordinal: option.ordinal, number: option.number, label: option.label, detail: option.detail,
                        role: option.role.rawValue, focused: option.isFocused)
                },
                multiSelect: dialog.isMultiSelect)
        case .generic(let excerpt):
            return BlockedSnapshot(
                kind: "generic", title: excerpt.reason, body: excerpt.displayLines ?? [],
                options: excerpt.numbered.keys.sorted().compactMap { number in
                    excerpt.numbered[number].map {
                        OptionSnapshot(
                            ordinal: number, number: number, label: $0, detail: nil, role: "answer", focused: false)
                    }
                },
                multiSelect: false)
        }
    }

    private static func deliveryState(_ state: AgentComposerStore.DeliveryState) -> String {
        switch state {
        case .sending: "sending"
        case .delivered: "delivered"
        case .failed: "failed"
        case .undelivered: "undelivered"
        case .outcomeUnknown: "unknown"
        }
    }

    // MARK: Wire types

    private struct ChatOpen: Decodable {
        let hostId: String
        let paneId: String
    }

    private struct ChatOpened: Encodable {
        let chat: Int
    }

    private struct ChatReference: Decodable {
        let chat: Int
    }

    private struct ChatSend: Decodable {
        let chat: Int
        let text: String
    }

    private struct ChatChoice: Decodable {
        let chat: Int
        let ordinal: Int
    }

    private struct SendOutcome: Encodable {
        let outcome: String
    }

    private struct ChatSnapshot: Encodable {
        let chat: Int
        let hostId: String
        let paneId: String
        var phase: String
        var reason: String?
        let title: String?
        /// The model and effort of the newest reply, as iOS's header writes them.
        let modelLine: String?
        let hasOlder: Bool
        var messages: [MessageSnapshot] = []
        var blocked: BlockedSnapshot?
        var sending: [SendingSnapshot] = []

        func encode(to encoder: any Encoder) throws {
            var container = encoder.container(keyedBy: CodingKeys.self)
            try container.encode(chat, forKey: .chat)
            try container.encode(hostId, forKey: .hostId)
            try container.encode(paneId, forKey: .paneId)
            try container.encode(phase, forKey: .phase)
            try container.encodeIfPresent(reason, forKey: .reason)
            try container.encode(title, forKey: .title)
            try container.encodeIfPresent(modelLine, forKey: .modelLine)
            try container.encode(hasOlder, forKey: .hasOlder)
            try container.encode(messages, forKey: .messages)
            try container.encode(blocked, forKey: .blocked)
            try container.encode(sending, forKey: .sending)
        }

        private enum CodingKeys: String, CodingKey {
            case chat, hostId, paneId, phase, reason, title, modelLine, hasOlder, messages, blocked, sending
        }
    }

    private struct MessageSnapshot: Encodable {
        let id: String
        let role: String
        let text: String
        var blocks: [BlockSnapshot]?
        var tool: ToolSnapshot?
    }

    struct BlockSnapshot: Encodable {
        var kind: String
        let text: String
        var level: Int?
        var language: String?
        var depth: Int?
        var quoteDepth: Int?
    }

    private struct ToolSnapshot: Encodable {
        let name: String
        let kind: String
        let title: String
        let subtitle: String?
        let status: String
        let exitCode: Int?
        let output: String?
    }

    private struct BlockedSnapshot: Encodable {
        let kind: String
        let title: String
        let body: [String]
        let options: [OptionSnapshot]
        let multiSelect: Bool
    }

    private struct OptionSnapshot: Encodable {
        let ordinal: Int
        let number: Int?
        let label: String
        let detail: String?
        let role: String
        let focused: Bool
    }

    private struct SendingSnapshot: Encodable {
        let text: String
        let state: String
    }
}

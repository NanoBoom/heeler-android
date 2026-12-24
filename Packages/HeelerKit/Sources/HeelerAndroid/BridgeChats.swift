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
    /// How many of the newest entries the timeline shows; Load Earlier
    /// Messages raises it.
    var window = HeelerBridge.chatWindowStep
    /// How many entries the store holds, marked and merged.
    var entryCount = 0
    /// Feeds the store's timeline; `window` is not observed, so a change to
    /// it feeds the timeline again by hand.
    weak var timelineWatch: (any Resendable)?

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
            loadOlder(try chat(try BridgeWire.decode(ChatReference.self, from: data).chat))
        case "chat.loadOutput":
            let arguments = try BridgeWire.decode(ChatEntryReference.self, from: data)
            try chat(arguments.chat).store.loadOutput(ChatEntryID(arguments.id))
        case "chat.choose":
            let arguments = try BridgeWire.decode(ChatChoice.self, from: data)
            let chat = try chat(arguments.chat)
            switch chat.store.blocked.content {
            case .card(let card):
                await chat.store.blocked.perform(.choose(ordinal: arguments.ordinal), shownCard: card)
            case .generic(let excerpt) where excerpt.numbered[arguments.ordinal] != nil:
                await chat.store.blocked.press(number: arguments.ordinal)
            default:
                throw BridgeError(code: "refused", message: String(localized: "the agent shows no dialog with that option"))
            }
        case "chat.dismiss":
            let chat = try chat(try BridgeWire.decode(ChatReference.self, from: data).chat)
            if case .card(let card) = chat.store.blocked.content {
                await chat.store.blocked.perform(.dismiss, shownCard: card)
            } else {
                await chat.store.blocked.sendKeys(["Escape"])
            }
        case "chat.act", "chat.submitForm":
            try await performBlockedCommand(command, data, try chat(try BridgeWire.decode(ChatReference.self, from: data).chat))
        case "chat.close":
            let chat = try chat(try BridgeWire.decode(ChatReference.self, from: data).chat)
            chats[chat.number] = nil
            chat.store.onLiveDelta = nil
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
            throw BridgeError(code: "refused", message: String(localized: "Chat is not available for this agent"))
        }
        let composer = console.composerSession(for: agent).composer
        let chat = BridgeChat(
            number: takeNumber(), agentID: agent.id, program: program, store: store, composer: composer)
        let chatNumber = chat.number
        store.onLiveDelta = { [weak self] delta in
            self?.emit(.chatDelta(chatNumber, BridgeWire.encode(delta)))
        }
        chats[chat.number] = chat
        composer.open()
        store.show(chat.viewer)
        // What the Chat view does after each change to what was sent and
        // whether it was delivered: the store matches sent messages
        // against the transcript, and a delivered one stops showing as
        // pending once the transcript records it.
        chat.watches.append(
            watch({ ChatComposerEchoes.sentMessages(composer.messages, rules: chat.rules) }) { messages in
                store.updateSends(messages)
            })
        // What the Chat view does after each change to what its timeline
        // shows: the store's timeline builds its rows.
        let timeline = watch({ [weak self, weak chat] () -> TimelineFeed? in
            guard let self, let chat else { return nil }
            return self.timelineFeed(chat, core)
        }) { [weak self, weak chat] (feed: TimelineFeed?) in
            guard let self, let chat, let feed else { return }
            self.updateTimeline(chat, feed)
        }
        chat.timelineWatch = timeline
        chat.watches.append(timeline)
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
            throw BridgeError(code: "refused", message: String(localized: "the message cannot be sent now"))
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
            throw BridgeError(code: "failed", message: message ?? String(localized: "the message was not delivered"))
        case .ignored:
            throw BridgeError(code: "refused", message: String(localized: "the message cannot be sent now"))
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
        let settings = Self.headerSettings(
            program: chat.program, transcript: conversation.transcript, codex: chat.store.codexModelCatalog)
        var snapshot = ChatSnapshot(
            chat: chat.number, hostId: chat.agentID.hostID.uuidString, paneId: chat.agentID.paneID,
            phase: "locating", title: conversation.transcript.title,
            modelLine: settings.modelLine,
            hasOlder: false,
            isFromCache: conversation.isFromCache)
        if let mode = settings.notablePermissionMode {
            snapshot.permissionMode = mode
            snapshot.permissionTitle = AgentSessionSettings.permissionTitle(mode)
        }
        switch conversation.phase {
        case .locating: snapshot.phase = "locating"
        case .following: snapshot.phase = "following"
        case .unavailable(let reason):
            snapshot.phase = "unavailable"
            snapshot.reason = reason.title
        }
        (snapshot.rows, snapshot.messages) = timelineRows(chat)
        snapshot.hasOlder = snapshot.rows.contains { $0.older != nil && $0.older?.state != "loading" }
        snapshot.missingOutputText = missingOutputText(chat, core)
        snapshot.blocked = blockedSnapshot(chat.store.blocked)
        snapshot.sending = chat.composer.messages.compactMap { message in
            guard chat.store.sendStatuses[message.id] != .recorded else { return nil }
            return SendingSnapshot(text: message.text, state: Self.deliveryState(message.state))
        }
        return BridgeWire.encode(Event(type: "chat", body: snapshot))
    }

    /// The model and effort the iOS header shows (`sessionSettings`): the
    /// newest reply's model by its title in the program's catalog, and its
    /// effort only where the program offers that effort for that model.
    static func headerSettings(
        program: ChatProgram, transcript: ChatTranscript, codex: CodexModelCatalog
    ) -> AgentSessionSettings {
        var model = transcript.model
        let agy = AgyModelCatalog.defaultChoices
        if program == .agy, let raw = model, let choice = agy.first(where: { $0.id.caseInsensitiveCompare(raw) == .orderedSame }) {
            model = choice.title
        } else if program == .codex, let raw = model {
            model = codex.displayTitle(for: raw)
        }
        let recorded = transcript.effort.flatMap { $0.isEmpty ? nil : $0 }
        let allowed: [String] =
            switch program {
            case .claude: AgentSessionSettings.effortChoices
            case .agy:
                agy.first(where: { $0.matches(model: model) })?.efforts
                    ?? (recorded == nil ? [] : AgyModelCatalog.effortOrder)
            case .codex: codex.effortChoices(for: model)
            default: []
            }
        return AgentSessionSettings(
            model: model, permissionMode: transcript.permissionMode,
            effort: recorded.flatMap { allowed.contains($0) ? $0 : nil })
    }

    /// What an open tool row says while its output was never read (iOS's
    /// `missingOutputText`).
    private func missingOutputText(_ chat: BridgeChat, _ core: Core) -> String {
        guard core.console.hostStatuses[chat.agentID.hostID] == .connected else {
            return String(localized: "Output is available when connected.")
        }
        if case .unavailable = chat.store.conversation.phase { return ChatToolOutputFailure.gone.message }
        return String(localized: "Loading output…")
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

    private struct ChatEntryReference: Decodable {
        let chat: Int
        let id: String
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
        /// The status line's permission mode when it is not the default, and its title.
        var permissionMode: String?
        var permissionTitle: String?
        var hasOlder: Bool
        var isFromCache: Bool
        var rows: [RowSnapshot] = []
        var messages: [MessageSnapshot] = []
        var missingOutputText = ""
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
            try container.encodeIfPresent(permissionMode, forKey: .permissionMode)
            try container.encodeIfPresent(permissionTitle, forKey: .permissionTitle)
            try container.encode(hasOlder, forKey: .hasOlder)
            try container.encode(isFromCache, forKey: .isFromCache)
            try container.encode(rows, forKey: .rows)
            try container.encode(messages, forKey: .messages)
            try container.encode(missingOutputText, forKey: .missingOutputText)
            try container.encode(blocked, forKey: .blocked)
            try container.encode(sending, forKey: .sending)
        }

        private enum CodingKeys: String, CodingKey {
            case chat, hostId, paneId, phase, reason, title, modelLine, permissionMode, permissionTitle, hasOlder
            case isFromCache, rows, messages, missingOutputText
            case blocked, sending
        }
    }

    private struct SendingSnapshot: Encodable {
        let text: String
        let state: String
    }
}

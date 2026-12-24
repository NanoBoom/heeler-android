import Foundation
import HeelerChatCore
import HeelerCore
import HeelerDomain
import Testing
@testable import HeelerAndroid

@MainActor
struct BridgeChatDeltaTests {
    @Test func chatTimelineModelSkipsMarkdownBlockParsingWhenDisabled() async {
        let model = ChatTimelineModel(parsesMarkdownBlocks: false)
        #expect(!model.parsesMarkdownBlocks)
        let entry = ChatEntry(
            id: ChatEntryID("a1"),
            sourceOffset: 0,
            content: .assistant(ChatAssistantMessage(text: "# Hello **world**\n\n```swift\nlet x = 1\n```")))
        model.update(
            conversation: 1,
            input: ChatTimelineInput(entries: [entry]),
            isReady: true)
        await model.settled()
        let row = model.state.rows.first
        guard case .assistant(let source, let blocks)? = row?.content else {
            Issue.record("expected assistant row")
            return
        }
        #expect(source.contains("# Hello **world**"))
        #expect(blocks.isEmpty)
    }

    @Test func chatLiveDeltaEncodesCompactJson() throws {
        let delta = ChatLiveDelta(
            op: "handoff",
            rowId: "streaming:3:12",
            handoffTo: "text:uuid-1",
            seq: 42,
            text: nil,
            phase: "settling")
        let data = BridgeWire.encode(delta)
        let json = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        #expect(json["op"] as? String == "handoff")
        #expect(json["rowId"] as? String == "streaming:3:12")
        #expect(json["handoffTo"] as? String == "text:uuid-1")
        #expect(json["seq"] as? Int == 42)
        #expect(json["phase"] as? String == "settling")
    }

    @Test func bridgeOutputSupportsChatDeltaCase() {
        let payload = Data("{\"op\":\"append\"}".utf8)
        let output = HeelerBridge.Output.chatDelta(7, payload)
        if case .chatDelta(let id, let bytes) = output {
            #expect(id == 7)
            #expect(bytes == payload)
        } else {
            Issue.record("expected chatDelta output")
        }
    }
}

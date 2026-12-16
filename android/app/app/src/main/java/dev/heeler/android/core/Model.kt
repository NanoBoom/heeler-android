package dev.heeler.android.core

import org.json.JSONArray
import org.json.JSONObject

// The snapshots of BRIDGE.md, parsed once where they arrive. Unknown enum
// values map to a fallback so a newer library does not break the UI.

data class HostRecord(
    val hostId: String,
    val machine: String,
    val name: String,
    val displayName: String,
    val address: String,
    val port: Int,
    val username: String,
    val auth: Auth,
    val kind: String,
    val sessionName: String,
    val status: HostStatus,
    /** The Overlay Network the Host's route goes through; null for Direct. */
    val overlayNetworkId: String? = null,
    val networkName: String? = null,
)

enum class Auth(val wire: String) { PASSWORD("password"), DEVICE_KEY("deviceKey") }

data class HostStatus(
    val state: HostState,
    val attempt: Int?,
    val message: String?,
    val hostKey: HostKeyIssue?,
)

enum class HostState { CONNECTING, CONNECTED, RECONNECTING, FAILED, SUSPENDED, ENDED, IDLE }

data class HostKeyIssue(val known: String?, val presented: String)

/** The Hosts list's groups, in the order iOS lists them (HostHealthGroup). */
enum class HostGroup(val title: String) {
    CANNOT_CONNECT("Can't Connect"), TRYING("Trying"), CONNECTED("Connected"), NOT_CONNECTED("Not Connected")
}

/** How a connection reads at a glance (HostConnectionTone). */
enum class Tone { CONNECTED, PENDING, PAUSED, RECONNECTING, WARNING, UNAVAILABLE }

data class MachineServer(val hostId: String, val label: String, val tone: Tone, val offersRetry: Boolean, val isDialing: Boolean)

/** Sort Hosts: the [order] in use and the [orders] to pick from, each with its title. */
data class HostSort(val order: String, val orders: List<Pair<String, String>>)

/** A Hosts list row's chip: a Server's state, a muted count (no [tone]), or a Server [found] and off. */
data class ServerChip(val text: String, val tone: Tone?, val found: Boolean)

/** One figure of a Host's CPU, memory and disk line; [symbol] is its SF Symbol. */
data class HostMetric(val symbol: String, val text: String, val level: MetricLevel, val spoken: String)

enum class MetricLevel { NORMAL, HIGH, CRITICAL }

/**
 * One Host on the Hosts list: its records and the row the bridge computed
 * for it as iOS does (BRIDGE.md, `hosts`, `machines`).
 */
data class Machine(
    val records: List<HostRecord>,
    val name: String,
    val icon: String,
    val group: HostGroup,
    val tone: Tone,
    val subtitle: String?,
    val isProblem: Boolean,
    val trailing: String?,
    val servers: List<MachineServer>,
    val chips: List<ServerChip>,
    val metrics: List<HostMetric>,
) {
    val primary get() = records.first()
    val hostId get() = primary.hostId
    /** A record whose connection stopped at a changed or unknown host key. */
    val keyIssue: HostKeyIssue? get() = records.firstNotNullOfOrNull { it.status.hostKey }
}

data class Fingerprint(val host: String, val port: Int, val display: String, val printCommand: String)
data class FoundServer(
    val kind: String, val name: String, val running: Boolean, val version: String?,
    val checked: Boolean, val alreadyOn: Boolean,
)
data class MissingServer(val kind: String, val note: String?)
data class Failure(val summary: String, val message: String, val signInURL: String? = null)

enum class OnboardingStep { IDLE, CONNECTING, TRUST, DECLINED, SERVERS, FAILED, SAVED, CLOSED }

data class Onboarding(
    val step: OnboardingStep,
    val address: String?,
    val hostId: String?,
    val fingerprint: Fingerprint?,
    val servers: List<FoundServer>,
    val missing: List<MissingServer>,
    val failure: Failure?,
)

enum class AgentStatus { IDLE, WORKING, BLOCKED, DONE, ERROR, UNKNOWN }

/** A right-side entry of an agent's row (BRIDGE.md, `console`, `card`). */
data class CardTrailing(val kind: String, val text: String?, val parts: List<ChangesPart>)
data class ChangesPart(val text: String, val tone: String)
data class CardLine(val text: String, val trailing: List<CardTrailing>)

/** An agent's row as the iOS Agents list lays it out, computed by the bridge. */
data class AgentCard(val title: String, val qualifier: String?, val trailing: List<CardTrailing>, val lines: List<CardLine>)

/** The program's mark: a tinted template asset, or the monogram. */
data class AgentMark(val label: String, val monogram: String, val asset: String?, val tint: String?, val tintDark: String?)

data class Agent(
    val hostId: String,
    val paneId: String,
    val kind: String,
    val title: String,
    val name: String?,
    val status: AgentStatus,
    val workspace: String?,
    val workspaceId: String,
    val tab: String?,
    val cwd: String,
    val chat: Boolean,
    /** The iOS flat list's position across every Host. */
    val order: Int,
    val hostName: String,
    val card: AgentCard,
    /** The agent detail header's title, terminal and chat alike. */
    val detailTitle: String,
    val folder: String?,
    val mark: AgentMark,
    /** The status line's Git item, once the Checkout was read. */
    val git: GitItem?,
    /** The Checkout's totals, as the status line's right side shows them. */
    val changes: List<ChangesPart>,
    val menu: AgentMenu,
)

/** The branch (or the short commit, [detached]) and Tide's nonzero counts, "⇣1 ⇡2 ~1 +3 !4 ?2". */
data class GitItem(val branch: String, val detached: Boolean, val counts: List<String>)

/** A rename sheet's starting text and the hint under it. */
data class RenameOffer(val value: String, val hint: String?)

/** What the agent's "…" menu offers (BRIDGE.md, `console`, `menu`); null is not offered. */
data class AgentMenu(
    val copyPaneId: String?,
    val renameTab: RenameOffer?,
    val renameAgent: RenameOffer?,
    val renameWorkspace: RenameOffer?,
    val newAgent: Boolean,
    val close: String?,
    /** The list row's swipe button for [close]: "Close", or "Remove". */
    val swipeClose: String?,
)

/** The Agents list as the bridge lays it out (BRIDGE.md, `agentList`). */
data class AgentList(
    val mode: String,
    val modes: List<Pair<String, String>>,
    val isFiltered: Boolean,
    val hostChoices: List<FilterChoice>,
    val statusChoices: List<FilterChoice>,
    val items: List<ListItem>,
    val empty: ListEmpty?,
    val offersNew: Boolean,
)

/** A filter's choice: a Host (by one of its records) or a status. */
data class FilterChoice(val id: String, val title: String, val selected: Boolean)

data class ListEmpty(val title: String, val message: String?, val action: String?, val actionTitle: String?)

data class StatusPill(val status: AgentStatus, val text: String)

data class CheckoutHeading(val title: String, val detail: String?, val pending: Boolean, val symbol: String, val prominent: Boolean)

data class CheckoutLine(val symbol: String, val title: String, val detail: String?, val statuses: List<AgentStatus>)

/** One row of the Agents list; which fields are set depends on [kind]. */
data class ListItem(
    val kind: String,
    val hostId: String,
    val hostIds: List<String>,
    val paneId: String?,
    val workspaceId: String?,
    val row: AgentCard?,
    val heading: CheckoutHeading?,
    val card: String?,
    val first: Boolean,
    val last: Boolean,
    val rule: Boolean,
    val title: String?,
    val subtitle: String?,
    val icon: String?,
    val tone: Tone,
    val readiness: String?,
    val collapsed: Boolean,
    val count: Int,
    val pills: List<StatusPill>,
    val statuses: List<AgentStatus>,
    val checkouts: List<CheckoutLine>,
)

/** The Terminals list as the bridge lays it out (BRIDGE.md, `terminalList`). */
data class TerminalList(
    val mode: String,
    val modes: List<Pair<String, String>>,
    val isFiltered: Boolean,
    val hostChoices: List<FilterChoice>,
    val items: List<TerminalListItem>,
    val offersNew: Boolean,
)

/** A shell's row: [copyPaneId] and [closes] are what its screen's menu offers. */
data class ShellRow(
    val hostId: String, val paneId: String, val title: String, val subtitle: String, val command: String?,
    val copyPaneId: String?, val closes: Boolean,
    /** The row's context menu: its title, Copy Path's folder, New Terminal Here, Rename Tab, and the list's close. */
    val menuTitle: String = "",
    val cwd: String? = null,
    val newHere: Boolean = false,
    val renameTab: RenameOffer? = null,
    val close: CloseOffer? = null,
)

/** A close the list asks about first: the item's [title], then [question] and [message]. */
data class CloseOffer(val title: String, val question: String, val message: String)

/** A By Host header (`host`) or a workspace's header and card (`workspace`). */
data class TerminalListItem(
    val kind: String,
    val hostId: String,
    val workspaceId: String?,
    val title: String,
    val detail: String?,
    val icon: String?,
    val tone: Tone,
    val readiness: String?,
    val collapsed: Boolean,
    val count: String?,
    val running: String?,
    val nested: Boolean,
    val directory: String?,
    val newTerminal: Boolean,
    val terminals: List<ShellRow>,
)

/** iOS's New Terminal form, as NewTerminalStore holds it (BRIDGE.md, `newTerminal`). */
data class NewTerminalForm(
    val open: Boolean,
    val hosts: List<FormChoice>,
    val servers: List<FormChoice>,
    val workspaces: List<FormChoice>,
    val newWorkspace: Boolean,
    val directory: String,
    val offersWorkspaceName: Boolean,
    val offersTabName: Boolean,
    val canCreate: Boolean,
    val state: String,
    val failure: String?,
)

/** A picker's choice in the New Agent form. */
data class FormChoice(val id: String, val title: String, val detail: String?, val selected: Boolean)

/** iOS's New Agent form, as StartAgentStore holds it (BRIDGE.md, `newAgent`). */
data class NewAgentForm(
    val open: Boolean,
    val besideOrigin: String?,
    val hosts: List<FormChoice>,
    val servers: List<FormChoice>,
    val notice: Pair<String, String?>?,
    val workspaces: List<FormChoice>,
    val offersNewWorkspace: Boolean,
    val newWorkspace: Boolean,
    val directory: String,
    val offersWorkspaceName: Boolean,
    val offersWorktree: Boolean,
    val worktree: Boolean,
    val branch: String,
    val branchError: String?,
    val agentsState: String,
    val agentsMessage: String?,
    val kinds: List<FormChoice>,
    val agentsFooter: String?,
    val offersPrompt: Boolean,
    val promptError: String?,
    val defaultName: String?,
    val nameError: String?,
    val offersTabName: Boolean,
    val offersArguments: Boolean,
    val argumentsError: String?,
    val canStart: Boolean,
    val state: String,
    val failure: String?,
)

/** One chip of the agent switcher; [hidden] ones are outside the lists' Host filter. */
data class SwitcherChip(
    val hostId: String, val paneId: String, val title: String, val qualifier: String?,
    val status: AgentStatus, val pinned: Boolean, val hidden: Boolean,
)

data class Pane(
    val hostId: String,
    val paneId: String,
    val title: String,
    val workspace: String?,
    val workspaceId: String,
    val tab: String?,
    val cwd: String,
    val command: String?,
)

data class ConsoleHost(val hostId: String, val agents: List<Agent>, val terminals: List<Pane>, val latency: String? = null)

data class TerminalRow(val hostId: String, val paneId: String, val title: String, val subtitle: String, val command: String?)

/** A workspace's card on the Terminals list (iOS By Workspace). */
data class TerminalWorkspace(val hostId: String, val workspaceId: String, val title: String, val hostName: String, val terminals: List<TerminalRow>)

enum class TerminalStatus { WAITING_FOR_SIZE, CONNECTING, LIVE, RECONNECTING, RESTARTING, ENDED, FINISHED, STOPPED, CLOSED }

data class TerminalState(val terminal: Int, val status: TerminalStatus, val message: String?)

enum class ChatPhase { LOCATING, FOLLOWING, UNAVAILABLE }

enum class Role { USER, ASSISTANT, REASONING, TOOL, PLAN, QUESTIONS, NOTICE, DIVIDER }

/** One Markdown block as iOS's ChatMarkdownView draws it (BRIDGE.md, "Markdown"). */
data class Block(
    val kind: String, val text: String, val level: Int?, val language: String?,
    /** How many list items contain the block. */
    val depth: Int?, val quoteDepth: Int?,
    /** A list item's bullet, number or task box. */
    val marker: String?,
    val blankLineBefore: Boolean,
    /** Paragraphs, headings and list items, with their inline styles. */
    val runs: List<Run>?,
    val table: MarkdownTable?,
)

/** Text with one set of inline styles: `strong`, `emphasis`, `code`, `strikethrough`. */
data class Run(val text: String, val styles: Set<String>, val link: String?, val image: String?, val file: String?)

/** A GFM table: each column's alignment (`left`, `center`, `right`), then the header row and the body rows. */
data class MarkdownTable(val columns: List<String>, val rows: List<List<List<Run>>>)

/** A tool call as iOS's ChatToolRow reads it (BRIDGE.md, "Timeline"). */
data class Tool(
    val name: String, val kind: String, val title: String, val subtitle: String?,
    val status: String, val exitCode: Int?, val output: String?,
    val subtitleIsProse: Boolean, val note: String?, val added: Int?, val removed: Int?,
    val cardAnswer: String?, val notUpdating: Boolean, val expandable: Boolean, val ran: Boolean,
    val outputTruncated: Boolean, val imageCount: Int, val outputRead: String?, val outputReadMessage: String?,
    val readsOutput: Boolean, val questions: List<Question>, val imagePath: String?, val subagent: Subagent?,
    val showsDiffAsOutput: Boolean, val files: List<ChangedFile>, val fileNotes: List<String>,
)

data class Subagent(val title: String, val path: String?, val history: List<String>)

data class ChangedFile(val path: String, val label: String, val added: Int, val removed: Int, val lines: List<DiffLine>, val hiddenLines: Int)

/** `added`, `removed`, `context`, or `gap` (with [count] unchanged lines). */
data class DiffLine(val kind: String, val text: String, val count: Int, val old: Int?, val new: Int?)

data class Question(val header: String?, val text: String, val answer: String?, val queuedAnswer: String?, val skipped: Boolean)

data class UserInfo(
    val command: String?, val arguments: String?, val shellCommand: String?, val sender: String?,
    val imageCount: Int, val attachments: List<String>, val queued: Boolean,
)

data class PlanInfo(val status: String, val cardAnswer: String?, val note: String?)

data class NoticeInfo(val kind: String, val title: String, val detail: String?, val command: String?, val questions: List<Question>)

data class DividerInfo(val kind: String, val detail: String?)

data class Message(
    val id: String, val role: Role, val text: String, val blocks: List<Block>, val tool: Tool?,
    val user: UserInfo? = null, val durationMs: Int? = null, val plan: PlanInfo? = null,
    val questions: List<Question> = emptyList(), val notice: NoticeInfo? = null, val divider: DividerInfo? = null,
)

/** One row of the timeline as iOS folds it, every header open; [parent] is the header that hides it when closed. */
data class TimelineRow(
    val id: String, val kind: String, val spacing: String, val parent: String?, val nested: Boolean, val muted: Boolean,
    val message: String?, val pending: PendingEcho?, val older: OlderState?, val turn: TurnHeader?, val group: ToolGroup?,
    /** What Copy and Select Text take; [selectsInPlace] rows select their text where they are. */
    val copyText: String? = null, val selectsInPlace: Boolean = false,
)

data class PendingEcho(val text: String, val state: String, val detail: String?)
data class OlderState(val state: String, val message: String?)
data class TurnHeader(val state: String, val since: Long?, val duration: Double?, val steps: Int)
data class ToolGroup(
    val summary: String, val kind: String, val added: Int?, val removed: Int?,
    val failed: Int, val running: Boolean, val calls: Int,
)

data class BlockedOption(
    val ordinal: Int, val number: Int?, val label: String, val detail: String?,
    val role: String, val focused: Boolean,
    /** `destructive`, or `caution` with [caution] saying what else choosing it does. */
    val emphasis: String? = null, val caution: String? = null,
)

/** The agent's open dialog as iOS's BlockedCardView lays it out (BRIDGE.md, "Blocked card"). */
data class Blocked(
    val kind: String, val title: String, val body: List<String>, val options: List<BlockedOption>, val multiSelect: Boolean,
    val cardTitle: String = title, val symbol: String = "", val detail: String? = null, val source: String? = null,
    val content: List<CardPiece> = emptyList(), val choices: Choices? = null, val selectionTitle: String? = null,
    val entry: CardEntry? = null, val note: String? = null, val state: String = "ready", val ready: Boolean = true,
    val canStop: Boolean = true, val stopTitle: String? = null, val aside: BlockedOption? = null,
    val notice: String? = null, val answersHeld: Boolean = false, val form: QuestionFormSpec? = null,
)

data class CardPiece(
    val kind: String, val text: String?, val command: Boolean, val lines: List<String>, val marks: Boolean,
    val blocks: List<Block>, val progress: String?, val review: List<Pair<String, String>>,
)

/** `decision`, `list`, `check` or `previews` (BRIDGE.md). */
data class Choices(val style: String, val lead: Int?, val decline: Int?, val rest: List<Int>, val checked: List<Int>)

/** `note`, `planFeedback`, `answer` or `codexOther`. */
data class CardEntry(
    val kind: String, val placeholder: String, val ordinal: Int?, val allow: Int?, val decline: Int?, val approvalLabel: String?,
)

data class QuestionFormSpec(
    val questions: List<FormQuestion>, val checked: List<Int>, val typed: List<String>,
    val skipsPageByPage: Boolean, val writesInWithSelection: Boolean,
)

data class FormQuestion(val header: String?, val text: String, val multiSelect: Boolean, val options: List<FormOption>, val hasPreviews: Boolean)

data class FormOption(val label: String, val detail: String?, val preview: String?)

data class Sending(val text: String, val state: String)

data class ChatState(
    val chat: Int,
    val hostId: String,
    val paneId: String,
    val phase: ChatPhase,
    val reason: String?,
    val title: String?,
    /** The model and effort of the newest reply, as "Opus 5.5 · xhigh". */
    val modelLine: String?,
    /** The status line's permission mode when not the default ("acceptEdits"), and its title ("accept edits"). */
    val permissionMode: String?,
    val permissionTitle: String?,
    val hasOlder: Boolean,
    val rows: List<TimelineRow>,
    val messages: List<Message>,
    /** What an open tool row says while its output was never read. */
    val missingOutputText: String,
    val blocked: Blocked?,
    val sending: List<Sending>,
)

// Parsing.

/** A string field, or null when it is missing or JSON null. */
fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)
fun JSONObject.int(key: String): Int? = if (isNull(key)) null else optInt(key)
fun JSONObject.obj(key: String): JSONObject? = optJSONObject(key)
fun <T> JSONArray?.items(parse: (JSONObject) -> T): List<T> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it)?.let(parse) }
fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }

/** `connectedAgain` → CONNECTED_AGAIN, then the enum's entry or [fallback]. */
inline fun <reified E : Enum<E>> wireEnum(value: String?, fallback: E): E {
    val name = value?.replace(Regex("([a-z])([A-Z])"), "$1_$2")?.uppercase() ?: return fallback
    return enumValues<E>().firstOrNull { it.name == name } ?: fallback
}

object Parse {
    fun host(o: JSONObject) = HostRecord(
        hostId = o.getString("hostId"),
        machine = o.optString("machine"),
        name = o.optString("name"),
        displayName = o.optString("displayName"),
        address = o.optString("address"),
        port = o.optInt("port", 22),
        username = o.optString("username"),
        auth = if (o.optString("auth") == "deviceKey") Auth.DEVICE_KEY else Auth.PASSWORD,
        kind = o.optString("kind"),
        sessionName = o.optString("sessionName"),
        status = o.obj("status").let { s ->
            HostStatus(
                state = wireEnum(s?.str("state"), HostState.IDLE),
                attempt = s?.int("attempt"),
                message = s?.str("message"),
                hostKey = s?.obj("hostKey")?.let { HostKeyIssue(it.str("known"), it.optString("presented")) },
            )
        },
        overlayNetworkId = o.str("overlayNetworkId"),
        networkName = o.str("networkName"),
    )

    fun machine(o: JSONObject, records: Map<String, HostRecord>): Machine? {
        val members = o.optJSONArray("hostIds").strings().mapNotNull { records[it] }
        if (members.isEmpty()) return null
        return Machine(
            records = members,
            name = o.optString("name"),
            icon = o.optString("icon"),
            group = wireEnum(o.str("group"), HostGroup.TRYING),
            tone = wireEnum(o.str("tone"), Tone.PENDING),
            subtitle = o.str("subtitle"),
            isProblem = o.optBoolean("isProblem"),
            trailing = o.str("trailing"),
            servers = o.optJSONArray("servers").items {
                MachineServer(
                    it.optString("hostId"), it.optString("label"), wireEnum(it.str("tone"), Tone.PENDING),
                    it.optBoolean("offersRetry"), it.optBoolean("isDialing"),
                )
            },
            chips = o.optJSONArray("chips").items {
                ServerChip(it.optString("text"), it.str("tone")?.let { tone -> wireEnum(tone, Tone.PENDING) }, it.optBoolean("found"))
            },
            metrics = o.optJSONArray("metrics").items {
                HostMetric(it.optString("symbol"), it.optString("text"), wireEnum(it.str("level"), MetricLevel.NORMAL), it.optString("spoken"))
            },
        )
    }

    fun onboarding(o: JSONObject) = Onboarding(
        step = wireEnum(o.str("step"), OnboardingStep.IDLE),
        address = o.str("address"),
        hostId = o.str("hostId"),
        fingerprint = o.obj("fingerprint")?.let {
            Fingerprint(it.optString("host"), it.optInt("port"), it.optString("display"), it.optString("printCommand"))
        },
        servers = o.optJSONArray("servers").items {
            FoundServer(
                it.optString("kind"), it.optString("name"), it.optBoolean("running"), it.str("version"),
                it.optBoolean("checked"), it.optBoolean("alreadyOn"),
            )
        },
        missing = o.optJSONArray("missing").items { MissingServer(it.optString("kind"), it.str("note")) },
        failure = o.obj("failure")?.let { Failure(it.optString("summary"), it.optString("message"), it.str("signInURL")) },
    )

    fun consoleHost(o: JSONObject): ConsoleHost {
        val hostId = o.getString("hostId")
        return ConsoleHost(
            hostId = hostId,
            agents = o.optJSONArray("agents").items {
                Agent(
                    hostId = hostId,
                    paneId = it.optString("paneId"),
                    kind = it.optString("kind"),
                    title = it.optString("title"),
                    name = it.str("name"),
                    status = wireEnum(it.str("status"), AgentStatus.UNKNOWN),
                    workspace = it.str("workspace"),
                    workspaceId = it.optString("workspaceId"),
                    tab = it.str("tab"),
                    cwd = it.optString("cwd"),
                    chat = it.optBoolean("chat"),
                    order = it.optInt("order"),
                    hostName = it.optString("hostName"),
                    card = card(it.obj("card")),
                    detailTitle = it.str("detailTitle") ?: it.optString("title"),
                    folder = it.str("folder"),
                    mark = it.obj("mark").let { m ->
                        AgentMark(
                            m?.optString("label") ?: it.optString("kind"), m?.optString("monogram") ?: "?",
                            m?.str("asset"), m?.str("tint"), m?.str("tintDark"),
                        )
                    },
                    git = it.obj("git")?.let { g -> GitItem(g.optString("branch"), g.optBoolean("detached"), g.optJSONArray("counts").strings()) },
                    changes = it.optJSONArray("changes").items { p -> ChangesPart(p.optString("text"), p.optString("tone")) },
                    menu = menu(it.obj("menu")),
                )
            },
            terminals = o.optJSONArray("terminals").items {
                Pane(
                    hostId = hostId,
                    paneId = it.optString("paneId"),
                    title = it.optString("title"),
                    workspace = it.str("workspace"),
                    workspaceId = it.optString("workspaceId"),
                    tab = it.str("tab"),
                    cwd = it.optString("cwd"),
                    command = it.str("command"),
                )
            },
            latency = o.str("latency"),
        )
    }

    private fun rename(o: JSONObject?) = o?.let { RenameOffer(it.optString("value"), it.str("hint")) }

    private fun menu(o: JSONObject?) = AgentMenu(
        copyPaneId = o?.str("copyPaneId"),
        renameTab = rename(o?.obj("renameTab")),
        renameAgent = rename(o?.obj("renameAgent")),
        renameWorkspace = rename(o?.obj("renameWorkspace")),
        newAgent = o?.optBoolean("newAgent") == true,
        close = o?.str("close"),
        swipeClose = o?.str("swipeClose"),
    )

    private fun statuses(a: JSONArray?) = a.strings().map { wireEnum(it, AgentStatus.UNKNOWN) }

    private fun pills(a: JSONArray?) = a.items { StatusPill(wireEnum(it.str("status"), AgentStatus.UNKNOWN), it.optString("text")) }

    fun agentList(o: JSONObject): AgentList {
        val filter = o.obj("filter")
        return AgentList(
            mode = o.optString("mode", "flat"),
            modes = o.optJSONArray("modes").items { it.optString("mode") to it.optString("title") },
            isFiltered = filter?.optBoolean("isFiltered") == true,
            hostChoices = filter?.optJSONArray("hosts").items { FilterChoice(it.optString("hostId"), it.optString("name"), it.optBoolean("selected")) },
            statusChoices = filter?.optJSONArray("statuses").items { FilterChoice(it.optString("status"), it.optString("title"), it.optBoolean("selected")) },
            items = o.optJSONArray("items").items { i ->
                ListItem(
                    kind = i.optString("kind"),
                    hostId = i.optString("hostId"),
                    hostIds = i.optJSONArray("hostIds").strings(),
                    paneId = i.str("paneId"),
                    workspaceId = i.str("workspaceId"),
                    row = i.obj("row")?.let(::card),
                    heading = i.obj("heading")?.let {
                        CheckoutHeading(it.optString("title"), it.str("detail"), it.optBoolean("pending"), it.optString("symbol"), it.optBoolean("prominent"))
                    },
                    card = i.str("card"),
                    first = i.optBoolean("first"),
                    last = i.optBoolean("last"),
                    rule = i.optBoolean("rule"),
                    title = i.str("title"),
                    subtitle = i.str("subtitle"),
                    icon = i.str("icon"),
                    tone = wireEnum(i.str("tone"), Tone.CONNECTED),
                    readiness = i.str("readiness"),
                    collapsed = i.optBoolean("collapsed"),
                    count = i.optInt("count"),
                    pills = pills(i.optJSONArray("pills")),
                    statuses = statuses(i.optJSONArray("statuses")),
                    checkouts = i.optJSONArray("checkouts").items {
                        CheckoutLine(it.optString("symbol"), it.optString("title"), it.str("detail"), statuses(it.optJSONArray("statuses")))
                    },
                )
            },
            empty = o.obj("empty")?.let { ListEmpty(it.optString("title"), it.str("message"), it.str("action"), it.str("actionTitle")) },
            offersNew = o.optBoolean("offersNew"),
        )
    }

    private fun choices(a: JSONArray?) = a.items { FormChoice(it.optString("id"), it.optString("title"), it.str("detail"), it.optBoolean("selected")) }

    fun newAgent(o: JSONObject) = NewAgentForm(
        open = o.optBoolean("open"),
        besideOrigin = o.str("besideOrigin"),
        hosts = choices(o.optJSONArray("hosts")),
        servers = choices(o.optJSONArray("servers")),
        notice = o.obj("notice")?.let { it.optString("title") to it.str("message") },
        workspaces = choices(o.optJSONArray("workspaces")),
        offersNewWorkspace = o.optBoolean("offersNewWorkspace"),
        newWorkspace = o.optBoolean("newWorkspace"),
        directory = o.optString("directory"),
        offersWorkspaceName = o.optBoolean("offersWorkspaceName"),
        offersWorktree = o.optBoolean("offersWorktree"),
        worktree = o.optBoolean("worktree"),
        branch = o.optString("branch"),
        branchError = o.str("branchError"),
        agentsState = o.obj("agents")?.optString("state") ?: "idle",
        agentsMessage = o.obj("agents")?.str("message"),
        kinds = choices(o.optJSONArray("kinds")),
        agentsFooter = o.str("agentsFooter"),
        offersPrompt = o.optBoolean("offersPrompt"),
        promptError = o.str("promptError"),
        defaultName = o.str("defaultName"),
        nameError = o.str("nameError"),
        offersTabName = o.optBoolean("offersTabName"),
        offersArguments = o.optBoolean("offersArguments"),
        argumentsError = o.str("argumentsError"),
        canStart = o.optBoolean("canStart"),
        state = o.optString("state", "editing"),
        failure = o.str("failure"),
    )

    fun terminalList(o: JSONObject) = TerminalList(
        mode = o.optString("mode", "byWorkspace"),
        modes = o.optJSONArray("modes").items { it.optString("mode") to it.optString("title") },
        isFiltered = o.optBoolean("isFiltered"),
        hostChoices = o.optJSONArray("hosts").items { FilterChoice(it.optString("hostId"), it.optString("name"), it.optBoolean("selected")) },
        items = o.optJSONArray("items").items { i ->
            val hostId = i.optString("hostId")
            TerminalListItem(
                kind = i.optString("kind"), hostId = hostId, workspaceId = i.str("workspaceId"), title = i.optString("title"),
                detail = i.str("detail"), icon = i.str("icon"), tone = wireEnum(i.str("tone"), Tone.CONNECTED),
                readiness = i.str("readiness"), collapsed = i.optBoolean("collapsed"), count = i.str("count"),
                running = i.str("running"), nested = i.optBoolean("nested"), directory = i.str("directory"),
                newTerminal = i.optBoolean("newTerminal"),
                terminals = i.optJSONArray("terminals").items {
                    ShellRow(
                        hostId, it.optString("paneId"), it.optString("title"), it.optString("subtitle"), it.str("command"),
                        it.str("copyPaneId"), it.optBoolean("closes"),
                        menuTitle = it.optString("menuTitle"), cwd = it.str("cwd"), newHere = it.optBoolean("newHere"),
                        renameTab = rename(it.obj("renameTab")),
                        close = it.obj("close")?.let { c -> CloseOffer(c.optString("title"), c.optString("question"), c.optString("message")) },
                    )
                },
            )
        },
        offersNew = o.optBoolean("offersNew"),
    )

    fun newTerminal(o: JSONObject) = NewTerminalForm(
        open = o.optBoolean("open"),
        hosts = choices(o.optJSONArray("hosts")),
        servers = choices(o.optJSONArray("servers")),
        workspaces = choices(o.optJSONArray("workspaces")),
        newWorkspace = o.optBoolean("newWorkspace"),
        directory = o.optString("directory"),
        offersWorkspaceName = o.optBoolean("offersWorkspaceName"),
        offersTabName = o.optBoolean("offersTabName"),
        canCreate = o.optBoolean("canCreate"),
        state = o.optString("state", "editing"),
        failure = o.str("failure"),
    )

    fun switcherChip(o: JSONObject) = SwitcherChip(
        hostId = o.optString("hostId"), paneId = o.optString("paneId"), title = o.optString("title"),
        qualifier = o.str("qualifier"), status = wireEnum(o.str("status"), AgentStatus.UNKNOWN),
        pinned = o.optBoolean("pinned"), hidden = o.optBoolean("hidden"),
    )

    private fun trailing(a: org.json.JSONArray?) = a.items {
        CardTrailing(
            it.optString("kind"), it.str("text"),
            it.optJSONArray("parts").items { p -> ChangesPart(p.optString("text"), p.optString("tone")) },
        )
    }

    fun card(o: JSONObject?) = AgentCard(
        title = o?.optString("title").orEmpty(),
        qualifier = o?.str("qualifier"),
        trailing = trailing(o?.optJSONArray("trailing")),
        lines = o?.optJSONArray("lines").items { CardLine(it.optString("text"), trailing(it.optJSONArray("trailing"))) },
    )

    fun terminalWorkspace(o: JSONObject): TerminalWorkspace {
        val hostId = o.optString("hostId")
        return TerminalWorkspace(
            hostId = hostId,
            workspaceId = o.optString("workspaceId"),
            title = o.optString("title"),
            hostName = o.optString("hostName"),
            terminals = o.optJSONArray("terminals").items {
                TerminalRow(hostId, it.optString("paneId"), it.optString("title"), it.optString("subtitle"), it.str("command"))
            },
        )
    }

    fun terminal(o: JSONObject) = TerminalState(
        terminal = o.getInt("terminal"),
        status = wireEnum(o.str("status"), TerminalStatus.CONNECTING),
        message = o.str("message"),
    )

    private fun runs(a: JSONArray?) = a.items {
        Run(it.optString("text"), it.optJSONArray("styles").strings().toSet(), it.str("link"), it.str("image"), it.str("file"))
    }

    fun block(o: JSONObject) = Block(
        kind = o.optString("kind"), text = o.optString("text"), level = o.int("level"), language = o.str("language"),
        depth = o.int("depth"), quoteDepth = o.int("quoteDepth"), marker = o.str("marker"),
        blankLineBefore = o.optBoolean("blankLineBefore"),
        runs = o.optJSONArray("runs")?.let(::runs),
        table = o.obj("table")?.let { t ->
            val rows = t.optJSONArray("rows")
            MarkdownTable(
                columns = t.optJSONArray("columns").strings(),
                rows = if (rows == null) emptyList() else (0 until rows.length()).map { r ->
                    val cells = rows.optJSONArray(r)
                    if (cells == null) emptyList() else (0 until cells.length()).map { c -> runs(cells.optJSONArray(c)) }
                },
            )
        },
    )

    private fun question(o: JSONObject) = Question(
        o.str("header"), o.optString("text"), o.str("answer"), o.str("queuedAnswer"), o.optBoolean("skipped"),
    )

    private fun tool(o: JSONObject) = Tool(
        name = o.optString("name"), kind = o.optString("kind"), title = o.optString("title"), subtitle = o.str("subtitle"),
        status = o.optString("status"), exitCode = o.int("exitCode"), output = o.str("output"),
        subtitleIsProse = o.optBoolean("subtitleIsProse"), note = o.str("note"),
        added = o.obj("diff")?.optInt("added"), removed = o.obj("diff")?.optInt("removed"),
        cardAnswer = o.str("cardAnswer"), notUpdating = o.optBoolean("notUpdating"),
        expandable = o.optBoolean("expandable"), ran = o.optBoolean("ran", true),
        outputTruncated = o.optBoolean("outputTruncated"), imageCount = o.optInt("imageCount"),
        outputRead = o.str("outputRead"), outputReadMessage = o.str("outputReadMessage"),
        readsOutput = o.optBoolean("readsOutput"), questions = o.optJSONArray("questions").items(::question),
        imagePath = o.str("imagePath"),
        subagent = o.obj("subagent")?.let { Subagent(it.optString("title"), it.str("path"), it.optJSONArray("history").strings()) },
        showsDiffAsOutput = o.optBoolean("showsDiffAsOutput"),
        files = o.optJSONArray("files").items { f ->
            ChangedFile(
                f.optString("path"), f.optString("label"), f.optInt("added"), f.optInt("removed"),
                f.optJSONArray("lines").items { DiffLine(it.optString("kind"), it.optString("text"), it.optInt("count"), it.int("old"), it.int("new")) },
                f.optInt("hiddenLines"),
            )
        },
        fileNotes = o.optJSONArray("fileNotes").strings(),
    )

    private fun option(o: JSONObject) = BlockedOption(
        o.optInt("ordinal"), o.int("number"), o.optString("label"), o.str("detail"),
        o.optString("role"), o.optBoolean("focused"), o.str("emphasis"), o.str("caution"),
    )

    private fun ints(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optInt(it) }

    fun blocked(b: JSONObject) = Blocked(
        kind = b.optString("kind"), title = b.optString("title"), body = b.optJSONArray("body").strings(),
        options = b.optJSONArray("options").items(::option), multiSelect = b.optBoolean("multiSelect"),
        cardTitle = b.str("cardTitle") ?: b.optString("title"), symbol = b.optString("symbol"),
        detail = b.str("detail"), source = b.str("source"),
        content = b.optJSONArray("content").items { p ->
            CardPiece(
                p.optString("kind"), p.str("text"), p.optBoolean("command"), p.optJSONArray("lines").strings(),
                p.optBoolean("marks"), p.optJSONArray("blocks").items(::block), p.str("progress"),
                p.optJSONArray("review").items { it.optString("question") to it.optString("answer") },
            )
        },
        choices = b.obj("choices")?.let {
            Choices(it.optString("style"), it.int("lead"), it.int("decline"), ints(it.optJSONArray("rest")), ints(it.optJSONArray("checked")))
        },
        selectionTitle = b.str("selectionTitle"),
        entry = b.obj("entry")?.let {
            CardEntry(it.optString("kind"), it.optString("placeholder"), it.int("ordinal"), it.int("allow"), it.int("decline"), it.str("approvalLabel"))
        },
        note = b.str("note"), state = b.optString("state", "ready"), ready = b.optBoolean("ready", true),
        canStop = b.optBoolean("canStop", true), stopTitle = b.str("stopTitle"), aside = b.obj("aside")?.let(::option),
        notice = b.str("notice"), answersHeld = b.optBoolean("answersHeld"),
        form = b.obj("form")?.let { f ->
            QuestionFormSpec(
                questions = f.optJSONArray("questions").items { q ->
                    FormQuestion(
                        q.str("header"), q.optString("text"), q.optBoolean("multiSelect"),
                        q.optJSONArray("options").items { FormOption(it.optString("label"), it.str("detail"), it.str("preview")) },
                        q.optBoolean("hasPreviews"),
                    )
                },
                checked = ints(f.optJSONArray("checked")), typed = f.optJSONArray("typed").strings(),
                skipsPageByPage = f.optBoolean("skipsPageByPage"), writesInWithSelection = f.optBoolean("writesInWithSelection"),
            )
        },
    )

    fun chat(o: JSONObject) = ChatState(
        chat = o.getInt("chat"),
        hostId = o.optString("hostId"),
        paneId = o.optString("paneId"),
        phase = wireEnum(o.str("phase"), ChatPhase.LOCATING),
        reason = o.str("reason"),
        title = o.str("title"),
        modelLine = o.str("modelLine"),
        permissionMode = o.str("permissionMode"),
        permissionTitle = o.str("permissionTitle"),
        hasOlder = o.optBoolean("hasOlder"),
        messages = o.optJSONArray("messages").items { m ->
            Message(
                id = m.optString("id"),
                role = wireEnum(m.str("role"), Role.NOTICE),
                text = m.optString("text"),
                blocks = m.optJSONArray("blocks").items(::block),
                tool = m.obj("tool")?.let(::tool),
                user = m.obj("user")?.let {
                    UserInfo(
                        it.str("command"), it.str("arguments"), it.str("shellCommand"), it.str("sender"),
                        it.optInt("imageCount"), it.optJSONArray("attachments").strings(), it.optBoolean("queued"),
                    )
                },
                durationMs = m.int("durationMs"),
                plan = m.obj("plan")?.let { PlanInfo(it.optString("status"), it.str("cardAnswer"), it.str("note")) },
                questions = m.optJSONArray("questions").items(::question),
                notice = m.obj("notice")?.let {
                    NoticeInfo(
                        it.optString("kind"), it.optString("title"), it.str("detail"), it.str("command"),
                        it.optJSONArray("questions").items(::question),
                    )
                },
                divider = m.obj("divider")?.let { DividerInfo(it.optString("kind"), it.str("detail")) },
            )
        },
        rows = o.optJSONArray("rows").items { r ->
            TimelineRow(
                id = r.optString("id"), kind = r.optString("kind"), spacing = r.optString("spacing"),
                parent = r.str("parent"), nested = r.optBoolean("nested"), muted = r.optBoolean("muted"),
                message = r.str("message"),
                pending = r.obj("pending")?.let { PendingEcho(it.optString("text"), it.optString("state"), it.str("detail")) },
                older = r.obj("older")?.let { OlderState(it.optString("state"), it.str("message")) },
                turn = r.obj("turn")?.let {
                    TurnHeader(
                        it.optString("state"), if (it.isNull("since")) null else it.optDouble("since").toLong(),
                        if (it.isNull("duration")) null else it.optDouble("duration"), it.optInt("steps"),
                    )
                },
                group = r.obj("group")?.let {
                    ToolGroup(
                        it.optString("summary"), it.optString("kind"), it.int("added"), it.int("removed"),
                        it.optInt("failed"), it.optBoolean("running"), it.optInt("calls"),
                    )
                },
                copyText = r.str("copyText"),
                selectsInPlace = r.optBoolean("selectsInPlace"),
            )
        },
        missingOutputText = o.optString("missingOutputText"),
        blocked = o.obj("blocked")?.let(::blocked),
        sending = o.optJSONArray("sending").items { Sending(it.optString("text"), it.optString("state")) },
    )
}

package dev.heeler.android.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.Blocked
import dev.heeler.android.core.BlockedOption
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.CardEntry
import dev.heeler.android.core.CardPiece
import dev.heeler.android.core.QuestionFormSpec
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// The agent's open dialog in the composer's place, as iOS's BlockedCardView
// and QuestionFormCard lay it out: what it asks, its decision (the way on
// filled beside the way out, the rest under More Options), a question's
// answers as one list, the field it takes, and Stop.

private val cardShape = RoundedCornerShape(14.dp)
private val rowInset = 14.dp

/** The yellow of a row's line about what else it does (AgentStatusPalette.yellowInk). */
private val IosColors.caution get() = if (dark) Color(0xFFF9E2AF) else Color(0xFF9F5300)

/** A control on a card: the answers' list, fields and quiet buttons (ThemeVeil.control). */
private val IosColors.control get() = label.copy(alpha = 0.08f)

/** Sends an answer and shows why it was refused. */
private class CardActions(val chat: Int, val scope: kotlinx.coroutines.CoroutineScope, val onFailure: (String?) -> Unit) {
    fun send(cmd: String, args: JSONObject) {
        onFailure(null)
        scope.launch {
            try {
                AppState.request(cmd, args.put("chat", chat))
            } catch (error: BridgeException) {
                onFailure(error.message)
            }
        }
    }

    fun act(action: String, ordinal: Int? = null, text: String? = null, ordinals: Collection<Int>? = null) {
        val args = JSONObject().put("action", action)
        ordinal?.let { args.put("ordinal", it) }
        text?.let { args.put("text", it) }
        ordinals?.let { args.put("ordinals", JSONArray(it.sorted())) }
        send("chat.act", args)
    }
}

@Composable
fun BlockedCard(chat: Int, blocked: Blocked, chrome: CardChrome? = null) {
    val scope = rememberCoroutineScope()
    var failure by remember(blocked) { mutableStateOf<String?>(null) }
    val actions = remember(chat, scope) { CardActions(chat, scope) { failure = it } }
    ComposerCard(Modifier.testTag("blocked-card"), chrome) {
        Column(Modifier.fillMaxWidth().padding(14.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val form = blocked.form
            if (form != null) FormCard(blocked, form, actions) else DialogCard(blocked, actions)
            failure?.let { Text(it, color = LocalIos.current.errorInk, style = IosType.footnote) }
        }
    }
}

@Composable
private fun CardHeader(symbol: String, title: String, detail: String?, acting: Boolean) {
    val ios = LocalIos.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(symbolIcon(symbol), null, Modifier.size(18.dp), tint = ios.secondaryLabel)
        Text(title, style = IosType.headline, color = ios.label, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
        detail?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
        if (acting) CircularProgressIndicator(Modifier.size(14.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
        Spacer(Modifier.weight(0.001f))
    }
}

/** BlockedDialog.symbol's SF Symbols, as their nearest Material icons. */
private fun symbolIcon(symbol: String): ImageVector = when (symbol) {
    "terminal" -> Icons.Default.Terminal
    "pencil" -> Icons.Default.Edit
    "doc.text" -> Icons.Default.Description
    "globe" -> Icons.Default.Language
    "list.bullet" -> Icons.AutoMirrored.Filled.List
    "questionmark.circle" -> Icons.Default.HelpOutline
    "folder" -> Icons.Default.Folder
    "hand.raised" -> Icons.Default.PanTool
    else -> Icons.Default.Warning
}

@Composable
private fun DialogCard(blocked: Blocked, actions: CardActions) {
    val ios = LocalIos.current
    val options = blocked.options.associateBy { it.ordinal }
    var addingNote by remember(blocked.kind, blocked.title) { mutableStateOf(false) }
    val enabled = blocked.ready
    CardHeader(blocked.symbol, blocked.cardTitle, blocked.detail, blocked.state == "acting")
    Column(
        Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()).alpha(if (enabled) 1f else 0.45f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        blocked.source?.let { Text(it, style = IosType.footnote, fontWeight = FontWeight.Medium, color = ios.secondaryLabel) }
        blocked.content.filter { it.kind != "preview" }.forEach { Piece(it) }
        if (!addingNote) Choices(blocked, options, enabled, actions)
        blocked.note?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
    }
    blocked.entry?.let { entry -> Entry(entry, enabled, addingNote, { addingNote = it }, actions) }
    CardFooter(blocked.notice, blocked.stopTitle, enabled, blocked.canStop, { actions.act("dismiss") }, blocked.aside) {
        blocked.aside?.let { actions.act("choose", it.ordinal) }
    }
}

/** What the card shows above its answers (BlockedCardText, BlockedCodeBox, BlockedChangeBox, BlockedPlanBox). */
@Composable
private fun Piece(piece: CardPiece) {
    val ios = LocalIos.current
    when (piece.kind) {
        "code" -> Text(
            (if (piece.command) "$ " else "") + piece.text.orEmpty(), style = IosType.footnote, fontFamily = FontFamily.Monospace,
            color = Color(0xFFE6E6E6), maxLines = 6,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141414)).padding(horizontal = 12.dp, vertical = 8.dp),
        )
        "changes" -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141414)).horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
        ) {
            piece.lines.forEach { line ->
                val mark = Regex("^\\s*\\d*\\s*([+-])").find(line)?.groupValues?.get(1)
                val fill = when {
                    !piece.marks -> Color.Transparent
                    mark == "+" -> ios.green.copy(alpha = 0.22f)
                    mark == "-" -> ios.red.copy(alpha = 0.22f)
                    else -> Color.Transparent
                }
                Text(line, style = IosType.caption, fontFamily = FontFamily.Monospace, color = Color(0xFFE6E6E6), softWrap = false,
                    modifier = Modifier.background(fill).padding(horizontal = 12.dp))
            }
        }
        "plan" -> Box(Modifier.fillMaxWidth().clip(cardShape).background(ios.control).padding(horizontal = rowInset, vertical = 12.dp)) {
            if (piece.blocks.isNotEmpty()) MarkdownView(piece.blocks) else Text(piece.text.orEmpty(), style = IosType.body, color = ios.label)
        }
        "question" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            piece.progress?.let { Text(it, style = IosType.caption, fontWeight = FontWeight.Medium, color = ios.secondaryLabel) }
            Text(piece.text.orEmpty(), style = IosType.body, fontWeight = FontWeight.SemiBold, color = ios.label)
        }
        "review" -> Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            piece.review.forEachIndexed { index, (question, answer) ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(question, style = IosType.footnote, color = ios.secondaryLabel)
                    if (answer.isEmpty()) Text("Not answered", style = IosType.body, color = ios.secondaryLabel)
                    else Text(answer, style = IosType.body, color = ios.label)
                }
            }
        }
        else -> Text(piece.text.orEmpty(), style = IosType.subheadline, color = ios.secondaryLabel)
    }
}

@Composable
private fun Choices(blocked: Blocked, options: Map<Int, BlockedOption>, enabled: Boolean, actions: CardActions) {
    val choices = blocked.choices ?: return
    val live = enabled && !blocked.answersHeld
    when (choices.style) {
        "check" -> {
            var selection by remember(blocked.kind, blocked.title, choices.checked) { mutableStateOf(choices.checked.toSet()) }
            OptionGroup {
                choices.rest.mapNotNull(options::get).forEachIndexed { index, option ->
                    OptionRow(option.label, option.detail, divided = index > 0, mark = Mark.Check(option.ordinal in selection), enabled = live) {
                        selection = if (option.ordinal in selection) selection - option.ordinal else selection + option.ordinal
                    }
                }
            }
            PrimaryButton(blocked.selectionTitle ?: "Submit", enabled = live && selection.isNotEmpty()) {
                actions.act("submitSelection", ordinals = selection)
            }
        }
        "decision" -> {
            val lead = choices.lead?.let(options::get)
            val decline = choices.decline?.let(options::get)
            if (lead != null) Decision(lead, decline, live, actions)
            MoreOptions(choices.rest.mapNotNull(options::get), live, actions)
        }
        "previews" -> {
            // Choosing shows an answer's preview, as the terminal's focus
            // does; the button gives the one shown.
            val rows = choices.rest.mapNotNull(options::get)
            OptionGroup {
                rows.forEachIndexed { index, option ->
                    OptionRow(option.label, option.detail, divided = index > 0, mark = Mark.Choice(option.focused), enabled = live) {
                        if (!option.focused) actions.act("focus", option.ordinal)
                    }
                }
            }
            blocked.content.firstOrNull { it.kind == "preview" }?.text?.let { PreviewBox(it) }
            val focused = rows.firstOrNull { it.focused }
            PrimaryButton(blocked.selectionTitle ?: "Submit", enabled = live && focused != null) {
                focused?.let { actions.act("choose", it.ordinal) }
            }
        }
        else -> {
            val rows = choices.rest.mapNotNull(options::get)
            if (rows.isNotEmpty()) OptionGroup {
                rows.forEachIndexed { index, option ->
                    OptionRow(
                        option.label, option.detail, divided = index > 0, emphasis = option.emphasis, caution = option.caution,
                        enabled = live,
                    ) { actions.act("choose", option.ordinal) }
                }
            }
        }
    }
}

/** The card's one decision: the way out at its label's width, the way on filled and taking the rest; stacked, way on first, when too long. */
@Composable
private fun Decision(lead: BlockedOption, decline: BlockedOption?, enabled: Boolean, actions: CardActions) {
    val stacked = decline != null && (lead.label.length + decline.label.length > 30 || lead.detail != null || decline.detail != null)
    val leadButton: @Composable (Modifier) -> Unit = { modifier ->
        CardButton(lead.label, Tone.Filled, enabled, modifier.testTag("blocked-lead"), detail = lead.detail) { actions.act("choose", lead.ordinal) }
    }
    val declineButton: @Composable (Modifier) -> Unit = { modifier ->
        decline?.let { CardButton(it.label, Tone.Destructive, enabled, modifier, detail = it.detail) { actions.act("choose", it.ordinal) } }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            leadButton(Modifier.fillMaxWidth())
            declineButton(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            declineButton(Modifier)
            leadButton(Modifier.weight(1f))
        }
    }
}

/** The answers past the decision, folded under one row until asked for (moreAnswers). */
@Composable
private fun MoreOptions(options: List<BlockedOption>, enabled: Boolean, actions: CardActions) {
    if (options.isEmpty()) return
    val ios = LocalIos.current
    var open by remember(options) { mutableStateOf(false) }
    OptionGroup {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = !open }.padding(horizontal = rowInset).testTag("more-options"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("More Options", style = IosType.callout, color = ios.secondaryLabel, modifier = Modifier.weight(1f))
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp).rotate(if (open) 180f else 0f), tint = ios.secondaryLabel)
        }
        if (open) options.forEach { option ->
            OptionRow(option.label, option.detail, divided = true, emphasis = option.emphasis, caution = option.caution, enabled = enabled) {
                actions.act("choose", option.ordinal)
            }
        }
    }
}

private sealed interface Mark {
    data object None : Mark
    data class Choice(val on: Boolean) : Mark
    data class Check(val on: Boolean) : Mark
}

@Composable
private fun OptionGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(cardShape).background(LocalIos.current.control), content = content)
}

/** One answer in the list (BlockedOptionRow): its mark, label, detail and what else choosing it does. */
@Composable
private fun OptionRow(
    label: String, detail: String?, divided: Boolean, emphasis: String? = null, caution: String? = null,
    mark: Mark = Mark.None, enabled: Boolean = true, action: () -> Unit,
) {
    val ios = LocalIos.current
    val on = mark == Mark.Choice(true) || mark == Mark.Check(true)
    Column {
        if (divided) Box(Modifier.padding(start = rowInset).fillMaxWidth().height(0.5.dp).background(ios.separator))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = enabled, onClick = action)
                .padding(horizontal = rowInset, vertical = 10.dp).testTag("blocked-option"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (mark) {
                is Mark.Choice -> Icon(if (mark.on) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(22.dp), tint = if (mark.on) ios.accent else ios.tertiaryLabel)
                is Mark.Check -> Icon(if (mark.on) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, null, Modifier.size(22.dp), tint = if (mark.on) ios.accent else ios.tertiaryLabel)
                Mark.None -> Unit
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = IosType.callout, fontWeight = if (on) FontWeight.SemiBold else null, color = if (emphasis == "destructive") ios.red else ios.label)
                detail?.takeIf { it.isNotEmpty() && it != label }?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
                if (emphasis == "caution" && caution != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, null, Modifier.size(12.dp), tint = ios.caution)
                        Text(caution, style = IosType.caption, color = ios.caution)
                    }
                }
            }
        }
    }
}

private enum class Tone { Filled, Quiet, Destructive }

/** BlockedButtonStyle: 46 tall on the card's 14-corner shape, filled in the tint or quiet on the control fill. */
@Composable
private fun CardButton(
    title: String, tone: Tone, enabled: Boolean, modifier: Modifier = Modifier, compact: Boolean = false,
    detail: String? = null, action: () -> Unit,
) {
    val ios = LocalIos.current
    Column(
        // Dimmed whole while it cannot act, fill and all, as iOS does.
        modifier.alpha(if (enabled) 1f else 0.45f).heightIn(min = if (compact) 40.dp else 46.dp).clip(cardShape)
            .background(if (tone == Tone.Filled) ios.accent else ios.control)
            .clickable(enabled = enabled, onClick = action)
            .padding(horizontal = rowInset, vertical = if (compact) 6.dp else 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        val color = when (tone) { Tone.Filled -> Color.White; Tone.Quiet -> ios.label; Tone.Destructive -> ios.red }
        Text(
            title, color = color, textAlign = TextAlign.Center,
            style = if (compact) IosType.subheadline else if (tone == Tone.Filled) IosType.body.copy(fontWeight = FontWeight.SemiBold) else IosType.body,
        )
        detail?.takeIf { it.isNotEmpty() && it != title }?.let { Text(it, style = IosType.caption, color = color.copy(alpha = 0.8f), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun PrimaryButton(title: String, enabled: Boolean, action: () -> Unit) =
    CardButton(title, Tone.Filled, enabled, Modifier.fillMaxWidth().testTag("blocked-submit"), action = action)

/** BlockedTextField: a pencil, the field, on the control fill; the tint around it while focused. */
@Composable
private fun CardField(placeholder: String, text: String, enabled: Boolean, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val ios = LocalIos.current
    Row(
        modifier.heightIn(min = 46.dp).clip(cardShape).background(ios.control).padding(horizontal = rowInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Default.Edit, null, Modifier.size(16.dp), tint = ios.secondaryLabel)
        BasicTextField(
            text, onChange, enabled = enabled, textStyle = IosType.body.copy(color = ios.label), cursorBrush = SolidColor(ios.accent),
            modifier = Modifier.weight(1f).testTag("blocked-field"),
            decorationBox = { field ->
                Box { if (text.isEmpty()) Text(placeholder, style = IosType.body, color = ios.tertiaryLabel); field() }
            },
        )
    }
}

/** iOS's textEntry: a note on a permission, the plan's feedback, a question's own answer. */
@Composable
private fun Entry(entry: CardEntry, enabled: Boolean, addingNote: Boolean, setAddingNote: (Boolean) -> Unit, actions: CardActions) {
    val ios = LocalIos.current
    var text by remember(entry) { mutableStateOf("") }
    val hasText = text.isNotBlank()
    when (entry.kind) {
        "note" -> if (addingNote) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CardField(entry.placeholder, text, enabled, Modifier.fillMaxWidth()) { text = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    entry.decline?.let { ordinal ->
                        CardButton("Decline with Note", Tone.Destructive, enabled && hasText, Modifier.weight(1f)) { actions.act("amend", ordinal, text) }
                    }
                    entry.allow?.let { ordinal ->
                        CardButton("Allow with Note", Tone.Filled, enabled && hasText, Modifier.weight(1f)) { actions.act("amend", ordinal, text) }
                    }
                }
                Text(
                    "Cancel", style = IosType.subheadline, color = ios.accent,
                    modifier = Modifier.heightIn(min = 44.dp).clickable { setAddingNote(false); text = "" }.padding(vertical = 12.dp),
                )
            }
        } else {
            Row(
                Modifier.heightIn(min = 44.dp).clickable(enabled = enabled) { setAddingNote(true) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(16.dp), tint = ios.accent)
                Text("Add a Note", style = IosType.subheadline, color = ios.accent)
            }
        }
        "planFeedback" -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardField(entry.placeholder, text, enabled, Modifier.fillMaxWidth()) { text = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardButton("Send Back", Tone.Quiet, enabled && hasText, compact = true) { entry.ordinal?.let { actions.act("respond", it, text) } }
                if (entry.approvalLabel != null) CardButton("Approve with Note", Tone.Quiet, enabled && hasText, compact = true) { actions.act("approvePlan", text = text) }
            }
            entry.approvalLabel?.let { Text("Approve with Note picks “$it”.", style = IosType.caption, color = ios.secondaryLabel) }
        }
        "codexOther" -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardField(entry.placeholder, text, enabled, Modifier.fillMaxWidth()) { text = it }
            CardButton(entry.approvalLabel ?: "Send", Tone.Quiet, enabled, Modifier.fillMaxWidth()) {
                entry.ordinal?.let { if (hasText) actions.act("respond", it, text) else actions.act("choose", it) }
            }
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CardField(entry.placeholder, text, enabled, Modifier.weight(1f)) { text = it }
            CardButton("Send", Tone.Quiet, enabled && hasText) { entry.ordinal?.let { actions.act("respond", it, text) } }
        }
    }
}

/** Why an answer waits, then Stop at the leading edge and a quieter way out at the trailing one (BlockedCardFooter). */
@Composable
private fun CardFooter(
    notice: String?, stopTitle: String?, ready: Boolean, canStop: Boolean, stop: () -> Unit,
    aside: BlockedOption?, onAside: () -> Unit,
) {
    val ios = LocalIos.current
    notice?.let {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.ErrorOutline, null, Modifier.padding(top = 2.dp).size(14.dp), tint = ios.caution)
            Text(it, style = IosType.footnote, color = ios.secondaryLabel)
        }
    }
    if (stopTitle != null || aside != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            stopTitle?.let {
                Text(
                    it, style = IosType.subheadline, color = ios.red,
                    modifier = Modifier.alpha(if (canStop) 1f else 0.45f).clickable(enabled = canStop, onClick = stop)
                        .padding(vertical = 8.dp).testTag("blocked-stop"),
                )
            }
            Spacer(Modifier.weight(1f))
            aside?.let {
                Text(
                    it.label, style = IosType.subheadline, color = ios.accent,
                    modifier = Modifier.alpha(if (ready) 1f else 0.45f).clickable(enabled = ready, onClick = onAside).padding(vertical = 8.dp),
                )
            }
        }
    }
}

/** What choosing an answer gives, monospaced on the terminal's black, without code fences (BlockedOptionPreview). */
@Composable
private fun PreviewBox(preview: String) {
    Text(
        preview.lines().filterNot { it.trim().startsWith("```") }.joinToString("\n").trim('\n'),
        style = IosType.caption, fontFamily = FontFamily.Monospace, color = Color(0xFFE6E6E6), softWrap = false,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141414))
            .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

// MARK: Question forms

/** Several questions answered on the card, one page at a time, and sent together (QuestionFormCard, QuestionFormDraft). */
@Composable
private fun FormCard(blocked: Blocked, form: QuestionFormSpec, actions: CardActions) {
    val ios = LocalIos.current
    val count = form.questions.size
    var page by remember(form) { mutableStateOf(0) }
    var choices by remember(form) { mutableStateOf(form.questions.map { if (it.hasPreviews) 0 else null }) }
    var selections by remember(form) { mutableStateOf(List(count) { if (it == 0) form.checked.toSet() else emptySet() }) }
    var texts by remember(form) { mutableStateOf(List(count) { form.typed.getOrElse(it) { "" } }) }
    val question = form.questions[page]
    val ready = blocked.state == "ready"
    fun answer(index: Int): JSONObject? {
        val text = texts[index].trim()
        return if (form.questions[index].multiSelect) {
            val written = if (form.writesInWithSelection && text.isNotEmpty()) text else null
            if (selections[index].isNotEmpty() || written != null) {
                JSONObject().put("options", JSONArray(selections[index].sorted())).also { o -> written?.let { o.put("text", it) } }
            } else null
        } else when {
            text.isNotEmpty() -> JSONObject().put("text", text)
            choices[index] != null -> JSONObject().put("option", choices[index])
            else -> null
        }
    }
    val isLast = page == count - 1
    CardHeader(blocked.symbol, "Question", "${page + 1} of $count", blocked.state == "acting")
    Column(
        Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()).alpha(if (ready) 1f else 0.45f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            question.header?.takeIf { it.isNotEmpty() }?.let { Text(it, style = IosType.caption, fontWeight = FontWeight.Medium, color = ios.secondaryLabel) }
            Text(question.text, style = IosType.body, fontWeight = FontWeight.SemiBold, color = ios.label)
        }
        OptionGroup {
            question.options.forEachIndexed { index, option ->
                if (question.multiSelect) {
                    OptionRow(option.label, option.detail, divided = index > 0, mark = Mark.Check(index in selections[page]), enabled = ready) {
                        selections = selections.toMutableList().also { it[page] = if (index in it[page]) it[page] - index else it[page] + index }
                    }
                } else {
                    val chosen = choices[page] == index && texts[page].isBlank()
                    OptionRow(option.label, option.detail, divided = index > 0, mark = Mark.Choice(chosen), enabled = ready) {
                        choices = choices.toMutableList().also { it[page] = index }
                        texts = texts.toMutableList().also { it[page] = "" }
                        // An option answers and moves on, as a digit does in the terminal.
                        if (!isLast && !question.hasPreviews) page += 1
                    }
                }
            }
        }
        if (question.hasPreviews) choices[page]?.let { question.options.getOrNull(it)?.preview }?.let { PreviewBox(it) }
    }
    if (!question.hasPreviews && (!question.multiSelect || form.writesInWithSelection)) {
        CardField("Type your own answer", texts[page], ready, Modifier.fillMaxWidth()) { typed ->
            texts = texts.toMutableList().also { it[page] = typed }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page > 0) {
            Row(
                Modifier.heightIn(min = 46.dp).clip(cardShape).background(ios.control).clickable(enabled = ready) { page -= 1 }.padding(horizontal = rowInset),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, Modifier.size(18.dp), tint = ios.label)
                Text("Back", style = IosType.body, color = ios.label)
            }
        }
        val answers = (0 until count).map(::answer)
        val canGo = if (isLast) answers.all { it != null } else answers[page] != null
        Box(Modifier.weight(1f)) {
            PrimaryButton(if (isLast) "Submit Answers" else "Next", ready && canGo) {
                if (isLast) actions.send("chat.submitForm", JSONObject().put("answers", JSONArray(answers)))
                else page += 1
            }
        }
    }
    CardFooter(blocked.notice, blocked.stopTitle, ready, blocked.canStop, { actions.act("dismiss") }, blocked.aside) {
        blocked.aside?.let { actions.act("choose", it.ordinal) }
    }
}

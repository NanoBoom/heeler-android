package dev.heeler.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.heeler.android.R
import dev.heeler.android.chat.StreamingCursor
import dev.heeler.android.chat.StreamingMarkdownParser
import dev.heeler.android.chat.StreamingTextEffects
import dev.heeler.android.chat.TypewriterEngine
import dev.heeler.android.core.Block
import dev.heeler.android.core.MarkdownTable
import dev.heeler.android.core.Run
import kotlinx.coroutines.delay

// Chat's Markdown as iOS's ChatMarkdownView draws it: one block at a time,
// paragraphs and headings as styled text, list items after their markers,
// quotes with a bar, IDE-grade syntax-highlighted code cards with copy action,
// tables in equal columns that scroll only when too wide. Blocks sit a line or
// a blank line apart where Claude Code's terminal puts them; a heading keeps
// closer to what follows it.

private val nextLineGap = 4.dp
private val blankLineGap = 16.dp
private val aboveHeadingGap = 24.dp
private val belowHeadingGap = 12.dp
private val listIndent = 18.dp
private val minimumColumnWidth = 112.dp

/**
 * An assistant message or plan.
 * - [muted] draws it in the secondary color, as the process rather than the answer.
 * - [revealBudget] caps visible graphemes for 60/120Hz typewriter playback.
 * - [isStreaming] enables the trailing 6-grapheme alpha fade and breathing cursor.
 */
@Composable
fun MarkdownView(
    blocks: List<Block>,
    muted: Boolean = false,
    modifier: Modifier = Modifier,
    revealBudget: Int = Int.MAX_VALUE,
    isStreaming: Boolean = false,
) {
    val ios = LocalIos.current
    val unlimited = revealBudget == Int.MAX_VALUE
    var remaining = revealBudget
    Column(modifier.fillMaxWidth()) {
        for (index in blocks.indices) {
            if (!unlimited && remaining <= 0) break
            val block = blocks[index]
            if (index > 0) Spacer(Modifier.height(gapBefore(blocks, index)))
            val blockBudget = if (unlimited) Int.MAX_VALUE else remaining
            val blockGraphemes = if (unlimited) 0 else blockGraphemeCount(block)
            val isBoundary = !unlimited && blockGraphemes > remaining
            val showCursor = isStreaming && (isBoundary || (index == blocks.lastIndex && blockGraphemes <= remaining))
            MarkdownBlock(
                block = block,
                muted = muted,
                revealBudget = if (isBoundary) remaining else Int.MAX_VALUE,
                isStreamingEdge = isStreaming && isBoundary,
                showCursor = showCursor,
                cursorColor = if (muted) ios.secondaryLabel else ios.accent,
            )
            if (!unlimited) {
                remaining -= blockGraphemes
            }
        }
        if (isStreaming && blocks.isEmpty()) {
            StreamingCursor(color = if (muted) ios.secondaryLabel else ios.accent)
        }
    }
}

private fun blockGraphemeCount(block: Block): Int = when (block.kind) {
    "table" -> block.table?.rows?.sumOf { row ->
        row.sumOf { cell -> TypewriterEngine.graphemeCount(cell.joinToString("") { it.text }) }
    } ?: 0
    "thematicBreak" -> 1
    else -> {
        val text = block.runs?.joinToString("") { it.text } ?: block.text
        TypewriterEngine.graphemeCount(text)
    }
}

private fun gapBefore(blocks: List<Block>, index: Int) = when {
    !blocks[index].blankLineBefore -> nextLineGap
    blocks[index - 1].kind == "heading" -> belowHeadingGap
    blocks[index].kind == "heading" -> aboveHeadingGap
    else -> blankLineGap
}

@Composable
private fun MarkdownBlock(
    block: Block,
    muted: Boolean,
    revealBudget: Int = Int.MAX_VALUE,
    isStreamingEdge: Boolean = false,
    showCursor: Boolean = false,
    cursorColor: Color = LocalIos.current.accent,
) {
    val ios = LocalIos.current
    val depth = block.depth ?: 0
    // A list item's marker sits one level out from its text; a paragraph
    // continuing an item lines up with that text.
    val indent = if (block.kind == "listItem") listIndent * (depth - 1).coerceAtLeast(0) else listIndent * depth
    val color = if ((block.quoteDepth ?: 0) > 0 || muted) ios.secondaryLabel else ios.label
    val quotes = block.quoteDepth ?: 0
    val bar = ios.tertiaryLabel
    // Each quote level is a 3-wide rounded bar with 8 after it, drawn
    // rather than laid out, so a table inside a quote can measure itself.
    Box(
        Modifier.fillMaxWidth().padding(start = indent)
            .drawBehind {
                repeat(quotes) { level ->
                    drawRoundRect(
                        bar, topLeft = Offset((level * 11).dp.toPx(), 0f), size = Size(3.dp.toPx(), size.height),
                        cornerRadius = CornerRadius(1.5.dp.toPx()),
                    )
                }
            }
            .padding(start = (quotes * 11).dp),
    ) {
        BlockContent(block, color, revealBudget, isStreamingEdge, showCursor, cursorColor)
    }
}

@Composable
private fun BlockContent(
    block: Block,
    color: Color,
    revealBudget: Int,
    isStreamingEdge: Boolean,
    showCursor: Boolean,
    cursorColor: Color,
) {
    val ios = LocalIos.current
    when (block.kind) {
        "heading" -> InlineText(block, headingStyle(block.level ?: 1), color, revealBudget, isStreamingEdge, showCursor, cursorColor)
        "listItem" -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Marker(block.marker ?: "•")
            Box(Modifier.weight(1f)) { InlineText(block, IosType.body, color, revealBudget, isStreamingEdge, showCursor, cursorColor) }
        }
        "code" -> {
            val shownCode = if (revealBudget == Int.MAX_VALUE) block.text else TypewriterEngine.sliceGraphemes(block.text, revealBudget)
            CodeBlockCard(
                code = shownCode,
                fullCode = block.text,
                language = block.language,
                textColor = color,
                showCursor = showCursor,
                cursorColor = cursorColor,
            )
        }
        "table" -> block.table?.let { MarkdownTableView(it, color, revealBudget) }
            ?: Text(block.text, style = IosType.body, color = color)
        "thematicBreak" -> Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(0.5.dp).background(ios.separator))
        else -> InlineText(block, IosType.body, color, revealBudget, isStreamingEdge, showCursor, cursorColor)
    }
}

/** IDE-grade code block card with language header, syntax highlighting, horizontal scroll, and copy button. */
@Composable
private fun CodeBlockCard(
    code: String,
    fullCode: String,
    language: String?,
    textColor: Color,
    showCursor: Boolean,
    cursorColor: Color,
) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var copied by remember(fullCode) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    val highlights = remember(code, language, ios.dark) {
        StreamingMarkdownParser.highlightCode(code, language, ios.dark)
    }
    val annotated = remember(code, highlights, textColor) {
        buildAnnotatedString {
            append(code)
            for (span in highlights) {
                val color = span.rgb?.let { rgb -> Color(rgb or 0xFF000000.toInt()) } ?: Color.Unspecified
                addStyle(
                    SpanStyle(
                        color = color,
                        fontWeight = if (span.bold) FontWeight.Bold else null,
                    ),
                    span.start.coerceIn(0, code.length),
                    span.end.coerceIn(0, code.length),
                )
            }
        }
    }
    val label = language?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_code_fallback_language)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ios.raised)
            .border(0.5.dp, ios.separator.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .background(ios.tertiaryFill.copy(alpha = 0.55f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = IosType.caption2,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                color = ios.secondaryLabel,
                modifier = Modifier.weight(1f),
            )
            Row(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("code", fullCode))
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        copied = true
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc,
                    contentDescription = stringResource(if (copied) R.string.chat_code_copied else R.string.chat_code_copy),
                    modifier = Modifier.size(12.dp),
                    tint = if (copied) ios.green else ios.secondaryLabel,
                )
                Text(
                    stringResource(if (copied) R.string.chat_code_copied else R.string.chat_code_copy),
                    style = IosType.caption2,
                    fontWeight = FontWeight.Medium,
                    color = if (copied) ios.green else ios.secondaryLabel,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = annotated,
                style = IosType.footnote,
                fontFamily = FontFamily.Monospace,
                color = textColor,
                softWrap = false,
            )
            if (showCursor) {
                Spacer(Modifier.width(3.dp))
                StreamingCursor(color = cursorColor)
            }
        }
    }
}

/** iOS's heading fonts: title 2 and title 3 bold, then body bold. */
private fun headingStyle(level: Int) = when (level) {
    1 -> IosType.title2.copy(fontWeight = FontWeight.Bold)
    2 -> IosType.title3.copy(fontWeight = FontWeight.Bold)
    else -> IosType.body.copy(fontWeight = FontWeight.Bold)
}

/** A bullet or number in the secondary color, right-aligned in its column; a task's box as a symbol. */
@Composable
private fun Marker(marker: String) {
    val ios = LocalIos.current
    Box(Modifier.widthIn(min = listIndent - 6.dp), contentAlignment = Alignment.TopEnd) {
        when (marker) {
            "☐", "☑" -> Icon(
                if (marker == "☑") Glyphs.CheckmarkSquare else Glyphs.Square,
                stringResource(if (marker == "☑") R.string.chat_markdown_checked else R.string.chat_markdown_unchecked),
                Modifier.padding(top = 3.dp).size(16.dp), tint = ios.secondaryLabel,
            )
            else -> Text(marker, style = IosType.body.copy(fontFeatureSettings = "tnum"), color = ios.secondaryLabel)
        }
    }
}

@Composable
private fun InlineText(
    block: Block,
    style: TextStyle,
    color: Color,
    revealBudget: Int = Int.MAX_VALUE,
    isStreamingEdge: Boolean = false,
    showCursor: Boolean = false,
    cursorColor: Color = LocalIos.current.accent,
) {
    val runs = block.runs
    val base = if (runs == null) AnnotatedString(block.text) else styledRuns(runs)
    val shown = if (revealBudget == Int.MAX_VALUE) {
        base
    } else {
        StreamingTextEffects.sliceWithTrailingFade(
            source = base,
            visibleGraphemes = revealBudget,
            baseColor = color,
            isStreaming = isStreamingEdge,
        )
    }
    if (showCursor) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(shown, style = style, color = color, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(2.dp))
            StreamingCursor(color = cursorColor)
        }
    } else {
        Text(shown, style = style, color = color)
    }
}

/** Runs as iOS styles them (ChatMarkdown.styled): strong bold, inline code monospaced on a fill, links in the tint. */
@Composable
fun styledRuns(runs: List<Run>): AnnotatedString {
    val ios = LocalIos.current
    val uriHandler = LocalUriHandler.current
    return remember(runs, ios) {
        buildAnnotatedString {
            for (run in runs) {
                val span = SpanStyle(
                    fontWeight = if ("strong" in run.styles) FontWeight.Bold else null,
                    fontStyle = if ("emphasis" in run.styles) FontStyle.Italic else null,
                    textDecoration = if ("strikethrough" in run.styles) TextDecoration.LineThrough else null,
                    fontFamily = if ("code" in run.styles) FontFamily.Monospace else null,
                    background = if ("code" in run.styles) ios.tertiaryFill else Color.Unspecified,
                )
                val link = run.link?.takeIf(::isWebLink)
                if (link != null) {
                    withLink(
                        LinkAnnotation.Url(link, TextLinkStyles(SpanStyle(color = ios.accent))) { uriHandler.openUri(link) },
                    ) { withStyle(span) { append(run.text) } }
                } else {
                    withStyle(span) { append(run.text) }
                }
            }
        }
    }
}

/** ChatLinkPolicy: only http and https links with a host open, in the browser. */
fun isWebLink(link: String): Boolean {
    val uri = runCatching { Uri.parse(link) }.getOrNull() ?: return false
    return uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty()
}

/**
 * A table in equal columns at least 112 wide (ChatMarkdownTableLayout): the
 * header row semibold on the raised fill, hairlines between cells, a rounded
 * hairline frame. It scrolls sideways only when its columns do not fit.
 * During typewriter playback, reveals whole rows to prevent column width jitter.
 */
@Composable
private fun MarkdownTableView(table: MarkdownTable, color: Color, revealBudget: Int = Int.MAX_VALUE) {
    val ios = LocalIos.current
    val columns = table.columns.size.coerceAtLeast(1)
    val visibleRows = if (revealBudget == Int.MAX_VALUE) {
        table.rows
    } else {
        var remaining = revealBudget
        table.rows.takeWhile { row ->
            val cost = row.sumOf { cell -> TypewriterEngine.graphemeCount(cell.joinToString("") { it.text }) }
            val keep = remaining > 0
            remaining -= cost
            keep
        }.ifEmpty { table.rows.take(1) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val natural = minimumColumnWidth * columns
        val fits = natural <= maxWidth
        val frame = Modifier.clip(RoundedCornerShape(8.dp)).border(0.5.dp, ios.separator, RoundedCornerShape(8.dp))
        val outer = if (fits) frame.fillMaxWidth() else frame.horizontalScroll(rememberScrollState())
        Column(outer.testTag("markdown-table")) {
            Column(if (fits) Modifier.fillMaxWidth() else Modifier.width(natural)) {
                visibleRows.forEachIndexed { rowIndex, row ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        for (column in 0 until columns) {
                            val alignment = table.columns.getOrNull(column)
                            Box(
                                Modifier.weight(1f).fillMaxHeight()
                                    .background(if (rowIndex == 0) ios.raised else ios.background),
                            ) {
                                Text(
                                    styledRuns(row.getOrNull(column).orEmpty()),
                                    style = if (rowIndex == 0) IosType.subheadline.copy(fontWeight = FontWeight.SemiBold) else IosType.subheadline,
                                    color = color,
                                    textAlign = when (alignment) { "center" -> TextAlign.Center; "right" -> TextAlign.End; else -> TextAlign.Start },
                                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                                )
                                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.5.dp).background(ios.separator))
                                Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(0.5.dp).background(ios.separator))
                            }
                        }
                    }
                }
            }
        }
    }
}

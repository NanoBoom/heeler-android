package dev.heeler.android.chat

import dev.heeler.android.core.Block
import dev.heeler.android.core.ChatState
import dev.heeler.android.core.MarkdownTable
import dev.heeler.android.core.Run
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.MarkdownParser
import java.text.BreakIterator
import java.util.LinkedHashMap

/** Syntax highlighting span mapped from `dev.snipme:highlights`. */
data class CodeHighlightSpan(
    val start: Int,
    val end: Int,
    val rgb: Int?,
    val bold: Boolean = false,
)

/**
 * Unified Android Markdown engine backed by `org.jetbrains:markdown-jvm` (GFM AST)
 * and `dev.snipme:highlights`.
 *
 * Features:
 * - Parses raw `markdown` straight into existing `Block` / `Run` / `MarkdownTable`
 *   models, keeping 100% layout parity with iOS `ChatMarkdownView`.
 * - Prefix-stable bounded LRU cache (256 entries) so active streaming only
 *   re-parses the trailing unsealed chunk.
 * - Tolerates unclosed code fences, inline code, and `**bold` mid-stream.
 * - Provides normalized plain-text and visible-grapheme offset mapping for
 *   seamless live-draft -> committed-row handoff.
 */
object StreamingMarkdownParser {
    private val flavour = GFMFlavourDescriptor()
    private val parser = MarkdownParser(flavour)

    private const val MAX_CHUNK_CACHE = 256
    private const val MAX_HIGHLIGHT_CACHE = 128

    private val chunkCacheLock = Any()
    private val chunkCache = object : LinkedHashMap<String, List<Block>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Block>>?): Boolean =
            size > MAX_CHUNK_CACHE
    }

    private data class HighlightKey(val codeHash: Int, val length: Int, val language: String, val dark: Boolean)

    private val highlightCacheLock = Any()
    private val highlightCache = object : LinkedHashMap<HighlightKey, List<CodeHighlightSpan>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HighlightKey, List<CodeHighlightSpan>>?): Boolean =
            size > MAX_HIGHLIGHT_CACHE
    }

    /** Enriches a decoded [ChatState] off the main thread by parsing `markdown` fields into `blocks`. */
    fun enrich(state: ChatState): ChatState {
        val enrichedMessages = state.messages.map { msg ->
            if (msg.blocks.isEmpty() && !msg.markdown.isNullOrEmpty()) {
                msg.copy(blocks = parse(msg.markdown, streaming = false))
            } else {
                msg
            }
        }
        val enrichedBlocked = state.blocked?.let { blocked ->
            val pieces = blocked.content.map { piece ->
                if (piece.kind == "plan" && piece.blocks.isEmpty() && !piece.markdown.isNullOrEmpty()) {
                    piece.copy(blocks = parse(piece.markdown, streaming = false))
                } else {
                    piece
                }
            }
            blocked.copy(content = pieces)
        }
        return state.copy(messages = enrichedMessages, blocked = enrichedBlocked)
    }

    /** Parses [source] into `List<Block>`. When [streaming] is true, unclosed syntax is auto-closed on a copy. */
    fun parse(source: String, streaming: Boolean = false): List<Block> {
        if (source.isBlank()) return emptyList()
        val chunks = splitSealedChunks(source)
        if (chunks.isEmpty()) return emptyList()
        val output = ArrayList<Block>(chunks.size * 2)
        chunks.forEachIndexed { index, chunk ->
            val isTrailing = index == chunks.lastIndex
            val blocks = if (streaming && isTrailing) {
                parseRaw(closeUnclosedStreamingSyntax(chunk))
            } else {
                cachedParseChunk(chunk)
            }
            blocks.forEachIndexed { blockIdx, block ->
                val needsBlankLine = if (output.isEmpty()) {
                    false
                } else if (blockIdx == 0) {
                    true
                } else {
                    block.blankLineBefore
                }
                output.add(block.copy(blankLineBefore = needsBlankLine))
            }
        }
        return output
    }

    /** Highlights [code] using `dev.snipme:highlights`, cached by `(codeHash, length, language, dark)`. */
    fun highlightCode(code: String, language: String?, dark: Boolean): List<CodeHighlightSpan> {
        if (code.isEmpty() || code.length > 32_000) return emptyList()
        val resolved = resolveSyntaxLanguage(language) ?: return emptyList()
        val normalizedName = resolved.name
        val key = HighlightKey(code.hashCode(), code.length, normalizedName, dark)
        synchronized(highlightCacheLock) {
            highlightCache[key]?.let { return it }
        }
        val spans = runCatching {
            val theme = if (dark) SyntaxThemes.atom(darkMode = true) else SyntaxThemes.atom(darkMode = false)
            val result = Highlights.Builder()
                .code(code)
                .theme(theme)
                .language(resolved)
                .build()
                .getHighlights()
            result.mapNotNull { h ->
                val start = h.location.start.coerceIn(0, code.length)
                val end = h.location.end.coerceIn(start, code.length)
                if (start >= end) return@mapNotNull null
                when (h) {
                    is ColorHighlight -> CodeHighlightSpan(start, end, h.rgb, bold = false)
                    is BoldHighlight -> CodeHighlightSpan(start, end, null, bold = true)
                    else -> null
                }
            }
        }.getOrDefault(emptyList())
        synchronized(highlightCacheLock) {
            highlightCache[key] = spans
        }
        return spans
    }

    internal fun chunkCacheSize(): Int = synchronized(chunkCacheLock) { chunkCache.size }

    /** Strips Markdown syntax markers and collapses whitespace for handoff comparison. */
    fun normalizeForHandoff(text: String): String {
        var result = text
        result = result.replace(Regex("""(?m)^[ \t]*`{3,}[^\n]*$"""), " ")
        result = result.replace(Regex("""(?m)^[ \t]*~{3,}[^\n]*$"""), " ")
        result = result.replace(Regex("""\[([^\]]+)\]\([^)]+\)"""), "$1")
        result = result.replace(Regex("""(?m)^[ \t]*(?:#{1,6}[ \t]+|>+[ \t]*|[-*+][ \t]+)"""), "")
        for (token in listOf("**", "__", "~~", "`")) {
            result = result.replace(token, "")
        }
        return result.trim().replace(Regex("""\s+"""), " ")
    }

    /** Extracts concatenated plain text from parsed [blocks]. */
    fun extractPlainText(blocks: List<Block>): String = buildString {
        blocks.forEachIndexed { index, block ->
            if (index > 0) append('\n')
            when (block.kind) {
                "table" -> block.table?.rows?.forEachIndexed { r, row ->
                    if (r > 0) append('\n')
                    append(row.joinToString(" | ") { cell -> cell.joinToString("") { it.text } })
                }
                else -> {
                    val runs = block.runs
                    if (!runs.isNullOrEmpty()) {
                        runs.forEach { append(it.text) }
                    } else {
                        append(block.text)
                    }
                }
            }
        }
    }

    /**
     * Maps a normalized plain-text character count (from an active terminal draft)
     * onto the corresponding visible grapheme count within committed [blocks],
     * enabling zero-replay seamless handoff.
     */
    fun mapNormalizedOffsetToVisibleGraphemes(blocks: List<Block>, normalizedChars: Int): Int {
        if (normalizedChars <= 0) return 0
        val plain = extractPlainText(blocks)
        if (plain.isEmpty()) return 0
        val iter = BreakIterator.getCharacterInstance()
        iter.setText(plain)
        var start = iter.first()
        var end = iter.next()
        var graphemes = 0
        var normCount = 0
        var lastWasSpace = true
        while (end != BreakIterator.DONE) {
            val cluster = plain.substring(start, end)
            val isSpace = cluster.all { it.isWhitespace() }
            if (isSpace) {
                if (!lastWasSpace) {
                    normCount += 1
                    lastWasSpace = true
                }
            } else {
                normCount += cluster.length
                lastWasSpace = false
            }
            graphemes += 1
            if (normCount >= normalizedChars) {
                return graphemes
            }
            start = end
            end = iter.next()
        }
        return graphemes
    }

    /** Temporarily closes open fenced code blocks, inline backticks, or `**` markers during streaming. */
    internal fun closeUnclosedStreamingSyntax(raw: String): String {
        val sb = StringBuilder(raw)
        var fenceCount = 0
        val lines = raw.split('\n')
        for (line in lines) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fenceCount += 1
            }
        }
        if (fenceCount % 2 == 1) {
            if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
            sb.append("```")
            return sb.toString()
        }
        // Only patch inline markers on the trailing line/paragraph when outside code fences.
        val tail = lines.lastOrNull().orEmpty()
        val singleBackticks = tail.count { it == '`' }
        if (singleBackticks % 2 == 1) {
            sb.append('`')
        } else {
            val boldPairs = Regex("""\*\*""").findAll(tail).count()
            if (boldPairs % 2 == 1) {
                sb.append("**")
            }
        }
        return sb.toString()
    }

    /** Splits [source] on blank lines outside fenced code blocks so prefix chunks stay cache-stable. */
    internal fun splitSealedChunks(source: String): List<String> {
        val lines = source.split('\n')
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        var inFence = false
        for (line in lines) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
            }
            if (!inFence && trimmed.isEmpty()) {
                if (current.isNotEmpty()) {
                    chunks.add(current.toString())
                    current.setLength(0)
                }
            } else {
                if (current.isNotEmpty()) current.append('\n')
                current.append(line)
            }
        }
        if (current.isNotEmpty()) {
            chunks.add(current.toString())
        }
        return chunks
    }

    private fun cachedParseChunk(chunk: String): List<Block> {
        synchronized(chunkCacheLock) {
            chunkCache[chunk]?.let { return it }
        }
        val parsed = parseRaw(chunk)
        synchronized(chunkCacheLock) {
            chunkCache[chunk] = parsed
        }
        return parsed
    }

    private fun parseRaw(source: String): List<Block> {
        val root = parser.buildMarkdownTreeFromString(source)
        val out = mutableListOf<Block>()
        visitBlockContainer(root, source, listDepth = 0, quoteDepth = 0, out = out)
        return out
    }

    private fun visitBlockContainer(
        node: ASTNode,
        source: String,
        listDepth: Int,
        quoteDepth: Int,
        out: MutableList<Block>,
    ) {
        var firstChildBlock = true
        for (child in node.children) {
            when (child.type) {
                MarkdownTokenTypes.EOL, MarkdownTokenTypes.WHITE_SPACE -> continue
                MarkdownElementTypes.ATX_1, MarkdownElementTypes.ATX_2,
                MarkdownElementTypes.ATX_3, MarkdownElementTypes.ATX_4,
                MarkdownElementTypes.ATX_5, MarkdownElementTypes.ATX_6 -> {
                    val level = when (child.type) {
                        MarkdownElementTypes.ATX_1 -> 1
                        MarkdownElementTypes.ATX_2 -> 2
                        MarkdownElementTypes.ATX_3 -> 3
                        MarkdownElementTypes.ATX_4 -> 4
                        MarkdownElementTypes.ATX_5 -> 5
                        else -> 6
                    }
                    val contentNode = child.children.firstOrNull { it.type == MarkdownTokenTypes.ATX_CONTENT }
                    val runs = contentNode?.let { extractInlineRuns(it, source) } ?: emptyList()
                    out.add(
                        Block(
                            kind = "heading",
                            text = runs.joinToString("") { it.text },
                            level = level,
                            language = null,
                            depth = listDepth.takeIf { it > 0 },
                            quoteDepth = quoteDepth.takeIf { it > 0 },
                            marker = null,
                            blankLineBefore = !firstChildBlock,
                            runs = runs,
                            table = null,
                        ),
                    )
                    firstChildBlock = false
                }
                MarkdownElementTypes.SETEXT_1, MarkdownElementTypes.SETEXT_2 -> {
                    val level = if (child.type == MarkdownElementTypes.SETEXT_1) 1 else 2
                    val contentNode = child.children.firstOrNull { it.type == MarkdownTokenTypes.SETEXT_CONTENT }
                    val runs = contentNode?.let { extractInlineRuns(it, source) } ?: emptyList()
                    out.add(
                        Block(
                            kind = "heading",
                            text = runs.joinToString("") { it.text },
                            level = level,
                            language = null,
                            depth = listDepth.takeIf { it > 0 },
                            quoteDepth = quoteDepth.takeIf { it > 0 },
                            marker = null,
                            blankLineBefore = !firstChildBlock,
                            runs = runs,
                            table = null,
                        ),
                    )
                    firstChildBlock = false
                }
                MarkdownElementTypes.PARAGRAPH -> {
                    val runs = extractInlineRuns(child, source)
                    val text = runs.joinToString("") { it.text }
                    if (text.isNotEmpty()) {
                        out.add(
                            Block(
                                kind = "paragraph",
                                text = text,
                                level = null,
                                language = null,
                                depth = listDepth.takeIf { it > 0 },
                                quoteDepth = quoteDepth.takeIf { it > 0 },
                                marker = null,
                                blankLineBefore = !firstChildBlock,
                                runs = runs,
                                table = null,
                            ),
                        )
                        firstChildBlock = false
                    }
                }
                MarkdownElementTypes.CODE_FENCE -> {
                    val langNode = child.children.firstOrNull { it.type == MarkdownTokenTypes.FENCE_LANG }
                    val language = langNode?.let { source.substring(it.startOffset, it.endOffset).trim() }?.takeIf { it.isNotEmpty() }
                    val codeLines = child.children
                        .filter { it.type == MarkdownTokenTypes.CODE_FENCE_CONTENT }
                        .map { source.substring(it.startOffset, it.endOffset) }
                    val codeText = codeLines.joinToString("").trimEnd('\n')
                    out.add(
                        Block(
                            kind = "code",
                            text = codeText,
                            level = null,
                            language = language,
                            depth = listDepth.takeIf { it > 0 },
                            quoteDepth = quoteDepth.takeIf { it > 0 },
                            marker = null,
                            blankLineBefore = !firstChildBlock,
                            runs = null,
                            table = null,
                        ),
                    )
                    firstChildBlock = false
                }
                MarkdownElementTypes.CODE_BLOCK -> {
                    val codeText = source.substring(child.startOffset, child.endOffset)
                        .lines().joinToString("\n") { it.removePrefix("    ").removePrefix("\t") }
                        .trimEnd('\n')
                    out.add(
                        Block(
                            kind = "code",
                            text = codeText,
                            level = null,
                            language = null,
                            depth = listDepth.takeIf { it > 0 },
                            quoteDepth = quoteDepth.takeIf { it > 0 },
                            marker = null,
                            blankLineBefore = !firstChildBlock,
                            runs = null,
                            table = null,
                        ),
                    )
                    firstChildBlock = false
                }
                MarkdownElementTypes.BLOCK_QUOTE -> {
                    visitBlockContainer(child, source, listDepth, quoteDepth + 1, out)
                    firstChildBlock = false
                }
                MarkdownElementTypes.UNORDERED_LIST, MarkdownElementTypes.ORDERED_LIST -> {
                    val ordered = child.type == MarkdownElementTypes.ORDERED_LIST
                    var ordinal = 1
                    for (item in child.children) {
                        if (item.type != MarkdownElementTypes.LIST_ITEM) continue
                        val baseMarker = if (ordered) {
                            "${ordinal}."
                        } else {
                            when (listDepth) {
                                0 -> "•"
                                1 -> "◦"
                                else -> "▪"
                            }
                        }
                        ordinal += 1
                        visitListItem(item, source, baseMarker, listDepth + 1, quoteDepth, out)
                    }
                    firstChildBlock = false
                }
                GFMElementTypes.TABLE -> {
                    val table = extractTable(child, source)
                    out.add(
                        Block(
                            kind = "table",
                            text = "",
                            level = null,
                            language = null,
                            depth = listDepth.takeIf { it > 0 },
                            quoteDepth = quoteDepth.takeIf { it > 0 },
                            marker = null,
                            blankLineBefore = !firstChildBlock,
                            runs = null,
                            table = table,
                        ),
                    )
                    firstChildBlock = false
                }
                MarkdownTokenTypes.HORIZONTAL_RULE -> {
                    out.add(
                        Block(
                            kind = "thematicBreak",
                            text = "",
                            level = null,
                            language = null,
                            depth = listDepth.takeIf { it > 0 },
                            quoteDepth = quoteDepth.takeIf { it > 0 },
                            marker = null,
                            blankLineBefore = !firstChildBlock,
                            runs = null,
                            table = null,
                        ),
                    )
                    firstChildBlock = false
                }
                MarkdownElementTypes.MARKDOWN_FILE -> {
                    visitBlockContainer(child, source, listDepth, quoteDepth, out)
                }
                else -> {
                    if (child.children.isNotEmpty()) {
                        visitBlockContainer(child, source, listDepth, quoteDepth, out)
                    }
                }
            }
        }
    }

    private fun visitListItem(
        item: ASTNode,
        source: String,
        defaultMarker: String,
        depth: Int,
        quoteDepth: Int,
        out: MutableList<Block>,
    ) {
        val checkbox = item.children.firstOrNull { it.type == GFMTokenTypes.CHECK_BOX }
        val marker = when {
            checkbox == null -> defaultMarker
            source.substring(checkbox.startOffset, checkbox.endOffset).contains('x', ignoreCase = true) -> "☑"
            else -> "☐"
        }
        var emittedItem = false
        for (child in item.children) {
            when (child.type) {
                MarkdownTokenTypes.LIST_BULLET, MarkdownTokenTypes.LIST_NUMBER,
                GFMTokenTypes.CHECK_BOX, MarkdownTokenTypes.WHITE_SPACE, MarkdownTokenTypes.EOL -> continue
                MarkdownElementTypes.PARAGRAPH -> {
                    val runs = extractInlineRuns(child, source)
                    if (!emittedItem) {
                        out.add(
                            Block(
                                kind = "listItem",
                                text = runs.joinToString("") { it.text },
                                level = null,
                                language = null,
                                depth = depth,
                                quoteDepth = quoteDepth.takeIf { it > 0 },
                                marker = marker,
                                blankLineBefore = false,
                                runs = runs,
                                table = null,
                            ),
                        )
                        emittedItem = true
                    } else {
                        out.add(
                            Block(
                                kind = "paragraph",
                                text = runs.joinToString("") { it.text },
                                level = null,
                                language = null,
                                depth = depth,
                                quoteDepth = quoteDepth.takeIf { it > 0 },
                                marker = null,
                                blankLineBefore = true,
                                runs = runs,
                                table = null,
                            ),
                        )
                    }
                }
                else -> {
                    val sub = mutableListOf<Block>()
                    visitBlockContainer(wrapNode(child), source, depth, quoteDepth, sub)
                    out.addAll(sub)
                }
            }
        }
    }

    private fun wrapNode(node: ASTNode): ASTNode = object : ASTNode by node {
        override val children: List<ASTNode> = listOf(node)
    }

    private fun extractTable(node: ASTNode, source: String): MarkdownTable {
        val delimiterRow = node.children.firstOrNull { it.type == GFMTokenTypes.TABLE_SEPARATOR }
        val columns = delimiterRow?.let { sep ->
            source.substring(sep.startOffset, sep.endOffset)
                .split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { col ->
                    when {
                        col.startsWith(":") && col.endsWith(":") -> "center"
                        col.endsWith(":") -> "right"
                        else -> "left"
                    }
                }
        } ?: emptyList()

        val rows = mutableListOf<List<List<Run>>>()
        for (child in node.children) {
            if (child.type == GFMElementTypes.HEADER || child.type == GFMElementTypes.ROW) {
                val cells = child.children
                    .filter { it.type == GFMTokenTypes.CELL }
                    .map { cell -> extractInlineRuns(cell, source) }
                if (cells.isNotEmpty()) rows.add(cells)
            }
        }
        val colCount = maxOf(columns.size, rows.maxOfOrNull { it.size } ?: 1)
        val aligned = if (columns.size >= colCount) columns else columns + List(colCount - columns.size) { "left" }
        return MarkdownTable(columns = aligned, rows = rows)
    }

    private fun extractInlineRuns(node: ASTNode, source: String): List<Run> {
        val runs = mutableListOf<Run>()
        collectInline(node, source, styles = emptySet(), link = null, image = null, runs = runs)
        return mergeAdjacentRuns(runs)
    }

    private fun collectInline(
        node: ASTNode,
        source: String,
        styles: Set<String>,
        link: String?,
        image: String?,
        runs: MutableList<Run>,
    ) {
        when (node.type) {
            MarkdownElementTypes.STRONG -> {
                val inner = styles + "strong"
                for (child in node.children) {
                    if (isDelimiter(child)) continue
                    collectInline(child, source, inner, link, image, runs)
                }
            }
            MarkdownElementTypes.EMPH -> {
                val inner = styles + "emphasis"
                for (child in node.children) {
                    if (isDelimiter(child)) continue
                    collectInline(child, source, inner, link, image, runs)
                }
            }
            GFMElementTypes.STRIKETHROUGH -> {
                val inner = styles + "strikethrough"
                for (child in node.children) {
                    if (child.type == GFMTokenTypes.TILDE) continue
                    collectInline(child, source, inner, link, image, runs)
                }
            }
            MarkdownElementTypes.CODE_SPAN -> {
                val raw = source.substring(node.startOffset, node.endOffset)
                val inner = raw.trim('`').let { if (it.length >= 2 && it.startsWith(' ') && it.endsWith(' ')) it.substring(1, it.length - 1) else it }
                if (inner.isNotEmpty()) {
                    runs.add(Run(text = inner, styles = styles + "code", link = link, image = image, file = null))
                }
            }
            MarkdownElementTypes.INLINE_LINK -> {
                val destNode = node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_DESTINATION }
                val rawDest = destNode?.let { source.substring(it.startOffset, it.endOffset).trim('<', '>') }
                val safeLink = rawDest?.takeIf(::isSafeWebLink)
                val textNode = node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_TEXT }
                if (textNode != null) {
                    for (child in textNode.children) {
                        if (child.type == MarkdownTokenTypes.LBRACKET || child.type == MarkdownTokenTypes.RBRACKET) continue
                        collectInline(child, source, styles, safeLink, image, runs)
                    }
                } else if (!rawDest.isNullOrEmpty()) {
                    runs.add(Run(text = rawDest, styles = styles, link = safeLink, image = image, file = null))
                }
            }
            MarkdownElementTypes.AUTOLINK, GFMTokenTypes.GFM_AUTOLINK -> {
                val raw = source.substring(node.startOffset, node.endOffset).trim('<', '>')
                runs.add(Run(text = raw, styles = styles, link = raw.takeIf(::isSafeWebLink), image = image, file = null))
            }
            MarkdownElementTypes.IMAGE -> {
                val linkNode = node.children.firstOrNull { it.type == MarkdownElementTypes.INLINE_LINK }
                val textNode = linkNode?.children?.firstOrNull { it.type == MarkdownElementTypes.LINK_TEXT }
                val label = textNode?.let { source.substring(it.startOffset, it.endOffset).trim('[', ']') }.orEmpty()
                val destNode = linkNode?.children?.firstOrNull { it.type == MarkdownElementTypes.LINK_DESTINATION }
                val dest = destNode?.let { source.substring(it.startOffset, it.endOffset).trim('<', '>') }
                if (label.isNotEmpty()) {
                    runs.add(Run(text = label, styles = styles, link = null, image = dest, file = null))
                }
            }
            MarkdownTokenTypes.HARD_LINE_BREAK -> {
                runs.add(Run(text = "\n", styles = styles, link = link, image = image, file = null))
            }
            else -> {
                if (node.children.isEmpty()) {
                    val raw = source.substring(node.startOffset, node.endOffset)
                    val trimmed = if (runs.isEmpty() && node.type == MarkdownTokenTypes.WHITE_SPACE) "" else raw
                    if (trimmed.isNotEmpty()) {
                        runs.add(Run(text = trimmed, styles = styles, link = link, image = image, file = null))
                    }
                } else {
                    for (child in node.children) {
                        collectInline(child, source, styles, link, image, runs)
                    }
                }
            }
        }
    }

    private fun isDelimiter(node: ASTNode): Boolean =
        node.type == MarkdownTokenTypes.EMPH || node.type == MarkdownTokenTypes.BACKTICK

    /** Uses pure Java URI parsing so unit tests work on JVM without Android stub Uri.parse. */
    private fun isSafeWebLink(raw: String): Boolean = runCatching {
        val uri = java.net.URI(raw)
        val scheme = uri.scheme?.lowercase()
        (scheme == "http" || scheme == "https") && !uri.host.isNullOrEmpty()
    }.getOrDefault(false)

    private fun mergeAdjacentRuns(raw: List<Run>): List<Run> {
        if (raw.size <= 1) return raw
        val merged = mutableListOf<Run>()
        for (run in raw) {
            val prev = merged.lastOrNull()
            if (prev != null &&
                prev.styles == run.styles &&
                prev.link == run.link &&
                prev.image == run.image &&
                prev.file == run.file
            ) {
                merged[merged.lastIndex] = prev.copy(text = prev.text + run.text)
            } else {
                merged.add(run)
            }
        }
        if (merged.isNotEmpty()) {
            merged[0] = merged[0].copy(text = merged[0].text.trimStart(' '))
            merged[merged.lastIndex] = merged.last().copy(text = merged.last().text.trimEnd(' '))
        }
        return merged.filter { it.text.isNotEmpty() }
    }

    private fun resolveSyntaxLanguage(language: String?): SyntaxLanguage? {
        val key = language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val target = when (key) {
            "kt", "kotlin", "kts" -> "KOTLIN"
            "swift" -> "SWIFT"
            "py", "python", "python3" -> "PYTHON"
            "js", "javascript", "jsx", "mjs", "cjs" -> "JAVASCRIPT"
            "ts", "typescript", "tsx" -> "TYPESCRIPT"
            "sh", "bash", "zsh", "shell" -> "SHELL"
            "rs", "rust" -> "RUST"
            "go", "golang" -> "GO"
            "java" -> "JAVA"
            "c", "h" -> "C"
            "cpp", "cc", "cxx", "hpp", "c++" -> "CPP"
            "cs", "csharp" -> "CSHARP"
            "dart" -> "DART"
            "rb", "ruby" -> "RUBY"
            "php" -> "PHP"
            "perl", "pl" -> "PERL"
            "sql" -> "SQL"
            "xml", "html", "svg" -> "XML"
            "json", "jsonc" -> "JSON"
            "yaml", "yml" -> "YAML"
            else -> key.uppercase()
        }
        return SyntaxLanguage.entries.firstOrNull { it.name == target }
    }
}

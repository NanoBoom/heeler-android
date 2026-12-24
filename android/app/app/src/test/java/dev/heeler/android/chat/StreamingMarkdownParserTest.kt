package dev.heeler.android.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingMarkdownParserTest {
    @Test
    fun parsesHeadingsListsQuotesCodeAndGfmTables() {
        val source = """
            # Heading

            Plain **bold** *italic* ~~gone~~ `code` [web](https://example.com) [bad](heeler://x)

            - [x] done
            - [ ] todo

            > quoted line

            ```kotlin
            fun greet(name: String) = "Hi, ${'$'}name"
            ```

            | Name | Count |
            | :--- | ---: |
            | alpha | **12** |
        """.trimIndent()

        val blocks = StreamingMarkdownParser.parse(source)
        assertEquals(listOf("heading", "paragraph", "listItem", "listItem", "paragraph", "code", "table"), blocks.map { it.kind })
        assertEquals(1, blocks[0].level)

        val runs = blocks[1].runs.orEmpty()
        assertTrue(runs.any { it.text == "bold" && "strong" in it.styles })
        assertTrue(runs.any { it.text == "italic" && "emphasis" in it.styles })
        assertTrue(runs.any { it.text == "gone" && "strikethrough" in it.styles })
        assertTrue(runs.any { it.text == "code" && "code" in it.styles })
        assertEquals("https://example.com", runs.firstOrNull { it.text == "web" }?.link)
        assertNull(runs.firstOrNull { it.text == "bad" }?.link)

        assertEquals("☑", blocks[2].marker)
        assertEquals("☐", blocks[3].marker)
        assertEquals(1, blocks[4].quoteDepth)
        assertEquals("kotlin", blocks[5].language)
        assertTrue(blocks[5].text.contains("fun greet"))

        val table = blocks[6].table
        assertNotNull(table)
        assertEquals(listOf("left", "right"), table?.columns)
        assertEquals(2, table?.rows?.size)
        assertTrue(table?.rows?.get(1)?.get(1)?.any { "strong" in it.styles } == true)
    }

    @Test
    fun streamingModeAutoClosesUnclosedCodeFenceAndBold() {
        val unclosedCode = "Intro\n\n```kotlin\nval answer = 42"
        val codeBlocks = StreamingMarkdownParser.parse(unclosedCode, streaming = true)
        assertEquals(listOf("paragraph", "code"), codeBlocks.map { it.kind })
        assertEquals("kotlin", codeBlocks[1].language)
        assertTrue(codeBlocks[1].text.contains("val answer = 42"))

        val unclosedBold = "Working on **important"
        val boldBlocks = StreamingMarkdownParser.parse(unclosedBold, streaming = true)
        assertEquals(1, boldBlocks.size)
        assertTrue(boldBlocks[0].runs.orEmpty().any { it.text == "important" && "strong" in it.styles })
    }

    @Test
    fun prefixChunkCacheReusesSealedBlocksAcrossIncrementalStreaming() {
        val prefix = "# Header\n\nFirst paragraph sealed."
        val step1 = "$prefix\n\nSecond paragraph sta"
        val step2 = "$prefix\n\nSecond paragraph started."
        val before = StreamingMarkdownParser.chunkCacheSize()
        StreamingMarkdownParser.parse(step1, streaming = true)
        val after1 = StreamingMarkdownParser.chunkCacheSize()
        StreamingMarkdownParser.parse(step2, streaming = true)
        val after2 = StreamingMarkdownParser.chunkCacheSize()
        assertTrue(after1 >= before)
        // Re-parsing with only the trailing unsealed chunk changed must reuse prefix chunks.
        assertEquals(after1, after2)
    }

    @Test
    fun syntaxHighlightingProducesSpansForKnownLanguageAndHandlesUnknownGracefully() {
        val spans = StreamingMarkdownParser.highlightCode("fun main() { println(42) }", "kotlin", dark = true)
        assertTrue("expected non-empty syntax highlight spans for Kotlin", spans.isNotEmpty())
        val unknown = StreamingMarkdownParser.highlightCode("plain text", "nonexistent_lang_xyz", dark = false)
        assertTrue(unknown.isEmpty())
    }
}

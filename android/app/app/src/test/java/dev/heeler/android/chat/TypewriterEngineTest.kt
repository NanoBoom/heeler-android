package dev.heeler.android.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypewriterEngineTest {
    @Test
    fun graphemeSlicingProtectsCjkAndEmojiClusters() {
        val sample = "你好🚀world👩🏽‍💻!"
        val boundaries = TypewriterEngine.graphemeBoundaries(sample)
        assertTrue(boundaries.isNotEmpty())
        assertEquals("你", TypewriterEngine.sliceGraphemes(sample, 1))
        assertEquals("你好", TypewriterEngine.sliceGraphemes(sample, 2))
        assertEquals("你好🚀", TypewriterEngine.sliceGraphemes(sample, 3))
        assertEquals(sample, TypewriterEngine.sliceGraphemes(sample, 100))
    }

    @Test
    fun adaptiveCatchUpConvergesLargeBurstWithinTargetWindowAt60And120Hz() {
        for (hz in listOf(60, 120)) {
            val dt = 1f / hz
            var revealed = 0f
            val target = 600
            var frames = 0
            while (revealed < target && frames < hz * 2) {
                revealed = TypewriterEngine.computeAdvance(revealed, target, dt)
                frames += 1
            }
            assertEquals(target.toFloat(), revealed, 0.01f)
            val elapsed = frames * dt
            assertTrue("Expected convergence <= 1.5s at ${hz}Hz, got ${elapsed}s", elapsed <= 1.5f)
        }
    }

    @Test
    fun replayPolicyDisablesAnimationForCachedAndInitialMessages() {
        assertFalse(TypewriterEngine.shouldAnimate(isFromCache = true, wasPresentAtMount = false, isLiveArrival = true))
        assertFalse(TypewriterEngine.shouldAnimate(isFromCache = false, wasPresentAtMount = true, isLiveArrival = true))
        assertFalse(TypewriterEngine.shouldAnimate(isFromCache = false, wasPresentAtMount = false, isLiveArrival = false))
        assertTrue(TypewriterEngine.shouldAnimate(isFromCache = false, wasPresentAtMount = false, isLiveArrival = true))
    }

    @Test
    fun handoffOffsetMappingTransfersNormalizedProgressToMarkdownBlocks() {
        val markdown = "## Title\n\nHello **world** from [Heeler](https://example.com)!"
        val blocks = StreamingMarkdownParser.parse(markdown)
        val draftNorm = StreamingMarkdownParser.normalizeForHandoff("Title Hello world")
        val mapped = StreamingMarkdownParser.mapNormalizedOffsetToVisibleGraphemes(blocks, draftNorm.length)
        val total = TypewriterEngine.graphemeCount(StreamingMarkdownParser.extractPlainText(blocks))
        assertTrue("mapped=$mapped should be > 0 and < total=$total", mapped in 1 until total)
    }

    @Test
    fun commonPrefixGraphemesMeasuresSharedPrefixSafely() {
        assertEquals(0, TypewriterEngine.commonPrefixGraphemes("", "abc"))
        assertEquals(0, TypewriterEngine.commonPrefixGraphemes("abc", "xyz"))
        assertEquals(3, TypewriterEngine.commonPrefixGraphemes("你好🚀世界", "你好🚀测试"))
        assertEquals(4, TypewriterEngine.commonPrefixGraphemes("abc\n", "abc\ndef"))
        assertEquals(TypewriterEngine.graphemeCount("👩🏽‍💻ok"), TypewriterEngine.commonPrefixGraphemes("👩🏽‍💻ok!", "👩🏽‍💻ok?"))
    }
}

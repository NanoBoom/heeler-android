package com.termux.view;

import android.graphics.Canvas;
import android.graphics.Paint;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TerminalRendererTest {

    private static final float EPS = 1e-4f;
    private static final int TEXT_SIZE = 30;
    private static final float FONT_WIDTH = 18.f; // 0.60em at textSize=30
    private static final int LINE_SPACING = 40;
    private static final int ASCENT = -31;
    private static final float UNDERLINE_OFFSET = 4.65f; // 0.155em at textSize=30
    private static final float UNDERLINE_THICKNESS = 1.5f; // 0.05em at textSize=30
    private static final float STRIKETHRU_OFFSET = -9.6f; // -0.32em at textSize=30
    private static final float STRIKETHRU_THICKNESS = 1.5f; // 0.05em at textSize=30

    private static final int TRUECOLOR_FG_FLAG = 1 << 9;
    private static final int TRUECOLOR_BG_FLAG = 1 << 10;

    private static long encodeStyle(int foreColor, int backColor, int effect) {
        long result = effect & 0b111111111;
        if ((0xff000000 & foreColor) == 0xff000000) {
            result |= TRUECOLOR_FG_FLAG | ((foreColor & 0x00ffffffL) << 40L);
        } else {
            result |= (foreColor & 0b111111111L) << 40L;
        }
        if ((0xff000000 & backColor) == 0xff000000) {
            result |= TRUECOLOR_BG_FLAG | ((backColor & 0x00ffffffL) << 16L);
        } else {
            result |= (backColor & 0b111111111L) << 16L;
        }
        return result;
    }

    private static int[] makePalette() {
        int[] palette = new int[TextStyle.NUM_INDEXED_COLORS];
        palette[TextStyle.COLOR_INDEX_FOREGROUND] = 0xFFD0D0D0;
        palette[TextStyle.COLOR_INDEX_BACKGROUND] = 0xFF212121;
        palette[TextStyle.COLOR_INDEX_CURSOR] = 0xFFD0D0D0;
        palette[1] = 0xFFAC4142;
        palette[2] = 0xFF7E8E50;
        return palette;
    }

    private static TerminalRenderer makeRenderer() {
        return new TerminalRenderer(
            TEXT_SIZE, FONT_WIDTH, LINE_SPACING, ASCENT,
            UNDERLINE_OFFSET, UNDERLINE_THICKNESS,
            STRIKETHRU_OFFSET, STRIKETHRU_THICKNESS
        );
    }

    private static final class RectCall {
        final float left;
        final float top;
        final float right;
        final float bottom;
        final float activeScaleX;

        RectCall(float left, float top, float right, float bottom, float activeScaleX) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.activeScaleX = activeScaleX;
        }
    }

    private static final class TextCall {
        final String text;
        final float x;
        final float y;
        final float activeScaleX;

        TextCall(String text, float x, float y, float activeScaleX) {
            this.text = text;
            this.x = x;
            this.y = y;
            this.activeScaleX = activeScaleX;
        }
    }

    private static final class RecordingCanvas extends Canvas {
        final List<String> ops = new ArrayList<>();
        final List<Float> scaleXs = new ArrayList<>();
        final List<RectCall> rects = new ArrayList<>();
        final List<TextCall> texts = new ArrayList<>();
        final List<Float> scaleStack = new ArrayList<>();
        float currentScaleX = 1.f;
        int saveCount = 0;
        int restoreCount = 0;

        @Override
        public int save() {
            saveCount++;
            scaleStack.add(currentScaleX);
            ops.add("save");
            return saveCount;
        }

        @Override
        public void scale(float sx, float sy) {
            scaleXs.add(sx);
            currentScaleX *= sx;
            ops.add("scale");
        }

        @Override
        public void restore() {
            restoreCount++;
            if (!scaleStack.isEmpty()) {
                currentScaleX = scaleStack.remove(scaleStack.size() - 1);
            }
            ops.add("restore");
        }

        @Override
        public void drawRect(float left, float top, float right, float bottom, Paint paint) {
            rects.add(new RectCall(left, top, right, bottom, currentScaleX));
            ops.add("drawRect");
        }

        @Override
        public void drawText(char[] text, int index, int count, float x, float y, Paint paint) {
            texts.add(new TextCall(new String(text, index, count), x, y, currentScaleX));
            ops.add("drawText");
        }
    }

    @Test
    public void narrowCjkGlyphIsCenteredWithoutHorizontalStretch() {
        // CJK fallback glyph ~1.0em (30px) in a 2-column JetBrains Mono cell (2 * 18px = 36px).
        TerminalRenderer.TextRunLayout layout = TerminalRenderer.computeTextRunLayout(4, 2, FONT_WIDTH, 30.f);
        float expectedLeft = 4 * FONT_WIDTH;
        float expectedRight = 6 * FONT_WIDTH;

        assertEquals(expectedLeft, layout.cellLeft, EPS);
        assertEquals(expectedRight, layout.cellRight, EPS);
        assertEquals(1.f, layout.scaleX, EPS);
        assertEquals(expectedLeft + 3.f, layout.textLeft, EPS);
        assertEquals(expectedLeft, layout.decorationLeft, EPS);
        assertEquals(expectedRight, layout.decorationRight, EPS);
    }

    @Test
    public void wideOverflowGlyphIsCompressedToFitCell() {
        // Overflow glyph measured at 2.5 columns (45px) in a 2-column cell (36px).
        TerminalRenderer.TextRunLayout layout = TerminalRenderer.computeTextRunLayout(3, 2, FONT_WIDTH, 45.f);
        float expectedLeft = 3 * FONT_WIDTH;
        float expectedRight = 5 * FONT_WIDTH;
        float expectedScale = 2.f / 2.5f;

        assertEquals(expectedScale, layout.scaleX, EPS);
        assertTrue(layout.scaleX < 1.f);
        assertEquals(expectedLeft, layout.textLeft * layout.scaleX, EPS);
        assertEquals(expectedRight, (layout.textLeft + 45.f) * layout.scaleX, EPS);
        assertEquals(expectedLeft, layout.decorationLeft, EPS);
        assertEquals(expectedRight, layout.decorationRight, EPS);
    }

    @Test
    public void exactWidthAndToleranceBoundaries() {
        // Exact match (ASCII, box drawing, block elements in JetBrains Mono at 0.60em).
        TerminalRenderer.TextRunLayout exact = TerminalRenderer.computeTextRunLayout(2, 1, FONT_WIDTH, FONT_WIDTH);
        assertEquals(1.f, exact.scaleX, EPS);
        assertEquals(2 * FONT_WIDTH, exact.textLeft, EPS);

        // Within +0.01 / -0.01 tolerance: no scaling, no shift.
        TerminalRenderer.TextRunLayout plusSmall = TerminalRenderer.computeTextRunLayout(2, 1, FONT_WIDTH, 1.005f * FONT_WIDTH);
        assertEquals(1.f, plusSmall.scaleX, EPS);
        assertEquals(2 * FONT_WIDTH, plusSmall.textLeft, EPS);

        TerminalRenderer.TextRunLayout minusSmall = TerminalRenderer.computeTextRunLayout(2, 1, FONT_WIDTH, 0.995f * FONT_WIDTH);
        assertEquals(1.f, minusSmall.scaleX, EPS);
        assertEquals(2 * FONT_WIDTH, minusSmall.textLeft, EPS);

        // Outside tolerance: +0.02 compresses, -0.02 centers without stretching.
        TerminalRenderer.TextRunLayout plusOver = TerminalRenderer.computeTextRunLayout(2, 1, FONT_WIDTH, 1.02f * FONT_WIDTH);
        assertEquals(1.f / 1.02f, plusOver.scaleX, EPS);

        TerminalRenderer.TextRunLayout minusUnder = TerminalRenderer.computeTextRunLayout(2, 1, FONT_WIDTH, 0.98f * FONT_WIDTH);
        assertEquals(1.f, minusUnder.scaleX, EPS);
        assertEquals(2 * FONT_WIDTH + 0.01f * FONT_WIDTH, minusUnder.textLeft, EPS);
    }

    @Test
    public void adjacentCjkAndLatinDecorationsConnectWithoutGaps() {
        // "查" (cols 0..2), "看" (cols 2..4), " Tab " (cols 4..9), "扩" (cols 9..11)
        TerminalRenderer.TextRunLayout r0 = TerminalRenderer.computeTextRunLayout(0, 2, FONT_WIDTH, 30.f);
        TerminalRenderer.TextRunLayout r1 = TerminalRenderer.computeTextRunLayout(2, 2, FONT_WIDTH, 30.f);
        TerminalRenderer.TextRunLayout r2 = TerminalRenderer.computeTextRunLayout(4, 5, FONT_WIDTH, 5 * FONT_WIDTH);
        TerminalRenderer.TextRunLayout r3 = TerminalRenderer.computeTextRunLayout(9, 2, FONT_WIDTH, 30.f);

        assertEquals(0, Float.compare(r0.decorationRight, r1.decorationLeft));
        assertEquals(0, Float.compare(r1.decorationRight, r2.decorationLeft));
        assertEquals(0, Float.compare(r2.decorationRight, r3.decorationLeft));
    }

    @Test
    public void zeroWidthAndZeroColumnEdgeCasesAreSafe() {
        TerminalRenderer.TextRunLayout zeroWidth = TerminalRenderer.computeTextRunLayout(1, 2, FONT_WIDTH, 0.f);
        assertEquals(1.f, zeroWidth.scaleX, EPS);
        assertFalse(Float.isNaN(zeroWidth.textLeft));
        assertFalse(Float.isInfinite(zeroWidth.textLeft));
        assertEquals(FONT_WIDTH + FONT_WIDTH, zeroWidth.textLeft, EPS);

        TerminalRenderer.TextRunLayout zeroCols = TerminalRenderer.computeTextRunLayout(3, 0, FONT_WIDTH, 18.f);
        assertEquals(1.f, zeroCols.scaleX, EPS);
        assertEquals(3 * FONT_WIDTH, zeroCols.cellLeft, EPS);
        assertEquals(3 * FONT_WIDTH, zeroCols.cellRight, EPS);
        assertEquals(3 * FONT_WIDTH, zeroCols.textLeft, EPS);
    }

    @Test
    public void computeDecorationBandHandlesNormalFallbackAndClamping() {
        float y = 80.f;
        float baselineY = y - (LINE_SPACING + ASCENT); // 71
        float cellTop = baselineY + ASCENT; // 40

        // Normal JetBrains Mono underline metrics.
        TerminalRenderer.DecorationBand underline = TerminalRenderer.computeDecorationBand(
            baselineY, cellTop, y, UNDERLINE_OFFSET, UNDERLINE_THICKNESS, 1.67f);
        assertEquals(baselineY + UNDERLINE_OFFSET, underline.top, EPS);
        assertEquals(baselineY + UNDERLINE_OFFSET + UNDERLINE_THICKNESS, underline.bottom, EPS);

        // API 28 fallback when rawThickness == 0.
        TerminalRenderer.DecorationBand fallback = TerminalRenderer.computeDecorationBand(
            baselineY, cellTop, y, 3.f, 0.f, 2.f);
        assertEquals(baselineY + 3.f, fallback.top, EPS);
        assertEquals(baselineY + 5.f, fallback.bottom, EPS);

        // Minimum 1px thickness clamping.
        TerminalRenderer.DecorationBand minThick = TerminalRenderer.computeDecorationBand(
            baselineY, cellTop, y, 2.f, 0.2f, 0.3f);
        assertEquals(1.f, minThick.bottom - minThick.top, EPS);

        // Bottom clamping when offset pushes band past cellBottom.
        TerminalRenderer.DecorationBand clampBottom = TerminalRenderer.computeDecorationBand(
            baselineY, cellTop, y, 20.f, 2.f, 2.f);
        assertEquals(y - 2.f, clampBottom.top, EPS);
        assertEquals(y, clampBottom.bottom, EPS);

        // Top clamping when negative offset pushes band above cellTop.
        TerminalRenderer.DecorationBand clampTop = TerminalRenderer.computeDecorationBand(
            baselineY, cellTop, y, -50.f, 2.f, 2.f);
        assertEquals(cellTop, clampTop.top, EPS);
        assertEquals(cellTop + 2.f, clampTop.bottom, EPS);

        // Negative offset for strikethrough stays above baseline inside cell.
        TerminalRenderer.DecorationBand strike = TerminalRenderer.computeDecorationBand(
            baselineY, cellTop, y, STRIKETHRU_OFFSET, STRIKETHRU_THICKNESS, 1.67f);
        assertEquals(baselineY + STRIKETHRU_OFFSET, strike.top, EPS);
        assertEquals(baselineY + STRIKETHRU_OFFSET + STRIKETHRU_THICKNESS, strike.bottom, EPS);
        assertTrue(strike.bottom < baselineY);
    }

    @Test
    public void drawTextRunNarrowCjkDrawsFullWidthDecorationsWithoutScaling() {
        TerminalRenderer renderer = makeRenderer();
        RecordingCanvas canvas = new RecordingCanvas();
        int[] palette = makePalette();
        char[] text = "查".toCharArray();
        int effects = TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE | TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH;
        long style = encodeStyle(TextStyle.COLOR_INDEX_FOREGROUND, 2, effects);
        float y = 80.f;

        renderer.drawTextRun(
            canvas, text, palette, y, 4, 2, 0, text.length, 30.f,
            palette[TextStyle.COLOR_INDEX_CURSOR], TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK,
            style, false
        );

        float cellLeft = 4 * FONT_WIDTH;
        float cellRight = 6 * FONT_WIDTH;
        assertEquals(0, canvas.saveCount);
        assertEquals(0, canvas.scaleXs.size());
        assertEquals(1, canvas.texts.size());
        assertEquals(cellLeft + 3.f, canvas.texts.get(0).x, EPS);
        assertEquals(1.f, canvas.texts.get(0).activeScaleX, EPS);

        // Expect 4 rects: background, block cursor, underline, strikethrough.
        assertEquals(4, canvas.rects.size());
        for (RectCall rect : canvas.rects) {
            assertEquals(cellLeft, rect.left, EPS);
            assertEquals(cellRight, rect.right, EPS);
            assertEquals(1.f, rect.activeScaleX, EPS);
        }
    }

    @Test
    public void drawTextRunBarCursorDoesNotShrinkUnderlineWidth() {
        TerminalRenderer renderer = makeRenderer();
        RecordingCanvas canvas = new RecordingCanvas();
        int[] palette = makePalette();
        char[] text = "查".toCharArray();
        long style = encodeStyle(TextStyle.COLOR_INDEX_FOREGROUND, TextStyle.COLOR_INDEX_BACKGROUND,
            TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE);

        renderer.drawTextRun(
            canvas, text, palette, 80.f, 2, 2, 0, text.length, 30.f,
            palette[TextStyle.COLOR_INDEX_CURSOR], TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR,
            style, false
        );

        float cellLeft = 2 * FONT_WIDTH;
        float cellRight = 4 * FONT_WIDTH;
        // Expect 2 rects: bar cursor (1/4 width), underline (full width).
        assertEquals(2, canvas.rects.size());
        assertEquals(cellLeft, canvas.rects.get(0).left, EPS);
        assertEquals(cellLeft + (cellRight - cellLeft) * 0.25f, canvas.rects.get(0).right, EPS);
        assertEquals(cellLeft, canvas.rects.get(1).left, EPS);
        assertEquals(cellRight, canvas.rects.get(1).right, EPS);
    }

    @Test
    public void drawTextRunWideOverflowScalesOnlyText() {
        TerminalRenderer renderer = makeRenderer();
        RecordingCanvas canvas = new RecordingCanvas();
        int[] palette = makePalette();
        char[] text = "W".toCharArray();
        long style = encodeStyle(TextStyle.COLOR_INDEX_FOREGROUND, 1, TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE);

        renderer.drawTextRun(
            canvas, text, palette, 80.f, 3, 2, 0, text.length, 45.f,
            0, TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK, style, false
        );

        float cellLeft = 3 * FONT_WIDTH;
        float cellRight = 5 * FONT_WIDTH;
        float expectedScale = 2.f / 2.5f;

        assertEquals(1, canvas.saveCount);
        assertEquals(1, canvas.restoreCount);
        assertEquals(1, canvas.scaleXs.size());
        assertEquals(expectedScale, canvas.scaleXs.get(0), EPS);
        assertEquals(List.of("drawRect", "save", "scale", "drawText", "restore", "drawRect"), canvas.ops);

        assertEquals(cellLeft / expectedScale, canvas.texts.get(0).x, EPS);
        assertEquals(expectedScale, canvas.texts.get(0).activeScaleX, EPS);

        // Both background and underline are drawn unscaled across full cell width.
        assertEquals(2, canvas.rects.size());
        for (RectCall rect : canvas.rects) {
            assertEquals(cellLeft, rect.left, EPS);
            assertEquals(cellRight, rect.right, EPS);
            assertEquals(1.f, rect.activeScaleX, EPS);
        }
    }

    @Test
    public void drawTextRunExactWidthDrawsAtCellLeftWithoutScaling() {
        TerminalRenderer renderer = makeRenderer();
        RecordingCanvas canvas = new RecordingCanvas();
        int[] palette = makePalette();
        char[] text = "─".toCharArray();
        long style = encodeStyle(TextStyle.COLOR_INDEX_FOREGROUND, TextStyle.COLOR_INDEX_BACKGROUND, 0);

        renderer.drawTextRun(
            canvas, text, palette, 80.f, 5, 1, 0, text.length, FONT_WIDTH,
            0, TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK, style, false
        );

        assertEquals(0, canvas.saveCount);
        assertEquals(0, canvas.scaleXs.size());
        assertEquals(0, canvas.rects.size());
        assertEquals(1, canvas.texts.size());
        assertEquals(5 * FONT_WIDTH, canvas.texts.get(0).x, EPS);
    }

    @Test
    public void drawTextRunInvisibleSkipsTextAndDecorations() {
        TerminalRenderer renderer = makeRenderer();
        RecordingCanvas canvas = new RecordingCanvas();
        int[] palette = makePalette();
        char[] text = "密".toCharArray();
        int effects = TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE
            | TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH;
        long style = encodeStyle(TextStyle.COLOR_INDEX_FOREGROUND, 2, effects);

        renderer.drawTextRun(
            canvas, text, palette, 80.f, 1, 2, 0, text.length, 30.f,
            palette[TextStyle.COLOR_INDEX_CURSOR], TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK,
            style, false
        );

        assertEquals(0, canvas.texts.size());
        // Only background and cursor rects; no underline or strikethrough rects.
        assertEquals(2, canvas.rects.size());
    }
}

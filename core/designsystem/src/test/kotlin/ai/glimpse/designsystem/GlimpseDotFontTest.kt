package ai.glimpse.designsystem

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class GlimpseDotFontTest {

    @Nested
    inner class GlyphLookup {
        @Test
        fun `table matches the brand JSON dimensions`() {
            assertEquals(5, GlimpseDotFont.COLS)
            assertEquals(7, GlimpseDotFont.ROWS)
            assertEquals(1, GlimpseDotFont.LETTER_SPACING)
            assertEquals(3, GlimpseDotFont.WORD_SPACING)
        }

        @Test
        fun `every A to Z and 0 to 9 has a glyph`() {
            (('A'..'Z') + ('0'..'9')).forEach { c -> assertNotNull(GlimpseDotFont.glyph(c), "missing $c") }
        }

        @Test
        fun `glyph bitmap is row major from the JSON`() {
            // "L": six rows of "#....", then "#####".
            val l = GlimpseDotFont.glyph('L')!!
            assertEquals(35, l.size)
            for (row in 0 until 6) {
                assertTrue(l[row * 5])
                for (col in 1 until 5) assertFalse(l[row * 5 + col])
            }
            for (col in 0 until 5) assertTrue(l[6 * 5 + col])
        }

        @Test
        fun `lowercase resolves to uppercase glyph`() {
            assertArrayEquals(GlimpseDotFont.glyph('G'), GlimpseDotFont.glyph('g'))
        }

        @Test
        fun `punctuation including apostrophe resolves`() {
            listOf('.', ',', '!', '?', '-', ':', '/', '\'', '(', ')', '+', '&', '%', ' ').forEach { c ->
                assertNotNull(GlimpseDotFont.glyph(c), "missing '$c'")
            }
        }

        @Test
        fun `space glyph is blank`() {
            assertTrue(GlimpseDotFont.glyph(' ')!!.none { it })
        }
    }

    @Nested
    inner class Fallback {
        @ParameterizedTest
        @ValueSource(strings = ["SETUP", "settings", "Step 1: Turn on", "100%", "Mic & speech"])
        fun `latin headings render as dots`(text: String) {
            assertTrue(GlimpseDotFont.canRender(text))
            assertTrue(GlimpseDotFont.unsupportedChars(text).isEmpty())
        }

        @ParameterizedTest
        @ValueSource(strings = ["नमस्ते", "₹149", "Done ✅", "Café", "Straße", "\"quoted\"", "a_b"])
        fun `text with missing glyphs falls back to the body font`(text: String) {
            assertFalse(GlimpseDotFont.canRender(text))
        }

        @Test
        fun `unsupported chars are reported in first-seen order without duplicates`() {
            assertEquals(listOf('₹', '_'), GlimpseDotFont.unsupportedChars("₹1_₹2_").toList())
        }

        @Test
        fun `blank text is not rendered as dots`() {
            assertFalse(GlimpseDotFont.canRender(""))
            assertFalse(GlimpseDotFont.canRender("   "))
        }

        @Test
        fun `uncased unknown characters have no glyph`() {
            assertNull(GlimpseDotFont.glyph('न'))
        }
    }

    @Nested
    inner class WidthMaths {
        @Test
        fun `word width is glyphs plus letter spacing`() {
            assertEquals(0, GlimpseDotFont.wordWidth(""))
            assertEquals(5, GlimpseDotFont.wordWidth("A"))
            assertEquals(11, GlimpseDotFont.wordWidth("AB"))
            // "GLIMPSE": 7 * 5 + 6 * 1 = 41, the width brand/generate.py uses for the wordmark.
            assertEquals(41, GlimpseDotFont.wordWidth("GLIMPSE"))
        }

        @Test
        fun `line width adds word spacing between words and collapses repeated spaces`() {
            // "HI" = 11, "YOU" = 17, gap 3.
            assertEquals(31, GlimpseDotFont.lineWidth("HI YOU"))
            assertEquals(31, GlimpseDotFont.lineWidth("  HI    YOU  "))
            assertEquals(0, GlimpseDotFont.lineWidth("   "))
        }

        @Test
        fun `chars that fit never drops below one`() {
            assertEquals(1, GlimpseDotFont.charsThatFit(0))
            assertEquals(1, GlimpseDotFont.charsThatFit(10))
            assertEquals(2, GlimpseDotFont.charsThatFit(11))
            assertEquals(7, GlimpseDotFont.charsThatFit(41))
        }

        @Test
        fun `height accounts for line spacing`() {
            assertEquals(0, GlimpseDotFont.heightFor(0))
            assertEquals(7, GlimpseDotFont.heightFor(1))
            assertEquals(7 + 2 + 7, GlimpseDotFont.heightFor(2))
        }
    }

    @Nested
    inner class Wrapping {
        @Test
        fun `fits on one line when wide enough`() {
            assertEquals(listOf("STEP ONE"), GlimpseDotFont.wrap("STEP ONE", 100))
        }

        @Test
        fun `wraps at word boundaries when narrow`() {
            // "STEP" = 23, "STEP ONE" = 23 + 3 + 17 = 43.
            assertEquals(listOf("STEP", "ONE"), GlimpseDotFont.wrap("STEP ONE", 42))
            assertEquals(listOf("STEP ONE"), GlimpseDotFont.wrap("STEP ONE", 43))
        }

        @Test
        fun `breaks a word that is wider than the line so nothing clips`() {
            // 41 columns needed, only 3 chars (17 columns) fit per line.
            val lines = GlimpseDotFont.wrap("GLIMPSE", 17)
            assertEquals(listOf("GLI", "MPS", "E"), lines)
            lines.forEach { assertTrue(GlimpseDotFont.lineWidth(it) <= 17) }
        }

        @Test
        fun `newline forces a break`() {
            assertEquals(listOf("A", "B"), GlimpseDotFont.wrap("A\nB"))
        }

        @Test
        fun `no line exceeds the limit at any width`() {
            val text = "TURN ON THE GLIMPSE ACCESSIBILITY SERVICE"
            for (limit in 5..200) {
                GlimpseDotFont.wrap(text, limit).forEach { line ->
                    assertTrue(GlimpseDotFont.lineWidth(line) <= limit, "limit $limit, line '$line'")
                }
            }
        }
    }

    @Nested
    inner class Layout {
        @Test
        fun `layout box matches width maths`() {
            val layout = GlimpseDotFont.layout("HI YOU")
            assertEquals(31, layout.columns)
            assertEquals(7, layout.rows)
            assertEquals(listOf("HI YOU"), layout.lines)
        }

        @Test
        fun `letter spacing columns stay dark`() {
            val layout = GlimpseDotFont.layout("HH")
            for (row in 0 until 7) assertFalse(layout.isLit(5, row))
            // "H" has lit dots in its first and last columns.
            assertTrue(layout.isLit(0, 0))
            assertTrue(layout.isLit(6, 0))
        }

        @Test
        fun `lit count equals sum of glyph dots`() {
            val expected = "OK".sumOf { c -> GlimpseDotFont.glyph(c)!!.count { it } }
            assertEquals(expected, GlimpseDotFont.layout("OK").litCount)
        }

        @Test
        fun `centered short line is offset by half the slack`() {
            // Lines "ABC" (17) and "A" (5): "A" starts at (17 - 5) / 2 = 6.
            val layout = GlimpseDotFont.layout("ABC\nA", align = DotAlign.Center)
            assertEquals(17, layout.columns)
            val secondLineTop = 7 + GlimpseDotFont.LINE_SPACING
            // "A" bottom row "#...#": first lit column is the glyph's left edge.
            val firstLit = (0 until layout.columns).first { layout.isLit(it, secondLineTop + 6) }
            assertEquals(6, firstLit)
        }
    }

    @Nested
    inner class MarkAndReveal {
        @Test
        fun `mark is 13 by 9 with exactly one glint dot`() {
            assertEquals(13, GlimpseMark.columns)
            assertEquals(9, GlimpseMark.rows)
            var glints = 0
            for (r in 0 until GlimpseMark.rows) for (c in 0 until GlimpseMark.columns) {
                if (GlimpseMark.dot(c, r) == MarkDot.Glint) glints++
            }
            assertEquals(1, glints)
            assertEquals(MarkDot.Glint, GlimpseMark.dot(7, 3))
        }

        @Test
        fun `reveal runs at 12 ms per column and is capped at 400 ms`() {
            assertEquals(0, DotReveal.durationMs(0))
            assertEquals(12 * 23, DotReveal.durationMs(23))
            assertEquals(400, DotReveal.durationMs(41))
            assertEquals(400, DotReveal.durationMs(1_000))
        }
    }
}

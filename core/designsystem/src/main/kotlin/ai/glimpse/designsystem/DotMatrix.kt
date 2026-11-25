package ai.glimpse.designsystem

/**
 * Glimpse Dot 5x7: glyph lookup, fallback detection and layout maths.
 *
 * Pure Kotlin. The Compose renderer in `:app` only draws what [layout] returns, so every
 * width and wrapping decision here is unit-tested on the JVM.
 *
 * Units are *dot columns* and *dot rows*; the renderer multiplies by the dot pitch.
 */
object GlimpseDotFont {
    const val COLS: Int = GeneratedDotFont.COLS
    const val ROWS: Int = GeneratedDotFont.ROWS
    const val LETTER_SPACING: Int = GeneratedDotFont.LETTER_SPACING
    const val WORD_SPACING: Int = GeneratedDotFont.WORD_SPACING

    /** Empty dot rows between wrapped lines. Not part of the JSON, a layout choice. */
    const val LINE_SPACING: Int = 2

    private val glyphs: Map<Char, BooleanArray> = GeneratedDotFont.GLYPHS.mapValues { (_, rows) ->
        BooleanArray(COLS * ROWS) { i -> rows[i / COLS][i % COLS] == '#' }
    }

    /** All characters the table can draw (uppercase only; lowercase maps onto these). */
    val supportedChars: Set<Char> get() = glyphs.keys

    /** Normalises a character to the alphabet's case: lowercase renders as uppercase. */
    fun normalize(c: Char): Char = c.uppercaseChar()

    /**
     * The 5x7 bitmap for [c] in row-major order, or null when the alphabet lacks it.
     * Lowercase letters resolve to their uppercase glyph.
     */
    fun glyph(c: Char): BooleanArray? = glyphs[normalize(c)]

    fun isSupported(c: Char): Boolean = c == '\n' || glyph(c) != null

    /**
     * True when every character of [text] can be drawn as dots. When false, the caller
     * must render the whole text in the body font instead (never blank dots), so Hindi,
     * ₹ and emoji stay readable.
     */
    fun canRender(text: String): Boolean = text.isNotBlank() && text.all(::isSupported)

    /** Characters in [text] that the alphabet cannot draw, in first-seen order. */
    fun unsupportedChars(text: String): Set<Char> = text.filterNot(::isSupported).toCollection(LinkedHashSet())

    /** Width of one word: glyphs plus [LETTER_SPACING] between them. */
    fun wordWidth(word: String): Int =
        if (word.isEmpty()) 0 else word.length * COLS + (word.length - 1) * LETTER_SPACING

    /** Width of one line of words separated by [WORD_SPACING] columns. */
    fun lineWidth(line: String): Int {
        val words = splitWords(line)
        if (words.isEmpty()) return 0
        return words.sumOf(::wordWidth) + (words.size - 1) * WORD_SPACING
    }

    /** Number of characters that fit in [maxColumns]; always at least one. */
    fun charsThatFit(maxColumns: Int): Int =
        ((maxColumns + LETTER_SPACING) / (COLS + LETTER_SPACING)).coerceAtLeast(1)

    /** Height in rows of [lineCount] lines. */
    fun heightFor(lineCount: Int): Int =
        if (lineCount <= 0) 0 else lineCount * ROWS + (lineCount - 1) * LINE_SPACING

    /**
     * Greedy word wrap into lines no wider than [maxColumns]. A word wider than the
     * line is broken between characters so nothing is ever clipped, at any font scale.
     * Runs of spaces collapse to one word gap; `\n` forces a break.
     */
    fun wrap(text: String, maxColumns: Int = Int.MAX_VALUE): List<String> {
        val limit = maxColumns.coerceAtLeast(COLS)
        val lines = mutableListOf<String>()
        for (paragraph in text.split('\n')) {
            var current = ""
            for (rawWord in splitWords(paragraph)) {
                for (word in breakWord(rawWord, limit)) {
                    val candidate = if (current.isEmpty()) word else "$current $word"
                    if (current.isEmpty() || lineWidth(candidate) <= limit) {
                        current = candidate
                    } else {
                        lines += current
                        current = word
                    }
                }
            }
            lines += current
        }
        return lines
    }

    /** Lays out [text] as a dot bitmap; see [DotLayout]. */
    fun layout(
        text: String,
        maxColumns: Int = Int.MAX_VALUE,
        align: DotAlign = DotAlign.Start,
    ): DotLayout {
        val lines = wrap(text, maxColumns)
        val width = lines.maxOfOrNull(::lineWidth) ?: 0
        val height = heightFor(lines.size)
        val lit = BooleanArray(width * height)
        lines.forEachIndexed { lineIndex, line ->
            val top = lineIndex * (ROWS + LINE_SPACING)
            var x = when (align) {
                DotAlign.Start -> 0
                DotAlign.Center -> (width - lineWidth(line)) / 2
            }
            splitWords(line).forEachIndexed { wordIndex, word ->
                if (wordIndex > 0) x += WORD_SPACING
                word.forEachIndexed { charIndex, c ->
                    if (charIndex > 0) x += LETTER_SPACING
                    val g = glyph(c)
                    if (g != null) {
                        for (r in 0 until ROWS) for (col in 0 until COLS) {
                            if (g[r * COLS + col]) lit[(top + r) * width + x + col] = true
                        }
                    }
                    x += COLS
                }
            }
        }
        return DotLayout(lines, width, height, lit)
    }

    private fun splitWords(line: String): List<String> = line.split(' ').filter { it.isNotEmpty() }

    private fun breakWord(word: String, limit: Int): List<String> =
        if (wordWidth(word) <= limit) listOf(word) else word.chunked(charsThatFit(limit))
}

enum class DotAlign { Start, Center }

/**
 * A laid-out dot bitmap: [columns] x [rows] cells, row-major, true = lit.
 * Unlit cells inside the box form the optional "LED field".
 */
class DotLayout internal constructor(
    val lines: List<String>,
    val columns: Int,
    val rows: Int,
    private val lit: BooleanArray,
) {
    fun isLit(column: Int, row: Int): Boolean = lit[row * columns + column]

    val litCount: Int get() = lit.count { it }
}

/** What a cell of the eye mark is. */
enum class MarkDot { Off, Ink, Glint }

/** The Glimpse eye mark from `brand/dotmatrix-5x7.json`. */
object GlimpseMark {
    val rows: Int = GeneratedDotFont.MARK.size
    val columns: Int = GeneratedDotFont.MARK.first().length

    private val cells: Array<MarkDot> = Array(rows * columns) { i ->
        when (GeneratedDotFont.MARK[i / columns][i % columns]) {
            '#' -> MarkDot.Ink
            '*' -> MarkDot.Glint
            else -> MarkDot.Off
        }
    }

    fun dot(column: Int, row: Int): MarkDot = cells[row * columns + column]
}

/**
 * Dot-reveal timing: columns light left to right at the brand rate, capped so the
 * whole reveal never exceeds the brand maximum (400 ms).
 */
object DotReveal {
    fun durationMs(columns: Int, motion: BrandMotion = BrandTokens.motion): Int =
        (columns * motion.dotRevealMsPerColumn).coerceIn(0, motion.dotRevealMaxMs)
}

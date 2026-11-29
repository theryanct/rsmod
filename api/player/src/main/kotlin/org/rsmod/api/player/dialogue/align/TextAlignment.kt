package org.rsmod.api.player.dialogue.align

import jakarta.inject.Inject
import org.rsmod.api.config.refs.fontmetrics
import org.rsmod.game.type.font.FontMetricsTypeList
import org.rsmod.game.type.font.UnpackedFontMetricsType

public class TextAlignment @Inject constructor(fonts: FontMetricsTypeList) {
    private val dialogueFont by lazy { fonts[fontmetrics.q8_full] }

    public fun generateChatPageList(text: String): List<Page> {
        return generatePageList(text, CHAT_MAX_LINE_PIXEL_WIDTH, dialogueFont)
    }

    public fun generateMesPageList(text: String): List<Page> {
        return generatePageList(text, MESBOX_MAX_LINE_PIXEL_WIDTH, dialogueFont)
    }

    /**
     * Splits [text] into pages of up to [LINES_PER_PAGE] lines. Any length pages (the old fixed
     * 8-line buffer threw past two pages and killed the dialogue, e.g. Shilo's tattered scroll).
     */
    public fun generatePageList(
        text: String,
        lineWidth: Int,
        font: UnpackedFontMetricsType,
    ): List<Page> {
        val lines = ArrayList<String>(LINES_PER_PAGE * 2)
        val lineCount = font.splitText(text, lineWidth, lines)
        if (lineCount == 0) {
            return listOf(Page("", 0))
        }
        return (0 until lineCount step LINES_PER_PAGE).map { start ->
            val end = minOf(start + LINES_PER_PAGE, lineCount)
            Page(lines.joinToPageString(start until end), end - start)
        }
    }

    private fun UnpackedFontMetricsType.splitText(
        text: String,
        widthPerLine: Int,
        lineBuffer: MutableList<String>,
    ): Int {
        val lineBuilder = StringBuilder(100)
        var lineWidth = 0
        var lineStart = 0
        var lastWordIndex = -1
        var wordWidth = 0
        var extraSpacing: Byte = 0
        var tagStart: Int = -1
        var prevChar: Char = 0.toChar()
        var lineCount = 0
        for (index in text.indices) {
            var char = text[index]

            if (char == '<') {
                tagStart = index
                continue
            }

            if (char == '>' && tagStart != -1) {
                val tag = text.substring(tagStart + 1, index)
                tagStart = -1
                lineBuilder.append('<').append(tag).append('>')
                when (tag) {
                    "br" -> {
                        lineBuffer += lineBuilder.substring(lineStart)
                        lineCount++
                        lineStart = lineBuilder.length
                        lineWidth = 0
                        lastWordIndex = -1
                        prevChar = 0.toChar()
                    }
                    "lt" -> {
                        lineWidth += getAdjustedGlyphAdvance('<')
                        if (kerning.isNotEmpty() && prevChar != 0.toChar()) {
                            lineWidth += kerning[(prevChar.code shl 8) + 60]
                        }
                        prevChar = '<'
                    }
                    "gt" -> {
                        lineWidth += getAdjustedGlyphAdvance('>')
                        if (kerning.isNotEmpty() && prevChar != 0.toChar()) {
                            lineWidth += kerning[(prevChar.code shl 8) + 62]
                        }
                        prevChar = '>'
                    }
                    else ->
                        if (tag.startsWith("img=")) {
                            // TODO: load width from mod_icons
                            //  val imgId = tag.substring(4).toInt()
                            //  glyphs[imgId].getWidth()
                            lineWidth += 13
                            prevChar = 0.toChar()
                        }
                }
                char = 0.toChar()
            }

            if (tagStart == -1) {
                if (char != 0.toChar()) {
                    lineBuilder.append(char)
                    lineWidth += getAdjustedGlyphAdvance(char)
                    if (kerning.isNotEmpty() && prevChar != 0.toChar()) {
                        lineWidth += kerning[(prevChar.code shl 8) or char.code]
                    }
                    prevChar = char
                }

                if (char == ' ') {
                    lastWordIndex = lineBuilder.length
                    wordWidth = lineWidth
                    extraSpacing = 1
                }

                if (lineWidth > widthPerLine && lastWordIndex >= 0) {
                    lineBuffer += lineBuilder.substring(lineStart, lastWordIndex - extraSpacing)
                    lineCount++
                    lineStart = lastWordIndex
                    lastWordIndex = -1
                    lineWidth -= wordWidth
                    prevChar = 0.toChar()
                }

                if (char == '-') {
                    lastWordIndex = lineBuilder.length
                    wordWidth = lineWidth
                    extraSpacing = 0
                }
            }
        }
        val line = lineBuilder.toString()
        if (line.length > lineStart) {
            lineBuffer += line.substring(lineStart)
            lineCount++
        }
        return lineCount
    }

    private fun UnpackedFontMetricsType.getAdjustedGlyphAdvance(char: Char): Int {
        val adjustedChar = if (char == 160.toChar()) ' ' else char
        return glyphAdvances[adjustedChar.code and 0xFF]
    }

    private fun List<String>.joinToPageString(indexRangeExclusive: IntRange): String =
        indexRangeExclusive.joinToString(separator = "") { index ->
            this[index] + if (index < indexRangeExclusive.last) LINE_SEPARATOR else ""
        }

    public fun chatLineHeight(lineCount: Int): Int =
        when (lineCount) {
            2 -> CHAT_TWO_LINE_LINE_HEIGHT
            3 -> CHAT_THREE_LINE_LINE_HEIGHT
            else -> CHAT_DEFAULT_LINE_HEIGHT
        }

    public fun mesLineHeight(lineCount: Int): Int =
        when (lineCount) {
            2 -> MESBOX_TWO_LINE_LINE_HEIGHT
            3 -> MESBOX_THREE_LINE_LINE_HEIGHT
            4 -> MESBOX_FOUR_LINE_LINE_HEIGHT
            else -> MESBOX_DEFAULT_LINE_HEIGHT
        }

    public data class Page(val text: String, val lineCount: Int)

    private companion object {
        private const val LINES_PER_PAGE: Int = 4

        private const val CHAT_MAX_LINE_PIXEL_WIDTH: Int = 380
        private const val MESBOX_MAX_LINE_PIXEL_WIDTH: Int = 470

        private const val CHAT_DEFAULT_LINE_HEIGHT: Int = 16
        private const val CHAT_TWO_LINE_LINE_HEIGHT: Int = 28
        private const val CHAT_THREE_LINE_LINE_HEIGHT: Int = 20

        private const val MESBOX_DEFAULT_LINE_HEIGHT: Int = 0
        private const val MESBOX_TWO_LINE_LINE_HEIGHT: Int = 31
        private const val MESBOX_THREE_LINE_LINE_HEIGHT: Int = 24
        private const val MESBOX_FOUR_LINE_LINE_HEIGHT: Int = 17

        /**
         * Used as a separator for each line in a dialogue page. This _can_ be left as whitespace as
         * this is handled on the client's end as well. However, we send it for emulation.
         */
        private const val LINE_SEPARATOR: String = "<br>"
    }
}

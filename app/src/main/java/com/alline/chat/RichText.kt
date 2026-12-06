package com.alline.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration

/**
 * Bold, italic, underline, strikethrough and colour in a message.
 *
 * The formatting travels INSIDE the end-to-end encrypted text, because a field
 * beside it would be readable by the server. It sits after the message as a
 * trailer of Unicode tag characters, which render as nothing, so a client that
 * has never heard of this shows the plain words:
 *
 *   text + U+E0001 + payload shifted to U+E0000.. + U+E007F
 *   payload = "b0,5;i2,4;c3,9,FF3B30"   (kind start,end[,colour], UTF-16 offsets)
 *
 * Only U+E0001 marks a trailer: emoji flags also use tag characters, so never
 * strip by range. The web reader is `richDecode` in home.js; keep them in step.
 */
object RichText {
    data class Style(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
        /** 0xRRGGBB, or null for the bubble's own colour. */
        val color: Int? = null
    )

    val Plain = Style()

    data class Decoded(val text: String, val styles: List<Style>)

    private const val TAG_BASE = 0xE0000
    private val START = String(Character.toChars(0xE0001))
    private val END = String(Character.toChars(0xE007F))
    private val ENTRY = Regex("([bius])(\\d+),(\\d+)|c(\\d+),(\\d+),([0-9A-Fa-f]{6})")

    /** The words alone, for copying, previews and anything else that isn't a bubble. */
    fun plain(raw: String): String {
        val at = raw.lastIndexOf(START)
        return if (at < 0) raw else raw.substring(0, at)
    }

    fun decode(raw: String): Decoded {
        val at = raw.lastIndexOf(START)
        if (at < 0) return Decoded(raw, emptyList())
        val text = raw.substring(0, at)
        // A reply preview can cut the trailer short: keep the words, drop the rest.
        if (!raw.endsWith(END)) return Decoded(text, emptyList())
        val payload = StringBuilder()
        var i = at + START.length
        val stop = raw.length - END.length
        while (i < stop) {
            val cp = raw.codePointAt(i)
            payload.append((cp - TAG_BASE).toChar())
            i += Character.charCount(cp)
        }
        val styles = MutableList(text.length) { Plain }
        ENTRY.findAll(payload).forEach { m ->
            val isColor = m.groupValues[1].isEmpty()
            val from = (if (isColor) m.groupValues[4] else m.groupValues[2]).toIntOrNull() ?: return@forEach
            val to = ((if (isColor) m.groupValues[5] else m.groupValues[3]).toIntOrNull() ?: return@forEach)
                .coerceAtMost(text.length)
            for (c in from until to) {
                val s = styles[c]
                styles[c] = when (m.groupValues[1]) {
                    "b" -> s.copy(bold = true)
                    "i" -> s.copy(italic = true)
                    "u" -> s.copy(underline = true)
                    "s" -> s.copy(strike = true)
                    else -> s.copy(color = m.groupValues[6].toInt(16))
                }
            }
        }
        return Decoded(text, styles)
    }

    /** [text] with its formatting attached; just [text] when nothing is formatted. */
    fun encode(text: String, styles: List<Style>): String {
        val n = minOf(text.length, styles.size)
        if ((0 until n).all { styles[it] == Plain }) return text
        val entries = mutableListOf<String>()
        fun runs(kind: Char, on: (Style) -> Boolean) {
            var i = 0
            while (i < n) {
                if (!on(styles[i])) { i++; continue }
                val from = i
                while (i < n && on(styles[i])) i++
                entries += "$kind$from,$i"
            }
        }
        runs('b') { it.bold }
        runs('i') { it.italic }
        runs('u') { it.underline }
        runs('s') { it.strike }
        var i = 0
        while (i < n) {
            val c = styles[i].color
            if (c == null) { i++; continue }
            val from = i
            while (i < n && styles[i].color == c) i++
            entries += "c$from,$i,%06X".format(c and 0xFFFFFF)
        }
        val out = StringBuilder(text).append(START)
        for (ch in entries.joinToString(";")) out.appendCodePoint(TAG_BASE + ch.code)
        return out.append(END).toString()
    }

    /** Carry the per-character styles across an edit; new characters take [typing]. */
    fun edited(old: List<Style>, oldText: String, newText: String, typing: Style): List<Style> {
        var head = 0
        val most = minOf(oldText.length, newText.length)
        while (head < most && oldText[head] == newText[head]) head++
        var tail = 0
        while (tail < most - head && oldText[oldText.length - 1 - tail] == newText[newText.length - 1 - tail]) tail++
        fun at(i: Int) = old.getOrElse(i) { Plain }
        return List(newText.length) { i ->
            when {
                i < head -> at(i)
                i >= newText.length - tail -> at(oldText.length - (newText.length - i))
                else -> typing
            }
        }
    }

    /** Laid over [base]. With [ink], colours lean toward it to stay legible on any bubble. */
    fun annotate(base: AnnotatedString, styles: List<Style>, ink: Color? = null): AnnotatedString {
        if (styles.isEmpty()) return base
        return buildAnnotatedString {
            append(base)
            val n = minOf(base.length, styles.size)
            var i = 0
            while (i < n) {
                val s = styles[i]
                val from = i
                while (i < n && styles[i] == s) i++
                if (s != Plain) addStyle(spanOf(s, ink), from, i)
            }
        }
    }

    private fun spanOf(s: Style, ink: Color?): SpanStyle {
        val lines = listOfNotNull(
            TextDecoration.Underline.takeIf { s.underline },
            TextDecoration.LineThrough.takeIf { s.strike }
        )
        return SpanStyle(
            color = s.color?.let {
                val c = Color(0xFF000000.toInt() or it)
                if (ink != null) lerp(c, ink, 0.3f) else c
            } ?: Color.Unspecified,
            fontWeight = if (s.bold) FontWeight.Bold else null,
            fontStyle = if (s.italic) FontStyle.Italic else null,
            // SF ships no italic cut, so italic has to be slanted from the upright.
            fontSynthesis = if (s.bold || s.italic) FontSynthesis.All else null,
            textDecoration = if (lines.isEmpty()) null else TextDecoration.combine(lines)
        )
    }
}

/** The draft as it will read: URLs marked, formatting applied. */
class RichDraftTransformation(
    private val styles: List<RichText.Style>,
    private val linkColor: Color
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText = TransformedText(
        RichText.annotate(linkAnnotatedText(text.text, linkColor), styles),
        OffsetMapping.Identity
    )
}

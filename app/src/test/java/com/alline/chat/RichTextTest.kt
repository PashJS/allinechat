package com.alline.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextTest {
    private val bold = RichText.Style(bold = true)
    private val p = RichText.Plain

    @Test fun plainTextIsLeftAlone() {
        assertEquals("hello", RichText.encode("hello", List(5) { p }))
        assertEquals("hello", RichText.decode("hello").text)
    }

    @Test fun formattingRoundTrips() {
        val red = RichText.Style(bold = true, underline = true, strike = true, italic = true, color = 0xFF3B30)
        val styles = listOf(p, bold, bold, red, red, p)
        val wire = RichText.encode("héllo!", styles)
        assertTrue(wire.startsWith("héllo!"))
        assertEquals("héllo!", RichText.plain(wire))
        val back = RichText.decode(wire)
        assertEquals("héllo!", back.text)
        assertEquals(styles, back.styles)
    }

    /** The web reader in home.js is checked against this exact string. */
    @Test fun wireFormatIsStable() {
        val wire = RichText.encode("Hi there", List(2) { bold } + List(6) { p })
        val tags = wire.removePrefix("Hi there")
        val decoded = StringBuilder()
        var i = 0
        while (i < tags.length) {
            val cp = tags.codePointAt(i)
            decoded.append(if (cp == 0xE0001) '<' else if (cp == 0xE007F) '>' else (cp - 0xE0000).toChar())
            i += Character.charCount(cp)
        }
        assertEquals("<b0,2>", decoded.toString())
    }

    @Test fun emojiFlagsSurvive() {
        val england = "🏴󠁧󠁢󠁥󠁮󠁧󠁿"
        assertEquals(england, RichText.plain(england))
        assertEquals(england, RichText.decode(england).text)
        val wire = RichText.encode(england, List(england.length) { bold })
        assertEquals(england, RichText.decode(wire).text)
    }

    @Test fun aCutOffTrailerKeepsTheWords() {
        val wire = RichText.encode("Hi", listOf(bold, bold))
        val cut = wire.dropLast(4)
        val back = RichText.decode(cut)
        assertEquals("Hi", back.text)
        assertTrue(back.styles.isEmpty())
    }

    @Test fun badOffsetsCannotCrash() {
        val raw = RichText.encode("Hi", listOf(bold, bold)).replace("Hi", "H")
        val back = RichText.decode(raw)
        assertEquals("H", back.text)
        assertEquals(1, back.styles.size)
    }

    @Test fun typingInsideKeepsNeighbours() {
        val before = listOf(bold, bold, p)
        val after = RichText.edited(before, "abc", "aXbc", p)
        assertEquals(listOf(bold, p, bold, p), after)
        assertEquals(listOf(bold, p), RichText.edited(before, "abc", "ac", p))
        assertFalse(RichText.edited(before, "abc", "abcd", bold).last() == p)
    }
}

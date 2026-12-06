package com.alline.liquidglass.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu's behaviour, its motion stepped by hand at 60 Hz. */
class GlassMenuStateTest {
    private val d = Density(3f)
    private val picked = mutableListOf<String>()
    private val sections = listOf(
        GlassMenuSection(listOf(GlassMenuItem("Copy") { picked += "Copy" }, GlassMenuItem("Share") { picked += "Share" }), compact = true),
        GlassMenuSection(listOf(GlassMenuItem("Select") { picked += "Select" }, GlassMenuItem("New Folder") { picked += "New Folder" })),
        GlassMenuSection(
            listOf(
                GlassMenuItem(
                    "Sort By", subtitle = "Name",
                    submenu = listOf(GlassMenuSection(listOf(GlassMenuItem("Name") { picked += "Name" }, GlassMenuItem("Date") { picked += "Date" }))),
                ),
            ),
        ),
    )
    private val anchor = Rect(1080f - 48f - 144f, 180f, 1080f - 48f, 324f)
    private val button = GlassState()
    private var ticks = 0

    private fun menu(): GlassMenuState {
        val m = GlassMenuState(CoroutineScope(Dispatchers.Unconfined), reduceMotion = false)
        m.animate = false
        m.place(anchor)
        m.update(sections, GlassSymbols.More, 22.dp, button, GlassStyles.Regular)
        val layout = layoutMenu(sections, 750f, d)
        m.panelLayout = layout
        m.panelRect = placeMenu(anchor, layout.size, Size(1080f, 2400f), 24f, 0f, 0f).first
        m.touchSlop = 24f
        m.haptic = { ticks++ }
        return m
    }

    /** Centre of the panel row or cell named [label], in host px. */
    private fun GlassMenuState.at(label: String): Offset {
        val slot = panelLayout!!.slots.first { it.item?.label == label }
        return slot.rect.center + panelRect.topLeft
    }

    /**
     * Apple's menu opening, measured frame by frame from Apple's footage (WWDC25 "Meet Liquid
     * Glass", toolbar demo, 29.97 fps, onset at frame 50.6): how far its width, height and
     * centre had got from the button to the menu at each frame.
     */
    private val appleWidth = mapOf(53 to .29f, 54 to .53f, 55 to .72f, 56 to .84f, 57 to .92f, 58 to .98f, 59 to 1.02f,
        60 to 1.04f, 61 to 1.06f, 62 to 1.06f, 63 to 1.05f, 64 to 1.04f, 65 to 1.02f, 66 to 1.01f, 67 to 1.00f)
    private val appleHeight = mapOf(52 to .15f, 53 to .31f, 54 to .48f, 55 to .60f, 56 to .71f, 57 to .79f, 58 to .84f,
        59 to .88f, 60 to .92f, 61 to .94f, 62 to .96f, 63 to .97f, 64 to .98f, 65 to .98f, 66 to .99f, 67 to .99f)
    private val appleCentre = mapOf(52 to .24f, 53 to .51f, 54 to .77f, 55 to 1.01f, 56 to 1.16f, 57 to 1.22f, 58 to 1.24f,
        59 to 1.20f, 60 to 1.15f, 61 to 1.08f, 62 to 1.03f, 63 to .98f, 64 to .95f, 65 to .93f, 66 to .92f, 67 to .92f,
        70 to .94f, 73 to .97f, 76 to 1.0f)

    @Test
    fun opensAsApplesMenuDoes() {
        val m = menu()
        m.open()
        assertTrue(m.showing && m.isOpen)
        // the button's glass is the menu's from the first frame
        assertEquals(0f, button.materialize, 0f)
        var t = 0f
        for (f in 51..76) {
            val at = (f - 50.6f) / 29.97f
            m.advance(at - t)
            t = at
            appleWidth[f]?.let { assertEquals("width at frame $f", it, m.widthProgress, 0.05f) }
            appleHeight[f]?.let { assertEquals("height at frame $f", it, m.progress, 0.03f) }
            appleCentre[f]?.let { assertEquals("place at frame $f", it, m.travelProgress, 0.08f) }
        }
        // the rows have come into focus, and it has all settled within a second
        m.advance(1f - t)
        assertEquals(1f, m.revealProgress, 0.01f)
        assertEquals(1f, m.widthProgress, 0.005f)
        assertEquals(1f, m.progress, 0.005f)
        assertEquals(1f, m.travelProgress, 0.01f)
    }

    @Test
    fun theRowsComeIntoFocusOnlyOnceTheGlassIsMostlyOut() {
        val m = menu()
        m.open()
        var first = -1f
        var t = 0f
        while (t < 1f) {
            m.advance(1f / 60f)
            t += 1f / 60f
            if (first < 0f && m.revealProgress > 0.01f) {
                first = t
                assertTrue("width ${m.widthProgress}", m.widthProgress >= GlassMenuState.REVEAL_AT)
            }
        }
        // Apple's show at frame 56, 0.18 s in
        assertTrue("rows from $first s", first in 0.12f..0.2f)
    }

    @Test
    fun closesIntoItsButtonAsApplesDoesAndTheButtonTakesItBack() {
        val m = menu()
        m.open()
        m.advance(1f)
        m.dismiss()
        assertFalse(m.isOpen)
        var last = m.widthProgress
        var frames = 0
        while (m.showing && frames < 120) {
            m.advance(1f / 60f)
            frames++
            // it falls straight in, never growing back out
            assertTrue(m.widthProgress <= last + 1e-4f)
            last = m.widthProgress
        }
        assertFalse(m.showing)
        // Apple's drop merges back 0.27-0.33 s in (frames 111-113)
        val at = frames / 60f
        assertTrue("hands over at $at s", at in 0.25f..0.36f)
        assertEquals(1f, button.materialize, 0f)
        // the button took the drop as it was, a little bigger, lit, and settles into itself
        assertTrue("lands bigger: ${button.scaleX}", button.scaleX > 1.02f)
        assertTrue(button.whiten > 0f)
        m.advance(1f)
        assertEquals(1f, button.scaleX, 0.002f)
        assertEquals(1f, button.scaleY, 0.002f)
        assertEquals(0f, button.offset.getDistance(), 0.5f)
        assertEquals(0f, button.whiten, 0f)
    }

    @Test
    fun pressDragReleasePicksARow() {
        val m = menu()
        m.down(anchor.center, fromTrigger = true)
        m.advance(0.3f)
        m.move(m.at("Select"))
        m.move(m.at("New Folder"))
        assertEquals(2, ticks)
        m.up(m.at("New Folder"))
        assertEquals(listOf("New Folder"), picked)
        assertFalse(m.isOpen)
    }

    @Test
    fun aTapOnTheButtonLeavesItOpenToTap() {
        val m = menu()
        m.down(anchor.center, fromTrigger = true)
        m.up(anchor.center + Offset(3f, 2f))
        assertTrue(m.isOpen)
        assertTrue(picked.isEmpty())
        m.advance(0.6f)
        // then a tap on a row picks it, with no tick (only sliding onto rows ticks)
        m.down(m.at("Select"), fromTrigger = false)
        m.up(m.at("Select"))
        assertEquals(listOf("Select"), picked)
        assertEquals(0, ticks)
    }

    @Test
    fun aTouchOutsideClosesItAndDoesNothingElse() {
        val m = menu()
        m.open()
        m.advance(0.6f)
        m.down(Offset(40f, 2000f), fromTrigger = false)
        m.up(Offset(40f, 2000f))
        assertFalse(m.isOpen)
        assertTrue(picked.isEmpty())
    }

    @Test
    fun whatAPickChangesShowsOnceTheMenuHasClosed() {
        val m = menu()
        m.open()
        m.advance(0.6f)
        m.down(m.at("Select"), fromTrigger = false)
        m.up(m.at("Select"))
        val changed = sections.drop(1)
        m.update(changed, GlassSymbols.More, 22.dp, button, GlassStyles.Regular)
        assertEquals(sections, m.sections)
        m.advance(1f)
        assertFalse(m.showing)
        assertEquals(changed, m.sections)
    }

    @Test
    fun submenuOpensOverItsRowAndCloses() {
        val m = menu()
        m.open()
        m.advance(0.6f)
        m.down(m.at("Sort By"), fromTrigger = false)
        m.up(m.at("Sort By"))
        assertTrue(m.isOpen)
        assertNotNull(m.level)
        assertEquals("Sort By", m.level!!.item.label)
        m.advance(0.6f)
        assertEquals(1f, m.subProgress, 0.01f)
        m.closeLevel()
        m.advance(0.6f)
        assertNull(m.level)
        assertTrue(m.isOpen)
    }

    @Test
    fun closingFromASubmenuTakesItAlong() {
        val m = menu()
        m.open()
        m.advance(0.6f)
        m.openLevel(sections[2].items[0], m.panelLayout!!.slots.first { it.item?.label == "Sort By" }.rect)
        m.advance(0.6f)
        m.dismiss()
        m.advance(1f)
        assertFalse(m.showing)
        assertNull(m.level)
        assertEquals(0f, m.subProgress, 0f)
    }

    @Test
    fun pastTheEdgeTheGlassStretchesAfterTheFingerAndBack() {
        val m = menu()
        m.stretchLimit = 84f
        m.down(anchor.center, fromTrigger = true)
        m.advance(0.4f)
        val below = Offset(m.panelRect.center.x, m.panelRect.bottom + 600f)
        m.move(below)
        m.advance(0.5f)
        val pulled = m.stretch.y
        assertTrue("stretches after it, short of the limit: $pulled", pulled > 30f && pulled < 84f)
        m.up(below)
        m.advance(1.5f)
        assertEquals(0f, m.stretch.y, 0.1f)
        assertTrue(m.isOpen)
    }
}

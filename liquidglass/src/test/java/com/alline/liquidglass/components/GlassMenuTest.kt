package com.alline.liquidglass.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassMenuTest {
    private val d = Density(3f)
    private val width = 750f // 250 dp

    private val sections = listOf(
        GlassMenuSection(listOf(GlassMenuItem("Copy"), GlassMenuItem("Share"), GlassMenuItem("Favourite")), compact = true),
        GlassMenuSection(listOf(GlassMenuItem("Select"), GlassMenuItem("New Folder"))),
        GlassMenuSection(
            listOf(GlassMenuItem("Sort By", subtitle = "Name", submenu = listOf(GlassMenuSection(listOf(GlassMenuItem("Name")))))),
            title = "Arrange",
        ),
        GlassMenuSection(listOf(GlassMenuItem("Delete", destructive = true), GlassMenuItem("Off", enabled = false))),
    )

    @Test
    fun layoutStacksRowsCellsTitlesAndLines() {
        val m = layoutMenu(sections, width, d)
        val kinds = m.slots.map { it.kind }
        assertEquals(
            listOf(
                SlotKind.Cell, SlotKind.Cell, SlotKind.Cell, SlotKind.Separator,
                SlotKind.Row, SlotKind.Row, SlotKind.Separator,
                SlotKind.Title, SlotKind.Row, SlotKind.Separator,
                SlotKind.Row, SlotKind.Row,
            ),
            kinds,
        )
        // 8 + 64 + 13 + 44 + 44 + 13 + 30 + 58 + 13 + 44 + 44 + 8 dp
        assertEquals((8 + 64 + 13 + 88 + 13 + 30 + 58 + 13 + 88 + 8) * 3f, m.size.height, 0.01f)
        // slots follow each other with no gap or overlap
        for (i in 1 until m.slots.size) {
            val a = m.slots[i - 1].rect
            val b = m.slots[i].rect
            if (b.top != a.top) assertEquals(a.bottom, b.top, 0.01f)
        }
        // rows span the menu less 8 dp each side; the three cells share that width
        val row = m.slots[4].rect
        assertEquals(24f, row.left, 0.01f)
        assertEquals(width - 24f, row.right, 0.01f)
        assertEquals((width - 48f) / 3f, m.slots[0].rect.width, 0.01f)
    }

    @Test
    fun hitFindsOnlyWhatCanBePicked() {
        val m = layoutMenu(sections, width, d)
        // a cell is hit only across its own width
        val cell = m.slots[1].rect
        assertEquals(1, m.hit(cell.center))
        // a row anywhere across the menu
        val select = m.slots[4].rect
        assertEquals(4, m.hit(Offset(2f, select.center.y)))
        // lines and titles aren't picked, nor a disabled row, nor outside
        assertEquals(-1, m.hit(m.slots[3].rect.center))
        assertEquals(-1, m.hit(m.slots[7].rect.center))
        assertEquals(-1, m.hit(m.slots.last().rect.center))
        assertEquals(-1, m.hit(Offset(-5f, select.center.y)))
    }

    @Test
    fun opensFromTheButtonCoveringIt() {
        val screen = Size(1200f, 2600f)
        val size = Size(750f, 1200f)
        // a button at the top right: right and top edges together
        val right = Rect(1068f, 150f, 1176f, 258f)
        val (a, up) = placeMenu(right, size, screen, 24f, 100f, 60f)
        assertEquals(right.right, a.right, 0.01f)
        assertEquals(right.top, a.top, 0.01f)
        assertTrue(!up)
        // at the top left: left edges together
        val left = Rect(48f, 150f, 156f, 258f)
        assertEquals(48f, placeMenu(left, size, screen, 24f, 100f, 60f).first.left, 0.01f)
        // near the bottom: it opens upwards, bottom edges together, first item nearest
        val bottom = Rect(1068f, 2400f, 1176f, 2508f)
        val (b, upward) = placeMenu(bottom, size, screen, 24f, 100f, 60f)
        assertTrue(upward)
        assertEquals(bottom.bottom, b.bottom, 0.01f)
        val reversed = layoutMenu(sections, width, d, reversed = true)
        assertEquals("Off", reversed.slots.first { it.kind == SlotKind.Row }.item?.label)
        // never off screen
        val edge = Rect(1150f, 150f, 1210f, 210f)
        assertTrue(placeMenu(edge, size, screen, 24f, 100f, 60f).first.right <= screen.width - 24f)
    }

    @Test
    fun submenuCardLeadsWithItsHeader() {
        val sort = sections[2].items[0]
        val card = layoutMenu(sort.submenu!!, width, d, header = sort)
        assertEquals(SlotKind.Header, card.slots[0].kind)
        assertEquals(SlotKind.Separator, card.slots[1].kind)
        assertEquals("Name", card.slots[2].item?.label)
        // the header can be picked (it closes the card)
        assertEquals(0, card.hit(card.slots[0].rect.center))
    }
}

package app.versoreader.shared.reader

import androidx.compose.ui.geometry.Rect
import app.versoreader.shared.core.CueGeometry
import app.versoreader.shared.core.CueLine
import app.versoreader.shared.core.ReadaloudHighlight
import app.versoreader.shared.core.SelectionRect
import kotlin.test.Test
import kotlin.test.assertEquals

class ReadaloudOverlayTest {
    @Test
    fun theUnderlineStaysClearOfASavedOne() {
        val shape = CueGeometry(
            listOf(0),
            listOf(SelectionRect(10, 20, 100, 30), SelectionRect(10, 60, 50, 30)),
            listOf(CueLine(baseline = 40, xHeight = 10, underline = 3), null),
        )
        val areas = listOf(Rect(10f, 20f, 110f, 50f), Rect(10f, 60f, 60f, 90f))
        for (style in listOf(ReadaloudHighlight.Tint, ReadaloudHighlight.Text, ReadaloudHighlight.Dim)) {
            assertEquals(areas, narrationMark(shape, style, 2f).areas)
        }
        assertEquals(
            listOf(Rect(10f, 45f, 110f, 47f), Rect(10f, 88f, 60f, 90f)),
            narrationMark(shape, ReadaloudHighlight.Underline, 2f).areas,
        )
    }

    @Test
    fun theMarkSlidesOnlyToWhatIsReadNext() {
        fun mark(cue: Int, top: Float, style: ReadaloudHighlight = ReadaloudHighlight.Tint) =
            NarrationMark(listOf(cue), style, listOf(Rect(0f, top, 100f, top + 30f)))
        val from = mark(4, 200f)
        for ((to, slides) in listOf(
            mark(5, 240f) to true,
            mark(5, 200f) to true, // On the same line.
            mark(5, 20f) to false, // The next column.
            mark(3, 160f) to false,
            mark(9, 400f) to false,
            mark(5, 240f, ReadaloudHighlight.Dim) to false,
        )) assertEquals(slides, slidesTo(from, to), "$to")
    }

    @Test
    fun linesWithoutACounterpartGrowFromTheLastOne() {
        val one = listOf(Rect(0f, 0f, 100f, 20f))
        val two = listOf(Rect(0f, 40f, 200f, 60f), Rect(0f, 80f, 60f, 100f))
        assertEquals(listOf(Rect(0f, 20f, 150f, 40f), Rect(0f, 40f, 80f, 60f)), slidAreas(one, two, 0.5f))
        assertEquals(listOf(Rect(0f, 20f, 150f, 40f), Rect(0f, 40f, 80f, 60f)), slidAreas(two, one, 0.5f))
    }
}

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
        for (style in listOf(ReadaloudHighlight.Tint, ReadaloudHighlight.Dim)) {
            assertEquals(areas, narrationMark(shape, style, 2f).areas)
        }
        assertEquals(
            listOf(Rect(10f, 45f, 110f, 47f), Rect(10f, 88f, 60f, 90f)),
            narrationMark(shape, ReadaloudHighlight.Underline, 2f).areas,
        )
    }
}

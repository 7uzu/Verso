package app.versoreader.shared.firstlaunch

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import app.versoreader.shared.reader.LookupTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LookupPageTest {
    @Test
    fun bothLinksDriveAllThreeTabsFromBundledEntries() {
        var selected = SampleWord.Fleecy
        val passage = lookupPassage(selected, Color.Black) { selected = it }
        val links = passage.getLinkAnnotations(0, passage.length)
        assertEquals(listOf("Surrey", "fleecy"), links.map { passage.text.substring(it.start, it.end) })
        for ((index, range) in links.withIndex()) {
            val link = range.item as LinkAnnotation.Clickable
            link.linkInteractionListener!!.onClick(link)
            val key = listOf("surrey", "fleecy")[index]
            assertEquals("first-launch-$key-definition", selected.preview(LookupTool.Dictionary, null))
            assertEquals("first-launch-$key-wiki", selected.preview(LookupTool.Wikipedia, null))
            assertEquals(listOf("Суррей", "пушистый")[index], selected.preview(LookupTool.Translate, "ru"))
            assertNull(selected.preview(LookupTool.Translate, "hy"))
        }
    }
}

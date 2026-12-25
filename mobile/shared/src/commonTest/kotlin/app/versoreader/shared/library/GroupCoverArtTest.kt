package app.versoreader.shared.library

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import app.versoreader.shared.core.CollectionPreviews
import app.versoreader.shared.covers.coverCacheKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupCoverArtTest {
    private val tileSize = Size(240f, 200f)

    @Test
    fun mosaicGeometryLtrAndRtlCoversOneToFourSlots() {
        assertEquals(emptyList(), mosaicSlots(0, tileSize, LayoutDirection.Ltr))
        assertEquals(4, mosaicSlots(6, tileSize, LayoutDirection.Ltr).size)

        for (count in 1..4) {
            val ltr = mosaicSlots(count, tileSize, LayoutDirection.Ltr)
            val rtl = mosaicSlots(count, tileSize, LayoutDirection.Rtl)
            assertEquals(count, ltr.size)
            assertEquals(count, rtl.size)

            val expectedSmall = count > 2
            for (i in 0 until count) {
                assertEquals(i, ltr[i].coverIndex)
                assertEquals(i, rtl[i].coverIndex)
                assertEquals(0f, ltr[i].rotation)
                assertEquals(0f, rtl[i].rotation)
                assertEquals(expectedSmall, ltr[i].small)
                assertEquals(expectedSmall, rtl[i].small)
                // Every slot stays within the tile bounds and mirrors horizontally in RTL.
                assertTrue(ltr[i].rect.left >= 0f && ltr[i].rect.right <= tileSize.width)
                assertTrue(ltr[i].rect.top >= 0f && ltr[i].rect.bottom <= tileSize.height)
                assertNear(tileSize.width - ltr[i].rect.right, rtl[i].rect.left)
                assertNear(tileSize.width - ltr[i].rect.left, rtl[i].rect.right)
                assertNear(ltr[i].rect.top, rtl[i].rect.top)
                assertNear(ltr[i].rect.bottom, rtl[i].rect.bottom)
            }
            // No two slots overlap.
            for (a in 0 until count) {
                for (b in a + 1 until count) {
                    assertFalse(ltr[a].rect.overlaps(ltr[b].rect), "count=$count slots $a and $b overlap")
                }
            }
        }

        // Verify 2-cover and 3-cover ordering flips horizontally in RTL.
        val twoLtr = mosaicSlots(2, tileSize, LayoutDirection.Ltr)
        val twoRtl = mosaicSlots(2, tileSize, LayoutDirection.Rtl)
        assertTrue(twoLtr[0].rect.left < twoLtr[1].rect.left)
        assertTrue(twoRtl[0].rect.left > twoRtl[1].rect.left)

        val threeLtr = mosaicSlots(3, tileSize, LayoutDirection.Ltr)
        val threeRtl = mosaicSlots(3, tileSize, LayoutDirection.Rtl)
        assertTrue(threeLtr[0].rect.left < threeLtr[1].rect.left)
        assertTrue(threeRtl[0].rect.left > threeRtl[1].rect.left)
        assertNear(threeLtr[1].rect.left, threeLtr[2].rect.left)
        assertTrue(threeLtr[1].rect.bottom < threeLtr[2].rect.top)
    }

    @Test
    fun stackGeometryLtrAndRtlOrdersBackToFrontAndMirrorsLean() {
        assertEquals(emptyList(), stackSlots(0, tileSize, LayoutDirection.Ltr))
        assertEquals(3, stackSlots(5, tileSize, LayoutDirection.Ltr).size)

        for (count in 1..3) {
            val ltr = stackSlots(count, tileSize, LayoutDirection.Ltr)
            val rtl = stackSlots(count, tileSize, LayoutDirection.Rtl)
            assertEquals(count, ltr.size)
            assertEquals(count, rtl.size)
            // Back to front: coverIndex 0 is drawn last (on top).
            assertEquals((count - 1 downTo 0).toList(), ltr.map { it.coverIndex })
            assertEquals(ltr.map { it.coverIndex }, rtl.map { it.coverIndex })

            for (i in 0 until count) {
                val expectedSmall = ltr[i].coverIndex != 0
                assertEquals(expectedSmall, ltr[i].small)
                assertEquals(expectedSmall, rtl[i].small)
                // Every stacked jacket has a 2:3 aspect ratio.
                assertNear(DEFAULT_COVER_ASPECT, ltr[i].rect.width / ltr[i].rect.height)
                assertNear(DEFAULT_COVER_ASPECT, rtl[i].rect.width / rtl[i].rect.height)
                // RTL mirrors center X and negates rotation.
                assertNear(tileSize.width - ltr[i].rect.center.x, rtl[i].rect.center.x)
                assertNear(ltr[i].rect.center.y, rtl[i].rect.center.y)
                assertNear(-ltr[i].rotation, rtl[i].rotation)
            }
        }
    }

    @Test
    fun fitAspectInSlotPreservesPortraitLandscapeAndFallbackTwoToThree() {
        // 2x2 Mosaic slot is landscape (wider than 2:3): a portrait 2:3 cover touches top/bottom without cropping.
        val wideSlot = mosaicSlots(4, tileSize, LayoutDirection.Ltr)[0].rect
        assertTrue(wideSlot.width > wideSlot.height)
        val fittedPortrait = fitAspectInSlot(wideSlot, Size(200f, 300f))
        assertNear(wideSlot.top, fittedPortrait.top)
        assertNear(wideSlot.bottom, fittedPortrait.bottom)
        assertTrue(fittedPortrait.left > wideSlot.left)
        assertTrue(fittedPortrait.right < wideSlot.right)
        assertNear(wideSlot.center.x, fittedPortrait.center.x)
        assertNear(2f / 3f, fittedPortrait.width / fittedPortrait.height)

        // Landscape cover inside a portrait slot (1-cover Mosaic) touches left/right without cropping.
        val tallSlot = mosaicSlots(1, tileSize, LayoutDirection.Ltr)[0].rect
        assertTrue(tallSlot.height > tallSlot.width)
        val fittedLandscape = fitAspectInSlot(tallSlot, Size(300f, 200f))
        assertNear(tallSlot.left, fittedLandscape.left)
        assertNear(tallSlot.right, fittedLandscape.right)
        assertTrue(fittedLandscape.top > tallSlot.top)
        assertTrue(fittedLandscape.bottom < tallSlot.bottom)
        assertNear(tallSlot.center.y, fittedLandscape.center.y)
        assertNear(3f / 2f, fittedLandscape.width / fittedLandscape.height)

        // Unspecified or non-positive intrinsic size falls back to a centered 2:3 rect.
        for (missing in listOf(Size.Unspecified, Size.Zero, Size(-10f, 20f))) {
            val fallback = fitAspectInSlot(wideSlot, missing)
            assertNear(wideSlot.top, fallback.top)
            assertNear(wideSlot.bottom, fallback.bottom)
            assertNear(wideSlot.center.x, fallback.center.x)
            assertNear(DEFAULT_COVER_ASPECT, fallback.width / fallback.height)
        }
    }

    @Test
    fun cacheKeyAndSmallFlagParityWithBookCover() {
        assertEquals("verso-cover:false:book-1", coverCacheKey("book-1", small = false))
        assertEquals("verso-cover:true:book-1", coverCacheKey("book-1", small = true))

        // Mosaic: 1–2 covers use small=false; 3–4 covers use small=true.
        assertFalse(groupCoverSmall(CollectionPreviews.Mosaics, count = 1, coverIndex = 0))
        assertFalse(groupCoverSmall(CollectionPreviews.Mosaics, count = 2, coverIndex = 0))
        assertFalse(groupCoverSmall(CollectionPreviews.Mosaics, count = 2, coverIndex = 1))
        assertTrue(groupCoverSmall(CollectionPreviews.Mosaics, count = 3, coverIndex = 0))
        assertTrue(groupCoverSmall(CollectionPreviews.Mosaics, count = 4, coverIndex = 0))

        // Stack: front cover (index 0) uses small=false; back covers use small=true.
        assertFalse(groupCoverSmall(CollectionPreviews.Stacks, count = 1, coverIndex = 0))
        assertFalse(groupCoverSmall(CollectionPreviews.Stacks, count = 2, coverIndex = 0))
        assertTrue(groupCoverSmall(CollectionPreviews.Stacks, count = 2, coverIndex = 1))
        assertFalse(groupCoverSmall(CollectionPreviews.Stacks, count = 3, coverIndex = 0))
        assertTrue(groupCoverSmall(CollectionPreviews.Stacks, count = 3, coverIndex = 1))
        assertTrue(groupCoverSmall(CollectionPreviews.Stacks, count = 3, coverIndex = 2))
    }

    private fun assertNear(expected: Float, actual: Float, tolerance: Float = 0.01f) {
        assertTrue(
            abs(expected - actual) <= tolerance,
            "expected $expected (+/- $tolerance), got $actual",
        )
    }
}

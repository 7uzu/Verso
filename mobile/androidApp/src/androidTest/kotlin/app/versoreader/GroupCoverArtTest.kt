package app.versoreader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.versoreader.shared.LocalReducedMotion
import app.versoreader.shared.core.CollectionPreviews
import app.versoreader.shared.core.LibraryBrowse
import app.versoreader.shared.core.LibraryGroupCover
import app.versoreader.shared.core.Strings
import app.versoreader.shared.covers.BookCover
import app.versoreader.shared.design.InterfaceMode
import app.versoreader.shared.design.Palette
import app.versoreader.shared.design.VersoTheme
import app.versoreader.shared.i18n.LocalStrings
import app.versoreader.shared.library.GroupCoverArt
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Frame-by-frame behavior of single-Canvas [GroupCoverArt] for Mosaics and Stacks. */
@RunWith(AndroidJUnit4::class)
class GroupCoverArtTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fetches = AtomicInteger(0)
    private val fetchedData = CopyOnWriteArrayList<String>()
    private val cancelledKeys = CopyOnWriteArrayList<String>()
    private var gate: CompletableDeferred<Unit> = CompletableDeferred(Unit)
    private var slowGate: CompletableDeferred<Unit>? = null
    private var card = 0
    private var ink = 0
    private var loading = 0
    private var iconTint = 0
    private val frames = mutableListOf<Bitmap>()

    private val loader = ImageLoader.Builder(instrumentation.targetContext).components {
        add(
            Fetcher.Factory<Any> { data, _, _ ->
                Fetcher {
                    val desc = data.toString()
                    val key = desc.substringAfter("key=").substringBefore(',')
                    fetches.incrementAndGet()
                    fetchedData += desc
                    try {
                        if ("slow" in key) {
                            slowGate?.await()
                        } else {
                            gate.await()
                        }
                    } catch (cancelled: CancellationException) {
                        cancelledKeys += key
                        throw cancelled
                    }
                    check("broken" !in key) { "no such cover" }
                    val art = if ("striped" in key) {
                        // Portrait 20x30 with green top/bottom bands and red middle to detect cropping.
                        Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(RED)
                            for (x in 0 until 20) {
                                for (y in 0 until 4) setPixel(x, y, GREEN)
                                for (y in 26 until 30) setPixel(x, y, GREEN)
                            }
                        }
                    } else {
                        Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(if ("blue" in key) BLUE else RED)
                        }
                    }
                    ImageFetchResult(art.asImage(), isSampled = false, dataSource = DataSource.DISK)
                }
            },
        )
    }.build()

    @After
    fun shutDown() = loader.shutdown()

    @Test
    fun memoryCacheHitsFromBookCoverRenderOnFirstDrawWithZeroRefetches() {
        // Warm BookCover cache for both small=false (1-2 Mosaic / front Stack) and small=true (3-4 Mosaic / back Stack).
        var stage by mutableStateOf("warm")
        show({
            when (stage) {
                "warm" -> {
                    Box(Modifier.size(TILE_W.dp, TILE_H.dp)) {
                        BookCover("red-full", "Dune", loader, Modifier.size(60.dp, 90.dp), small = false)
                    }
                }
                "warm-small" -> {
                    Box(Modifier.size(TILE_W.dp, TILE_H.dp)) {
                        BookCover("blue-small", "Foundation", loader, Modifier.size(60.dp, 90.dp), small = true)
                    }
                }
                "mosaic" -> {
                    Tile(
                        covers = listOf(LibraryGroupCover("red-full", "Dune")),
                        previews = CollectionPreviews.Mosaics,
                    )
                }
                "stack" -> {
                    Tile(
                        covers = listOf(
                            LibraryGroupCover("red-full", "Dune"),
                            LibraryGroupCover("blue-small", "Foundation"),
                        ),
                        previews = CollectionPreviews.Stacks,
                    )
                }
            }
        }) {
            await("BookCover small=false warmed") { fetches.get() == 1 && lastFrame() != null }
            SystemClock.sleep(SETTLE_MS)
            instrumentation.runOnMainSync { stage = "warm-small" }
            await("BookCover small=true warmed") { fetches.get() == 2 }
            SystemClock.sleep(SETTLE_MS)

            // Switch to Mosaic (1 cover -> small=false): must render RED on the very first frame with 0 new fetches.
            instrumentation.runOnMainSync {
                frames.clear()
                stage = "mosaic"
            }
            await("mosaic frame") { lastFrame() != null }
            SystemClock.sleep(SETTLE_MS)
            assertEquals("no extra fetches for Mosaic memory hit", 2, fetches.get())
            assertTrue(
                "every Mosaic frame shows RED immediately",
                snapshot().all { it.centerPixel() == RED },
            )
            // Single-Canvas GroupCoverArt emits no decorative "Cover of ..." semantics nodes.
            assertEquals("no decorative cover descriptions", 0, coverDescriptions())

            // Switch to Stack (2 covers -> front small=false, back small=true): 0 new fetches.
            instrumentation.runOnMainSync {
                frames.clear()
                stage = "stack"
            }
            await("stack frame") { lastFrame() != null }
            SystemClock.sleep(SETTLE_MS)
            assertEquals("no extra fetches for Stack memory hit", 2, fetches.get())
            assertTrue("Stack renders both cached covers", snapshot().all { it.hasColor(RED) && it.hasColor(BLUE) })
        }
    }

    @Test
    fun missesFetchOnceSkipLoadingLettersAndRespectReducedMotion() {
        for (reduced in listOf(false, true)) {
            fetches.set(0)
            gate = CompletableDeferred()
            show({
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    Tile(
                        covers = listOf(LibraryGroupCover("cold-$reduced", "Dune")),
                        previews = CollectionPreviews.Mosaics,
                    )
                }
            }) {
                await("plain loading card without letter") {
                    lastFrame()?.let { it.centerPixel() == loading && !it.hasColorInCenter(ink) } == true
                }
                gate.complete(Unit)
                await("art rendered") { lastFrame()?.centerPixel() == RED }
                SystemClock.sleep(SETTLE_MS)
                val drawn = snapshot()
                assertEquals("fetched once", 1, fetches.get())
                assertTrue("loading slot never draws an initial letter", drawn.none { it.hasColorInCenter(ink) })
                val between = drawn.map { it.centerPixel() }.filter { it != loading && it != RED }
                assertEquals("reduced=$reduced fade frames", !reduced, between.isNotEmpty())
            }
        }
    }

    @Test
    fun coversThatArriveRedrawTheTileWithoutComposingItAgain() {
        gate = CompletableDeferred()
        var compositions = 0
        // GroupCoverArt chains onto its modifier each time it composes; its Box can skip even then.
        val counting = object : Modifier by Modifier {
            override fun then(other: Modifier): Modifier {
                compositions++
                return other
            }
        }
        val covers = List(4) { LibraryGroupCover("red-$it", "Book $it") }
        show({ Tile(covers = covers, previews = CollectionPreviews.Mosaics, modifier = counting) }) {
            await("all covers loading") { fetches.get() == 4 && lastFrame() != null }
            var before = 0
            instrumentation.runOnMainSync { before = compositions }
            gate.complete(Unit)
            await("art drawn") { lastFrame()?.hasColor(RED) == true }
            SystemClock.sleep(SETTLE_MS)
            instrumentation.runOnMainSync { assertEquals("compositions", before, compositions) }
        }
    }

    @Test
    fun changingCoversCancelsInFlightFetchAndShowsNewCover() {
        slowGate = CompletableDeferred()
        var covers by mutableStateOf(listOf(LibraryGroupCover("slow-old", "Old")))
        show({ Tile(covers = covers, previews = CollectionPreviews.Mosaics) }) {
            await("slow fetch started") { fetchedData.any { "slow-old" in it } }
            instrumentation.runOnMainSync {
                covers = listOf(LibraryGroupCover("blue-new", "New"))
            }
            await("old fetch cancelled and new art rendered") {
                "slow-old" in cancelledKeys && lastFrame()?.centerPixel() == BLUE
            }
            SystemClock.sleep(SETTLE_MS)
            assertEquals("new cover stays shown", BLUE, lastFrame()?.centerPixel())
        }
    }

    @Test
    fun emptyCoversDrawsIconWithoutFetches() {
        for (browse in listOf(LibraryBrowse.Folders, LibraryBrowse.Series)) {
            fetches.set(0)
            show({ Tile(covers = emptyList(), previews = CollectionPreviews.Mosaics, browse = browse) }) {
                await("icon drawn for $browse") { lastFrame()?.hasColorInCenter(iconTint) == true }
                assertEquals("no fetches for empty covers", 0, fetches.get())
            }
        }
    }

    @Test
    fun nullAndFailedSlotsDrawThemedInitialsInLightAndDark() {
        var mode by mutableStateOf(InterfaceMode.Light)
        val covers = listOf(
            LibraryGroupCover(null, "Dune"),
            LibraryGroupCover("broken-key", "Foundation"),
        )
        show({ Tile(covers = covers, previews = CollectionPreviews.Mosaics) }, { mode }) {
            for (next in listOf(InterfaceMode.Light, InterfaceMode.Dark)) {
                instrumentation.runOnMainSync { mode = next }
                await("themed initials in $next") {
                    val frame = lastFrame() ?: return@await false
                    val leftHalf = frame.hasColorInRegion(0, frame.width / 2, 0, frame.height, card) &&
                        frame.hasColorInRegion(0, frame.width / 2, 0, frame.height, ink)
                    val rightHalf = frame.hasColorInRegion(frame.width / 2, frame.width, 0, frame.height, card) &&
                        frame.hasColorInRegion(frame.width / 2, frame.width, 0, frame.height, ink)
                    leftHalf && rightHalf
                }
            }
        }
    }

    @Test
    fun mosaicFitsPortraitCoverWithoutCroppingTopOrBottom() {
        val covers = List(4) { LibraryGroupCover("striped-$it", "Book $it") }
        show({ Tile(covers = covers, previews = CollectionPreviews.Mosaics) }) {
            await("mosaic frame") { lastFrame() != null }
            val size = lastFrame()!!
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val pad = w * 0.04f
            val gap = w * 0.03f
            val cellW = (w - pad * 2f - gap) / 2f
            val cellH = (h - pad * 2f - gap) / 2f
            val fittedW = cellH * (2f / 3f)
            val fittedLeft = pad + (cellW - fittedW) / 2f
            val cx = (fittedLeft + fittedW / 2f).toInt()
            val topY = (pad + 2f).toInt()
            val bottomY = (pad + cellH - 2f).toInt()
            val midY = (pad + cellH / 2f).toInt()
            // The first cover itself, as the others can finish fading in before it.
            await("first cover drawn") { lastFrame()?.getPixel(cx, midY) == RED }
            val frame = lastFrame()!!
            assertEquals("top strip preserved", GREEN, frame.getPixel(cx, topY))
            assertEquals("bottom strip preserved", GREEN, frame.getPixel(cx, bottomY))
            // Outside the fitted portrait cover (still inside the wide slot), tile background shows, not cover art.
            val marginX = ((pad + fittedLeft) / 2f).toInt()
            val marginPixel = frame.getPixel(marginX, midY)
            assertTrue("tile gradient shows beside fitted cover", marginPixel != RED && marginPixel != GREEN)
        }
    }

    @Composable
    private fun Tile(
        covers: List<LibraryGroupCover>,
        previews: CollectionPreviews,
        browse: LibraryBrowse = LibraryBrowse.Series,
        modifier: Modifier = Modifier,
    ) {
        Box(Modifier.size(TILE_W.dp, TILE_H.dp)) {
            GroupCoverArt(
                covers = covers,
                browse = browse,
                imageLoader = loader,
                previews = previews,
                modifier = modifier,
            )
        }
    }

    private fun show(
        content: @Composable () -> Unit,
        mode: () -> InterfaceMode = { InterfaceMode.Light },
        check: () -> Unit,
    ) {
        ActivityScenario.launch(GalleryActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalStrings provides strings) {
                        VersoTheme(Palette.entries.first(), mode()) {
                            card = MaterialTheme.colorScheme.inverseSurface.toArgb()
                            ink = MaterialTheme.colorScheme.inverseOnSurface.toArgb()
                            loading = MaterialTheme.colorScheme.surfaceVariant.toArgb()
                            iconTint = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
                            content()
                        }
                    }
                }
                frames.clear()
                val root = activity.findViewById<View>(android.R.id.content)
                val density = activity.resources.displayMetrics.density
                root.viewTreeObserver.addOnPreDrawListener(
                    ViewTreeObserver.OnPreDrawListener {
                        val frame = Bitmap.createBitmap(
                            (TILE_W * density).toInt(),
                            (TILE_H * density).toInt(),
                            Bitmap.Config.ARGB_8888,
                        )
                        root.draw(Canvas(frame))
                        frames += frame
                        true
                    },
                )
            }
            check()
        }
    }

    private fun snapshot(): List<Bitmap> {
        var copy = emptyList<Bitmap>()
        instrumentation.runOnMainSync { copy = frames.toList() }
        return copy
    }

    private fun lastFrame() = snapshot().lastOrNull()

    private fun Bitmap.centerPixel() = getPixel(width / 2, height / 2)

    private fun Bitmap.hasColor(color: Int): Boolean = hasColorInRegion(0, width, 0, height, color)

    private fun Bitmap.hasColorInCenter(color: Int): Boolean =
        hasColorInRegion(width / 3, width * 2 / 3, height / 3, height * 2 / 3, color)

    private fun Bitmap.hasColorInRegion(x0: Int, x1: Int, y0: Int, y1: Int, color: Int): Boolean =
        (x0 until x1).any { x -> (y0 until y1).any { y -> getPixel(x, y) == color } }

    private fun coverDescriptions(): Int {
        fun count(node: AccessibilityNodeInfo?): Int = if (node == null) {
            0
        } else {
            (if (node.contentDescription?.toString()?.startsWith("Cover of ") == true) 1 else 0) +
                (0 until node.childCount).sumOf { count(node.getChild(it)) }
        }
        return count(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private fun await(what: String, done: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (!done()) {
            check(SystemClock.uptimeMillis() < deadline) { "timed out: $what" }
            SystemClock.sleep(50)
        }
    }

    private val strings = object : Strings {
        override val code = "en"
        override val name = "English"
        override fun t(id: String): String = id
        override fun fmt(id: String, args: Map<String, String>): String =
            if (id == "book-cover") "Cover of ${args["title"]}" else id
        override fun count(id: String, count: Long): String = id
    }

    private companion object {
        const val TILE_W = 180
        const val TILE_H = 150
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
        const val GREEN = 0xFF00FF00.toInt()
        const val SETTLE_MS = 350L
    }
}

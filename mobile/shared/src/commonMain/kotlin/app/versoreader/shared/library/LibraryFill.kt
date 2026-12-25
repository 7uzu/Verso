package app.versoreader.shared.library

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import app.versoreader.shared.core.LibraryBrowse
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest

/**
 * Whether [page] needs its covers and buttons in the frame that builds it: it is in view, is where
 * the pager is going, or a finger may bring it in. [offset] is the pager's from [current], in pages.
 */
internal fun fillsAtOnce(
    page: Int,
    selected: Int,
    current: Int,
    target: Int,
    offset: Float,
    dragging: Boolean,
    hidden: Boolean,
): Boolean = when {
    // Nobody sees it, and what was in view before keeps what it had.
    hidden -> false
    dragging || page == selected || page == current || page == target -> true
    // Less than a pixel is only rounding.
    else -> page == current + 1 && offset > 0.001f || page == current - 1 && offset < -0.001f
}

/**
 * Fills the Library pages beside the one in view. Their items start as shells, with their text but
 * no covers or buttons, and get the rest one a frame while the pager rests. A shell has its item's
 * final size, so the page's scroll place holds. Beside a page jumped to, they are only built once
 * the slide is over; see [jump].
 */
internal class LibraryFill(
    private val pager: PagerState,
    private val browse: State<LibraryBrowse>,
    private val hidden: State<Boolean>,
) {
    /** A finger holds the pager. */
    var dragging by mutableStateOf(false)
    private val waiting = mutableStateListOf<Item>()
    private val pages = LibraryBrowse.entries.map { Page(it.ordinal) }

    fun page(tab: LibraryBrowse): Page = pages[tab.ordinal]

    /**
     * Call it right before the pager jumps to [tab], which builds that page in one frame. The pager
     * would build both pages beside it in the same frame, so one not there yet stays empty until
     * nothing moves, or until it may be seen.
     */
    fun jump(tab: LibraryBrowse) {
        for (page in pages) page.held = abs(page.index - tab.ordinal) == 1 && !page.built
    }

    /** Builds a page that [jump] held or else fills an item, one each frame, while [resting] says that nothing moves. */
    @Composable
    fun Run(resting: () -> Boolean) {
        val latestResting by rememberUpdatedState(resting)
        LaunchedEffect(this) {
            snapshotFlow { (waiting.isNotEmpty() || pages.any { it.held }) && !pager.isScrollInProgress && latestResting() }
                .collectLatest { go ->
                    while (go) {
                        withFrameNanos { }
                        val held = pages.firstOrNull { it.held }
                        if (held != null) {
                            held.held = false
                        } else if (waiting.isNotEmpty()) {
                            waiting.removeAt(0).filled = true
                        }
                    }
                }
        }
    }

    private class Item(filled: Boolean) {
        /** Never goes back, so an item that was seen stays whole. */
        var filled by mutableStateOf(filled)
    }

    inner class Page(val index: Int) {
        /** Its content waits to be built. */
        var held by mutableStateOf(false)

        /** Its content is there. */
        var built = false
            private set
        private val atOnce by derivedStateOf {
            fillsAtOnce(
                page = index,
                selected = browse.value.ordinal,
                current = pager.currentPage,
                target = pager.targetPage,
                offset = pager.currentPageOffsetFraction,
                dragging = dragging,
                hidden = hidden.value,
            )
        }

        /** Whether the pager's page shows its content yet. Once it does, it keeps it. */
        @Composable
        fun builds(): Boolean {
            if (held && !atOnce) return false
            SideEffect { held = false }
            DisposableEffect(this) {
                built = true
                onDispose { built = false }
            }
            return true
        }

        /** Whether the list item that calls this shows everything, or is still a shell. */
        @Composable
        fun itemFilled(): Boolean {
            // Unobserved, or every item would recompose when its page goes out of view.
            val item = remember { Item(Snapshot.withoutReadObservation { atOnce }) }
            if (item.filled) return true
            if (atOnce) {
                SideEffect { item.filled = true }
                return true
            }
            DisposableEffect(item) {
                waiting += item
                onDispose { waiting -= item }
            }
            return false
        }
    }
}

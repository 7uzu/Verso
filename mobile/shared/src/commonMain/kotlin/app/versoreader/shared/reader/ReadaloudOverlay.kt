package app.versoreader.shared.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.versoreader.shared.core.CueGeometry
import app.versoreader.shared.core.HighlightColor
import app.versoreader.shared.core.PlaybackProblem
import app.versoreader.shared.core.ReadaloudHighlight
import app.versoreader.shared.design.IconButton
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.VersoIcons
import app.versoreader.shared.design.highlightLine
import app.versoreader.shared.design.highlightSwatch
import app.versoreader.shared.i18n.tr

/** The narration's controls in the reader. */
class ReadaloudActions(
    val onPlayOrPause: () -> Unit = {},
    val onSkipBack: () -> Unit = {},
    val onSkipForward: () -> Unit = {},
    /** Shows the player in place of the pages, at the same sentence. */
    val onListenOnly: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onSync: () -> Unit = {},
    /** Plays from the selected text. */
    val onPlaySelection: () -> Unit = {},
    /** Marks the spoken sentence as picked in a row of `readaloudMarkRows`. */
    val onMark: (row: String, value: String) -> Unit = { _, _ -> },
)

/**
 * What the sentence spoken now, of these [cues], is marked with: these areas, in page pixels, in or around
 * which [style] paints.
 */
internal data class NarrationMark(val cues: List<Int>, val style: ReadaloudHighlight, val areas: List<Rect>)

/**
 * The mark for [shape]. An underline runs below the letters' own, where a saved
 * underline is drawn, so both stay visible on one sentence.
 */
internal fun narrationMark(shape: CueGeometry, style: ReadaloudHighlight, thickness: Float): NarrationMark =
    NarrationMark(
        shape.cues,
        style,
        shape.rects.mapIndexed { index, rect ->
            val area = Rect(
                rect.x.toFloat(), rect.y.toFloat(), (rect.x + rect.width).toFloat(), (rect.y + rect.height).toFloat(),
            )
            if (style != ReadaloudHighlight.Underline) return@mapIndexed area
            val top = shape.lines.getOrNull(index)?.let { it.baseline + it.underline + thickness } ?: (area.bottom - thickness)
            area.copy(top = top, bottom = top + thickness)
        },
    )

/**
 * Paints [mark] over the page, whose saved highlights show through. Its colour is [color], or the [accent];
 * [paper] is what the rest of the page fades into.
 */
internal fun DrawScope.drawNarration(
    mark: NarrationMark,
    viewport: ReaderViewport,
    color: HighlightColor?,
    accent: Color,
    paper: Color,
    light: Boolean,
    /** Rebuilt here; kept by the caller so a slide makes no path each frame. */
    path: Path,
) {
    val left = viewport.left.toFloat()
    val top = viewport.top.toFloat()
    val origin = Offset(left, top)
    val corner = CornerRadius(3.dp.toPx())
    // One shape: where areas cross on their way to the next sentence, a tint must not double.
    fun merged(grow: Float): Path {
        path.reset()
        for (index in mark.areas.indices) {
            val area = mark.areas[index]
            path.addRoundRect(
                RoundRect(
                    area.left + left - grow, area.top + top - grow,
                    area.right + left + grow, area.bottom + top + grow,
                    corner,
                ),
            )
        }
        return path
    }
    when (mark.style) {
        // Under the ink on light paper and over dark paper: the letters keep their contrast.
        ReadaloudHighlight.Tint -> {
            // The swatches are lighter than an accent.
            val tint = color?.let { highlightSwatch(it).copy(alpha = 0.4f) } ?: accent.copy(alpha = 0.24f)
            val blend = if (light) BlendMode.Multiply else BlendMode.Screen
            drawPath(merged(0f), tint, blendMode = blend)
        }
        ReadaloudHighlight.Underline -> {
            val line = color?.let { highlightLine(it, dark = !light) } ?: accent
            for (index in mark.areas.indices) {
                val area = mark.areas[index]
                drawRoundRect(line, Offset(area.left + left, area.top + top), area.size, CornerRadius(area.height / 2))
            }
        }
        ReadaloudHighlight.Dim -> {
            clipPath(merged(2.dp.toPx()), ClipOp.Difference) {
                val page = Size(viewport.screen.width.toFloat(), viewport.screen.height.toFloat())
                drawRect(paper.copy(alpha = 0.6f), origin, page)
            }
        }
    }
}

/** Whether the page has room for the way back to the audio's place, when there is one. */
internal fun showsSyncPill(state: ReaderUiState, annotations: ReaderAnnotationUi): Boolean =
    state.search == null && !coversPage(state, annotations) &&
        !(syncOfferLayerShown(state, annotations) && syncOfferHidesReturn(state.offerForm))

/** What the controls show; not the place, which changes twice a second. */
private data class NarrationView(val open: Boolean, val active: Boolean, val problem: PlaybackProblem?)

/**
 * Play, the skips and the way to the player, in one direction as every player has them. Without a book in the
 * player only Play and the way there do something, and there is nothing to close.
 */
@Composable
internal fun NarrationControls(
    readaloud: () -> ReadaloudState?,
    skipBackSecs: Int,
    skipForwardSecs: Int,
    actions: ReadaloudActions,
    modifier: Modifier = Modifier,
) {
    val view by remember(readaloud) {
        derivedStateOf {
            readaloud()?.playback.let { NarrationView(it != null, it?.active == true, it?.problem) }
        }
    }
    val label = tr("reader-narration")
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.fillMaxWidth().semantics {
                isTraversalGroup = true
                contentDescription = label
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onListenOnly, modifier = Modifier.size(Layout.touchTarget)) {
                Icon(VersoIcons.Headphones, contentDescription = tr("reader-listen-only"))
            }
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val problem = view.problem
                if (problem != null) {
                    Text(
                        text = tr(problem.messageId),
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    IconButton(
                        onClick = actions.onSkipBack,
                        enabled = view.open,
                        modifier = Modifier.size(Layout.touchTarget),
                    ) {
                        Icon(VersoIcons.SkipBack, contentDescription = tr("audio-skip-back", skipBackSecs.toLong()))
                    }
                }
                IconButton(onClick = actions.onPlayOrPause, modifier = Modifier.size(Layout.touchTarget)) {
                    Icon(
                        if (view.active) VersoIcons.Pause else VersoIcons.Play,
                        contentDescription = tr(if (view.active) "audio-pause" else "audio-play"),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (problem == null) {
                    IconButton(
                        onClick = actions.onSkipForward,
                        enabled = view.open,
                        modifier = Modifier.size(Layout.touchTarget),
                    ) {
                        Icon(
                            VersoIcons.SkipForward,
                            contentDescription = tr("audio-skip-forward", skipForwardSecs.toLong()),
                        )
                    }
                }
            }
            if (view.open) {
                IconButton(onClick = actions.onClose, modifier = Modifier.size(Layout.touchTarget)) {
                    Icon(
                        VersoIcons.Close,
                        contentDescription = tr("audio-close"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Box(Modifier.size(Layout.touchTarget))
            }
        }
    }
}

/**
 * The way back to what is being narrated. It is smaller than the reader's other floating controls and stands
 * in the footer's place, to leave the text free; a finger still has the whole touch height.
 */
@Composable
internal fun NarrationSyncPill(onSync: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.minimumInteractiveComponentSize().height(SYNC_PILL_HEIGHT).blockPointerInput(),
        shape = Layout.controlShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.primary,
        shadowElevation = 2.dp,
    ) {
        Row(
            Modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onSync).padding(start = Space.s, end = Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(VersoIcons.Headphones, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(
                tr("reader-sync-audio"),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val SYNC_PILL_HEIGHT = 32.dp

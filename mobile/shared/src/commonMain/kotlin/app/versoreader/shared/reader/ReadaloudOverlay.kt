package app.versoreader.shared.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.versoreader.shared.core.CueGeometry
import app.versoreader.shared.core.NARRATION_DOCK_DP
import app.versoreader.shared.core.PlaybackProblem
import app.versoreader.shared.core.ReadaloudHighlight
import app.versoreader.shared.design.IconButton
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.VersoIcons
import app.versoreader.shared.i18n.tr
import app.versoreader.shared.playback.playedFraction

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
)

/** What the sentence spoken now is marked with: these areas, in page pixels, in or around which [style] paints. */
internal data class NarrationMark(val style: ReadaloudHighlight, val areas: List<Rect>)

/**
 * The mark for [shape]. An underline runs below the letters' own, where a saved
 * underline is drawn, so both stay visible on one sentence.
 */
internal fun narrationMark(shape: CueGeometry, style: ReadaloudHighlight, thickness: Float): NarrationMark =
    NarrationMark(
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
 * Paints [mark] over the page, whose saved highlights show through. [ink] is the accent and [paper] what the
 * rest of the page fades into.
 */
internal fun DrawScope.drawNarration(
    mark: NarrationMark,
    viewport: ReaderViewport,
    ink: Color,
    paper: Color,
    light: Boolean,
) {
    val origin = Offset(viewport.left.toFloat(), viewport.top.toFloat())
    val areas = mark.areas.map { it.translate(origin) }
    val corner = CornerRadius(3.dp.toPx())
    when (mark.style) {
        // Under the ink on light paper and over dark paper: the letters keep their contrast.
        ReadaloudHighlight.Tint -> areas.forEach {
            val blend = if (light) BlendMode.Multiply else BlendMode.Screen
            drawRoundRect(ink.copy(alpha = 0.24f), it.topLeft, it.size, corner, blendMode = blend)
        }
        ReadaloudHighlight.Underline -> areas.forEach {
            drawRoundRect(ink, it.topLeft, it.size, CornerRadius(it.height / 2))
        }
        ReadaloudHighlight.Dim -> {
            val spoken = Path().apply { areas.forEach { addRoundRect(RoundRect(it.inflate(2.dp.toPx()), corner)) } }
            clipPath(spoken, ClipOp.Difference) {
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
 * player only Play and the way there do something. [closes] adds the button that ends the narration.
 */
@Composable
internal fun NarrationControls(
    readaloud: () -> ReadaloudState?,
    skipBackSecs: Int,
    skipForwardSecs: Int,
    actions: ReadaloudActions,
    closes: Boolean,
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
            if (closes) {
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

/** The controls under the page, in the room [ReaderViewport.docked] left them. [viewport] is the docked one. */
@Composable
internal fun NarrationDock(
    readaloud: () -> ReadaloudState?,
    viewport: ReaderViewport,
    skipBackSecs: Int,
    skipForwardSecs: Int,
    actions: ReadaloudActions,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    val density = LocalDensity.current
    val bottom = with(density) { viewport.bottom.toDp() } - NARRATION_DOCK_DP.dp
    val gutter = Layout.gutter(with(density) { viewport.screen.width.toDp() })
    Box(
        modifier
            .fillMaxWidth()
            .padding(
                start = with(density) { viewport.startInset(LocalLayoutDirection.current).toDp() },
                end = with(density) { viewport.endInset(LocalLayoutDirection.current).toDp() },
                bottom = bottom.coerceAtLeast(0.dp),
            )
            .height(NARRATION_DOCK_DP.dp)
            .background(MaterialTheme.colorScheme.background)
            .blockPointerInput(),
    ) {
        // Read while drawing, as it moves twice a second.
        Canvas(Modifier.fillMaxWidth().height(2.dp)) {
            drawRect(track)
            drawRect(accent, size = Size(size.width * playedFraction(readaloud()?.playback), size.height))
        }
        NarrationControls(
            readaloud, skipBackSecs, skipForwardSecs, actions, closes = true,
            // The icons' edges, not their touch targets, line up with the text.
            Modifier.align(Alignment.BottomCenter).padding(horizontal = (gutter - Space.m).coerceAtLeast(0.dp))
                .height(NARRATION_DOCK_DP.dp),
        )
    }
}

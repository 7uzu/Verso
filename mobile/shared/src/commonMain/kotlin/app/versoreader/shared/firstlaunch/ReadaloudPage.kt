package app.versoreader.shared.firstlaunch

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.versoreader.shared.LocalReducedMotion
import app.versoreader.shared.core.BookFont
import app.versoreader.shared.core.DemoAudioPlayer
import app.versoreader.shared.core.PhoneSettings
import app.versoreader.shared.core.ReadaloudHighlight
import app.versoreader.shared.core.Samples
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.VersoChoices
import app.versoreader.shared.design.VersoControlLabel
import app.versoreader.shared.design.VersoIcons
import app.versoreader.shared.design.narrationInk
import app.versoreader.shared.design.paperPreviewColors
import app.versoreader.shared.design.rememberBookFontFamily
import app.versoreader.shared.i18n.tr
import app.versoreader.shared.reader.LINE_CORNER_DP
import app.versoreader.shared.reader.LineShapePath
import app.versoreader.shared.reader.NarrationPaint
import app.versoreader.shared.settings.effectiveTypeface
import app.versoreader.shared.settings.readingTheme

internal data class CueSpan(val start: Int, val end: Int)

internal data class DemoPassage(
    val text: AnnotatedString,
    val spans: List<CueSpan>,
)

/** Returns the index of the cue spoken at [positionMs], or -1 when [cues] is empty. */
internal fun activeCueIndex(positionMs: Int, cues: List<DemoCue> = ReadaloudDemo.cues): Int {
    if (cues.isEmpty()) return -1
    val index = cues.indexOfFirst { positionMs >= it.startMs && positionMs < it.endMs }
    if (index >= 0) return index
    return if (positionMs < cues.first().startMs) 0 else cues.lastIndex
}

/** Builds the tappable English demo passage and records each cue's character range. */
internal fun readaloudDemoPassage(
    cues: List<DemoCue>,
    activeIndex: Int,
    activeTextColor: Color?,
    onCueTap: (Int) -> Unit,
): DemoPassage {
    val spans = mutableListOf<CueSpan>()
    val text = buildAnnotatedString {
        cues.forEachIndexed { index, cue ->
            if (index > 0) append(' ')
            val start = length
            val style = if (index == activeIndex && activeTextColor != null) {
                SpanStyle(color = activeTextColor)
            } else {
                SpanStyle()
            }
            withLink(LinkAnnotation.Clickable("cue-$index", TextLinkStyles(style)) { onCueTap(index) }) {
                append(cue.text)
            }
            spans += CueSpan(start, length)
        }
    }
    return DemoPassage(text, spans)
}

/** Computes one bounding box per visual line covered by `[start, end)` in [layout]. */
internal fun cueLineBoxes(layout: TextLayoutResult, start: Int, end: Int): List<Rect> {
    if (start >= end || layout.layoutInput.text.isEmpty()) return emptyList()
    val maxOffset = layout.layoutInput.text.length - 1
    val clampedStart = start.coerceIn(0, maxOffset)
    val clampedEnd = (end - 1).coerceIn(clampedStart, maxOffset)
    val firstLine = layout.getLineForOffset(clampedStart)
    val lastLine = layout.getLineForOffset(clampedEnd)
    val boxes = mutableListOf<Rect>()
    for (line in firstLine..lastLine) {
        val lineStart = maxOf(clampedStart, layout.getLineStart(line))
        val lineEndExclusive = minOf(clampedEnd + 1, layout.getLineEnd(line, visibleEnd = true))
        val lineEnd = (lineEndExclusive - 1).coerceAtLeast(lineStart)
        val firstBox = layout.getBoundingBox(lineStart)
        val lastBox = layout.getBoundingBox(lineEnd)
        val left = minOf(firstBox.left, lastBox.left)
        val right = maxOf(firstBox.right, lastBox.right)
        if (right > left) {
            boxes += Rect(left, layout.getLineTop(line), right, layout.getLineBottom(line))
        }
    }
    return boxes
}

internal fun ReadaloudHighlight.labelKey(): String = when (this) {
    ReadaloudHighlight.Tint -> "settings-readaloud-highlight-tint"
    ReadaloudHighlight.Text -> "settings-readaloud-highlight-text"
    ReadaloudHighlight.Underline -> "settings-readaloud-highlight-underline"
    ReadaloudHighlight.Dim -> "settings-readaloud-highlight-dim"
}

/** Releases [player] on step leave, dispose, or ON_STOP. */
@Composable
internal fun DemoAudioLifecycle(player: DemoAudioPlayer) {
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        player.release()
    }
}

@Composable
internal fun ReadaloudPage(
    settings: PhoneSettings,
    dark: Boolean,
    fonts: List<BookFont>,
    player: DemoAudioPlayer,
    samples: Samples,
    onHighlight: (ReadaloudHighlight) -> Unit,
) {
    val playback = player.state.collectAsState()
    val reducedMotion = LocalReducedMotion.current
    DemoAudioLifecycle(player)

    // The position changes many times a second; the page only when the sentence does.
    val activeIndex by remember(playback) { derivedStateOf { activeCueIndex(playback.value.positionMs) } }
    val playing by remember(playback) { derivedStateOf { playback.value.playing } }
    val paper = paperPreviewColors(settings.readingTheme(dark))
    val accent = MaterialTheme.colorScheme.primary
    val highlight = settings.readaloudHighlight
    val color = settings.readaloudColor
    val paint = remember(color, accent, paper) { NarrationPaint(color, accent, paper.background, paper.text) }
    val targetInk = if (highlight == ReadaloudHighlight.Text) {
        narrationInk(color, accent, paper.background)
    } else {
        paper.text
    }
    val activeInk by animateColorAsState(
        targetValue = targetInk,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 180),
        label = "demo-readaloud-ink",
    )

    val typography = settings.typography
    val family = rememberBookFontFamily(fonts.firstOrNull { it.name == effectiveTypeface(typography.font, false) })
    val size = with(LocalDensity.current) { (typography.sizePt * 160f / 72f).dp.toSp() }
    val passage = remember(activeIndex, highlight, activeInk, player) {
        readaloudDemoPassage(
            cues = ReadaloudDemo.cues,
            activeIndex = activeIndex,
            activeTextColor = activeInk.takeIf { highlight == ReadaloudHighlight.Text },
            onCueTap = { index ->
                ReadaloudDemo.cues.getOrNull(index)?.let { player.seekAndPlay(it.startMs) }
            },
        )
    }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val lineShape = remember { LineShapePath() }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(Layout.itemShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Layout.itemShape)
            .background(paper.background),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.fillMaxWidth().padding(Space.m)) {
                Text(
                    text = passage.text,
                    modifier = Modifier.fillMaxWidth().drawWithContent {
                        val layout = textLayout
                        val span = passage.spans.getOrNull(activeIndex)
                        val boxes = if (layout != null && span != null) {
                            cueLineBoxes(layout, span.start, span.end)
                        } else {
                            emptyList()
                        }
                        val cornerPx = LINE_CORNER_DP.dp.toPx()
                        fun mergedPath(grow: Float): androidx.compose.ui.graphics.Path {
                            lineShape.lines.clear()
                            boxes.forEach { box ->
                                lineShape.lines.add(
                                    box.left - grow,
                                    box.top - grow,
                                    box.right + grow,
                                    box.bottom + grow,
                                )
                            }
                            return lineShape.build(cornerPx)
                        }
                        drawContent()
                        when (highlight) {
                            // Blended over the letters, as the reader does.
                            ReadaloudHighlight.Tint -> if (boxes.isNotEmpty()) {
                                drawPath(mergedPath(2.dp.toPx()), paint.fill, blendMode = paint.fillBlend)
                            }
                            ReadaloudHighlight.Underline -> if (boxes.isNotEmpty()) {
                                val thickness = 2.5.dp.toPx()
                                boxes.forEach { box ->
                                    val top = (box.bottom - thickness).coerceAtLeast(box.top)
                                    drawRoundRect(
                                        color = paint.line,
                                        topLeft = Offset(box.left, top),
                                        size = Size(box.right - box.left, thickness),
                                        cornerRadius = CornerRadius(thickness / 2f),
                                    )
                                }
                            }
                            ReadaloudHighlight.Dim -> if (boxes.isNotEmpty()) {
                                clipPath(mergedPath(2.dp.toPx()), ClipOp.Difference) {
                                    drawRect(paper.background.copy(alpha = 0.6f))
                                }
                            }
                            else -> Unit
                        }
                    },
                    color = paper.text,
                    fontFamily = family,
                    fontSize = size,
                    lineHeight = size * (typography.lineSpacing / 100f),
                    onTextLayout = { textLayout = it },
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = Space.m, vertical = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val playLabel = tr(if (playing) "audio-pause" else "audio-play")
            Surface(
                modifier = Modifier
                    .heightIn(min = Layout.touchTarget)
                    .clip(Layout.controlShape)
                    .clickable(role = Role.Button, onClick = { player.togglePlayPause() }),
                shape = Layout.controlShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Row(
                    Modifier.padding(horizontal = Space.m, vertical = Space.xs),
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (playing) VersoIcons.Pause else VersoIcons.Play,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(playLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
            Text(
                tr("first-launch-readaloud-tap-hint"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    VersoControlLabel(tr("settings-readaloud-highlight"), Modifier.padding(top = Space.s))
    val labels = ReadaloudHighlight.entries.associateWith { tr(it.labelKey()) }
    VersoChoices(
        options = ReadaloudHighlight.entries,
        selected = highlight,
        label = labels::getValue,
        onSelect = onHighlight,
    )

    Column(Modifier.fillMaxWidth().padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        SampleReadaloudCard(samples)
        Text(
            tr("first-launch-readaloud-works-with"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

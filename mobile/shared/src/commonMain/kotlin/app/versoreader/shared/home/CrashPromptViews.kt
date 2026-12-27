package app.versoreader.shared.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import app.versoreader.shared.core.PendingPrompt
import app.versoreader.shared.design.Button
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.TextButton
import app.versoreader.shared.design.VersoSection
import app.versoreader.shared.design.VersoSheet
import app.versoreader.shared.i18n.tr

/** The offer to send a crash report, in Home's own flow so that it covers nothing. */
@Composable
internal fun CrashPromptCard(
    state: CrashPromptState,
    onDetails: () -> Unit,
    onDismiss: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Layout.cardShape,
        color = colors.surfaceVariant,
        contentColor = colors.onSurface,
    ) {
        // The buttons sit nearer the card's edges than the text: their labels have padding of their own.
        Column(
            Modifier.padding(top = Space.m, bottom = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            val text = Modifier.padding(horizontal = Space.l)
            Text(
                tr("home-crash-title"),
                text.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(tr("home-crash-text"), text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            state.noteId?.let {
                Text(
                    tr(it),
                    text.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = Space.s),
                horizontalArrangement = Arrangement.End,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDetails, shape = Layout.controlShape) { Text(tr("home-crash-details")) }
                TextButton(onClick = onDismiss, enabled = !state.busy, shape = Layout.controlShape) {
                    Text(tr("home-crash-dismiss"))
                }
                Button(onClick = onSend, enabled = !state.busy, shape = Layout.controlShape) {
                    Text(tr(if (state.sending) "home-crash-sending" else "home-crash-send"))
                }
            }
        }
    }
}

/** What the report holds: the files' exact text, and what goes beside them. */
@Composable
internal fun CrashReportSheet(prompt: PendingPrompt, onDismiss: () -> Unit) {
    // A log is up to 256 KB: laid out in pieces, as they scroll into view.
    val files = remember(prompt) { prompt.files.map { file -> file.name to file.text?.let(::reportBlocks) } }
    VersoSheet(
        title = tr("home-crash-report-title"),
        closeLabel = tr("common-close"),
        onDismiss = onDismiss,
        scrolls = false,
    ) {
        val note = MaterialTheme.typography.bodyMedium
        val exact = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            textDirection = TextDirection.Ltr,
        )
        LazyColumn(Modifier.fillMaxWidth()) {
            item { Text(tr("home-crash-report-removed"), style = note) }
            item { Text(tr("home-crash-report-device"), Modifier.padding(top = Space.s), style = note) }
            files.forEach { (name, blocks) ->
                item { VersoSection(name) }
                if (blocks == null) {
                    item { Text(tr("home-crash-report-binary"), style = note) }
                } else {
                    items(blocks) { Text(it, Modifier.fillMaxWidth(), style = exact) }
                }
            }
        }
    }
}

/**
 * [text] in pieces of at most [limit] characters, cut at line ends where a line fits. Each cut at a
 * line end takes that newline, which the next piece's start shows.
 */
internal fun reportBlocks(text: String, limit: Int = 2000): List<String> {
    val blocks = mutableListOf<String>()
    var start = 0
    while (text.length - start > limit) {
        val newline = text.lastIndexOf('\n', start + limit)
        if (newline >= start) {
            blocks += text.substring(start, newline)
            start = newline + 1
        } else {
            var end = start + limit
            // Not through the middle of a character.
            if (text[end - 1].isHighSurrogate()) end--
            blocks += text.substring(start, end)
            start = end
        }
    }
    if (start < text.length) blocks += text.substring(start)
    return blocks
}

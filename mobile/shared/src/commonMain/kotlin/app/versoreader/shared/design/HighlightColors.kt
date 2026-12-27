package app.versoreader.shared.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.versoreader.shared.core.HighlightColor

/** The dot a colour picker shows for [color]: the saved-passages cue's swatch. */
internal fun highlightSwatch(color: HighlightColor): Color = when (color) {
    HighlightColor.Yellow -> Color(0xFFFDD835)
    HighlightColor.Orange -> Color(0xFFFB8C00)
    HighlightColor.Blue -> Color(0xFF64B5F6)
    HighlightColor.Pink -> Color(0xFFF06292)
    HighlightColor.Green -> Color(0xFF66BB6A)
}

/**
 * The fill a saved highlight paints under its text, for the light or dark
 * page ([dark]); the same values `verso-core`'s `Tint` uses, so a preview
 * shows what the page will.
 */
internal fun highlightFill(color: HighlightColor, dark: Boolean): Color = when (color) {
    HighlightColor.Yellow -> if (dark) Color(0xFF916F00) else Color(0xFFFFDE6E)
    HighlightColor.Orange -> if (dark) Color(0xFFA05514) else Color(0xFFFFB687)
    HighlightColor.Blue -> if (dark) Color(0xFF3264A5) else Color(0xFFAAD2FF)
    HighlightColor.Pink -> if (dark) Color(0xFF96466E) else Color(0xFFFFB4D2)
    HighlightColor.Green -> if (dark) Color(0xFF467837) else Color(0xFFAFE196)
}

/** The line an underline or strikethrough paints; the same `Tint` values as [highlightFill]. */
internal fun highlightLine(color: HighlightColor, dark: Boolean): Color = when (color) {
    HighlightColor.Yellow -> if (dark) Color(0xFFF0C828) else Color(0xFFC89600)
    HighlightColor.Orange -> if (dark) Color(0xFFFF9632) else Color(0xFFE66E00)
    HighlightColor.Blue -> if (dark) Color(0xFF6EAAFF) else Color(0xFF1E64DC)
    HighlightColor.Pink -> if (dark) Color(0xFFFF78BE) else Color(0xFFD23282)
    HighlightColor.Green -> if (dark) Color(0xFF78D26E) else Color(0xFF28963C)
}

/** The app's own colour as a first choice beside the highlight colours. */
internal class AccentDot(val label: String, val onPick: () -> Unit)

/**
 * A row of 48 dp colour dots, the selected one ringed. The reader's sheets
 * and Settings share it; each dot names its colour. With [accent], no colour
 * [selected] is the app's own.
 */
@Composable
internal fun HighlightColorDots(
    selected: HighlightColor?,
    labels: (HighlightColor) -> String,
    onPick: (HighlightColor) -> Unit,
    modifier: Modifier = Modifier,
    accent: AccentDot? = null,
) {
    Row(
        modifier = modifier.selectableGroup(),
        // Six dots touch, to fit a narrow phone.
        horizontalArrangement = Arrangement.spacedBy(if (accent == null) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (accent != null) ColorDot(MaterialTheme.colorScheme.primary, selected == null, accent.label, accent.onPick)
        HighlightColor.entries.forEach { color ->
            ColorDot(highlightSwatch(color), color == selected, labels(color)) { onPick(color) }
        }
    }
}

@Composable
private fun ColorDot(color: Color, picked: Boolean, label: String, onPick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected = picked, role = Role.RadioButton, onClick = onPick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(color)
                .border(
                    width = if (picked) 3.dp else 1.dp,
                    color = if (picked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    shape = CircleShape,
                ),
        )
    }
}

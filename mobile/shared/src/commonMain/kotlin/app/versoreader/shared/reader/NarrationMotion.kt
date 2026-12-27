package app.versoreader.shared.reader

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import app.versoreader.shared.core.ReadaloudMotion

/** How long the mark slides, in milliseconds; 0 for not at all. Slower, it would trail behind the voice. */
internal fun markSlideMillis(motion: ReadaloudMotion?, reducedMotion: Boolean): Int = when {
    reducedMotion -> 0
    else -> when (motion ?: ReadaloudMotion.Normal) {
        ReadaloudMotion.Off -> 0
        ReadaloudMotion.Fast -> 120
        ReadaloudMotion.Normal -> 200
        ReadaloudMotion.Slow -> 400
    }
}

/** A sentence too short to be seen between two looks at the audio may be passed over. */
private const val NEXT_CUES = 3

/**
 * Slides the mark of the spoken sentence to the next one, on one page: a new page or layout takes a new
 * [NarrationMotion]. [shown] is read only while drawing, so a slide composes nothing.
 */
internal class NarrationMotion {
    private var from by mutableStateOf(emptyList<Rect>())
    private var target by mutableStateOf<NarrationMark?>(null)
    private var progress by mutableFloatStateOf(1f)

    /** The mark to paint now. */
    val shown: NarrationMark?
        get() = target?.let { if (progress == 1f) it else it.copy(areas = slidAreas(from, it.areas, progress)) }

    /** Moves the mark to [mark] in [slideMs]. Cancelled by the next one, which goes on from where this got to. */
    suspend fun show(mark: NarrationMark?, slideMs: Int) {
        val now = shown
        if (now == mark) return
        val slides = slideMs > 0 && now != null && mark != null && (mark == target || slidesTo(now, mark))
        from = if (slides) now.areas else emptyList()
        target = mark
        progress = if (slides) 0f else 1f
        if (slides) animate(0f, 1f, animationSpec = tween(slideMs, easing = StandardEasing)) { value, _ -> progress = value }
    }
}

/**
 * Whether the mark slides from [from] to [to]: only to what is read next, and not up to the top of a second
 * column or page. A skip or another style shows at once.
 */
internal fun slidesTo(from: NarrationMark, to: NarrationMark): Boolean {
    if (from.style != to.style) return false
    val last = from.cues.maxOrNull() ?: return false
    val next = to.cues.minOrNull() ?: return false
    val old = from.areas.firstOrNull() ?: return false
    val new = to.areas.firstOrNull() ?: return false
    return next - last in 1..NEXT_CUES && new.bottom > old.top
}

/** The areas at [part] of the way, line by line. Lines only one side has grow out of the other's last, or shrink into it. */
internal fun slidAreas(from: List<Rect>, to: List<Rect>, part: Float): List<Rect> {
    if (from.isEmpty() || to.isEmpty()) return to
    return List(maxOf(from.size, to.size)) { lerp(from.getOrElse(it) { from.last() }, to.getOrElse(it) { to.last() }, part) }
}

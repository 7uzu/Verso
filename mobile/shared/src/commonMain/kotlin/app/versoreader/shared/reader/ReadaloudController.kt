package app.versoreader.shared.reader

import app.versoreader.shared.core.AudioPlayer
import app.versoreader.shared.core.AudioPoint
import app.versoreader.shared.core.CueGeometry
import app.versoreader.shared.core.PlaybackStatus
import app.versoreader.shared.core.ReaderCue
import app.versoreader.shared.core.ReaderNarration
import app.versoreader.shared.core.ReaderEvent
import app.versoreader.shared.core.ReaderPage
import app.versoreader.shared.core.ReaderSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class ReadaloudState(
    val cue: Int?,
    val geometry: CueGeometry?,
    val freeRoam: Boolean,
    val generation: Long?,
    val page: Int?,
)

/**
 * Follows the application player while this reader is bound. The clip index stays stable
 * across layouts. Only a missing shape on a new cue or layout needs the book thread.
 */
class ReadaloudController internal constructor(private val scope: CoroutineScope, private val player: AudioPlayer?) {
    private val mutable = MutableStateFlow<ReadaloudState?>(null)
    val state = mutable.asStateFlow()
    private var reader: ReaderSession? = null
    private var ticks: Job? = null
    private var foreground = true
    private var cues = emptyList<ReaderCue>()
    private var tracks = emptyMap<Int, List<Int>>()
    private var shown: ReaderPage? = null
    private var at: AudioPoint? = null

    /** Heard last, but a page was read since: it holds only while the first page shows its sentence. */
    private var heard: AudioPoint? = null
    private var browsing = false
    private var previewing = false
    private var request = 0L
    private var starting = false
    private var locatedCue: Int? = null

    internal fun open(session: ReaderSession, narration: ReaderNarration) {
        reader = session
        cues = narration.cues
        tracks = cues.indices.groupBy { cues[it].track }.mapValues { (_, indices) -> indices.sortedBy { cues[it].beginMs } }
        at = narration.place?.takeIf { narration.listened }
        heard = narration.place?.takeIf { !narration.listened }
        shown = session.page.value
        watch()
    }

    internal fun foreground(visible: Boolean) {
        if (foreground == visible) return
        foreground = visible
        invalidate()
        ticks?.cancel()
        if (visible) watch()
    }

    private fun watch() {
        if (!foreground) return
        val player = player ?: return
        val session = reader ?: return
        ticks = scope.launch {
            player.state.collectLatest { playback ->
                if (playback?.bookId != session.bookId || playback.status == PlaybackStatus.Loading) {
                    update()
                    return@collectLatest
                }
                do {
                    at = player.position() ?: playback.at
                    update()
                    if (playback.status != PlaybackStatus.Playing) break
                    delay(100)
                } while (true)
            }
        }
    }

    internal fun close() {
        ticks?.cancel()
        ticks = null
        reader = null
        cues = emptyList()
        tracks = emptyMap()
        at = null
        heard = null
        shown = null
        browsing = false
        previewing = false
        invalidate()
        mutable.value = null
    }

    private fun invalidate() {
        request++
        starting = false
        locatedCue = null
    }

    internal fun layout(generation: Long) {
        if (shown?.generation == generation) return
        invalidate()
        shown = null
        update()
    }

    internal fun page(page: ReaderPage) {
        if (reader?.layout?.value?.generation != page.generation || shown == page) return
        if (shown?.generation != page.generation) invalidate()
        shown = page
        update()
    }

    internal fun preview(active: Boolean) {
        previewing = active
        invalidate()
        update()
    }

    internal fun browse() {
        browsing = true
        invalidate()
        update()
    }

    fun syncToAudio() {
        browsing = false
        invalidate()
        update()
    }

    /** Start at the selected XPointer or the top of the page. */
    fun playFromHere(position: String? = null) {
        val page = shown ?: return
        if (previewing) return
        invalidate()
        starting = true
        reader?.locateCue(page.generation, request, null, position)
    }

    fun play() {
        val session = reader ?: return
        val player = player ?: return
        when {
            browsing || at == null -> playFromHere()
            // It goes on where it stands, or from the start once it played out.
            player.state.value?.bookId == session.bookId -> player.play(session.bookId)
            else -> player.play(session.bookId, at)
        }
    }

    internal fun located(answer: ReaderEvent.CueLocated) {
        val session = reader ?: return
        val page = shown ?: return
        if (!foreground || previewing || answer.requestId != request || answer.generation != page.generation ||
            session.layout.value?.generation != page.generation
        ) return
        if (starting) {
            starting = false
            val index = answer.cue ?: page.cueRects.firstNotNullOfOrNull { it.cues.firstOrNull() } ?: return
            val cue = cues.getOrNull(index) ?: return
            val start = AudioPoint(cue.track, cue.beginMs)
            at = start
            player?.play(session.bookId, start)
            syncToAudio()
        } else if (!browsing && answer.cue == mutable.value?.cue && answer.page != null && answer.page != page.page) {
            session.followCue(page.generation, answer.page)
        }
    }

    private fun ReaderPage.shows(cue: Int?) = cue != null && cueRects.any { cue in it.cues }

    private fun active(point: AudioPoint): Int? {
        val indices = tracks[point.track] ?: return null
        var low = 0
        var high = indices.size
        while (low < high) {
            val mid = (low + high) / 2
            if (cues[indices[mid]].beginMs <= point.positionMs) low = mid + 1 else high = mid
        }
        val index = indices.getOrNull(low - 1) ?: return null
        return index.takeIf { point.positionMs < (cues[index].endMs ?: Long.MAX_VALUE) }
    }

    private fun update() {
        val session = reader ?: return
        val page = shown
        if (page != null) {
            heard?.let { place -> if (at == null && !browsing && page.shows(active(place))) at = place }
            heard = null
        }
        val cue = at?.let(::active)
        val geometry = if (previewing || cue == null) null else page?.cueRects?.firstOrNull { cue in it.cues }
        mutable.value = ReadaloudState(cue, geometry, browsing && at != null, page?.generation, page?.page)
        if (!foreground || previewing || starting || browsing || page == null) return
        if (cue == null || geometry != null) {
            if (locatedCue != null) invalidate()
        } else if (locatedCue != cue) {
            locatedCue = cue
            session.locateCue(page.generation, ++request, cue, null)
        }
    }
}

package app.versoreader.shared.reader

import app.versoreader.shared.core.AudioPlayer
import app.versoreader.shared.core.AudioPoint
import app.versoreader.shared.core.CueGeometry
import app.versoreader.shared.core.PlaybackState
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

/** The longest silence between two clips in which the first one's sentence stays marked. */
private const val HELD_GAP_MS = 1_000L

/** A readaloud open in the reader. */
data class ReadaloudState(
    val cue: Int?,
    val geometry: CueGeometry?,
    /** The reader was browsed away from the audio's place, and stays where it is. */
    val freeRoam: Boolean,
    val generation: Long?,
    val page: Int?,
    /** The player's, while it has this book; null with no narration to control. */
    val playback: PlaybackState? = null,
) {
    /** Whether to offer the way back to the audio's place. */
    val offersSync: Boolean get() = freeRoam && playback != null

    /** The sentence to mark on a page. Nothing is marked for who only reads. */
    val marked: CueGeometry? get() = geometry.takeIf { playback != null }
}

/**
 * Follows the application player while this reader is bound. The clip index stays stable
 * across layouts. Only a missing shape on a new cue or layout needs the book thread.
 * The controls here ask the player, whose state comes back in [ReadaloudState.playback].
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

    /** The audio's place was asked for, also before the book is open. */
    private var synced = false

    /** The paused player may stand behind what was read since: the first page then stays. */
    private var readSince = false
    private var previewing = false

    /** Something over the page is in use, which a page turned by the audio would close. */
    private var held = false
    private var request = 0L

    /** What waits for the place of the visible page or a selection; null tells that nothing is narrated there. */
    private var starting: ((AudioPoint?) -> Unit)? = null
    private var locatedCue: Int? = null

    internal fun open(session: ReaderSession, narration: ReaderNarration) {
        reader = session
        cues = narration.cues
        tracks = cues.indices.groupBy { cues[it].track }.mapValues { (_, indices) -> indices.sortedBy { cues[it].beginMs } }
        at = narration.place?.takeIf { narration.listened }
        heard = narration.place?.takeIf { !narration.listened }
        readSince = !narration.listened && !synced && playback()?.active == false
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
        synced = false
        readSince = false
        previewing = false
        invalidate()
        mutable.value = null
    }

    private fun invalidate() {
        request++
        starting = null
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

    /** Pages stay while [active], then go to where the audio is by then. */
    internal fun hold(active: Boolean) {
        if (held == active) return
        held = active
        // The menu that asked for a place closes with it.
        if (starting == null) invalidate()
        update()
    }

    internal fun browse() {
        browsing = true
        synced = false
        invalidate()
        update()
    }

    /** Goes to the audio's place and follows it from there. */
    fun syncToAudio() {
        browsing = false
        synced = true
        readSince = false
        invalidate()
        update()
    }

    /** Start at the selected XPointer or the top of the page. */
    fun playFromHere(position: String? = null) = locate(position) { it?.let(::start) }

    /** Asks for the first narrated place from [position], or from the top of the page. False where it can't. */
    private fun locate(position: String?, found: (AudioPoint?) -> Unit): Boolean {
        val page = shown ?: return false
        val session = reader ?: return false
        if (previewing) return false
        invalidate()
        starting = found
        session.locateCue(page.generation, request, null, position)
        return true
    }

    private fun start(from: AudioPoint) {
        val session = reader ?: return
        at = from
        player?.play(session.bookId, from)
        syncToAudio()
    }

    /** The sentence at a point of the page, in its pixels. */
    internal fun cueAt(x: Int, y: Int): Int? = shown?.cueRects?.firstOrNull { shape ->
        shape.rects.any { x in it.x..it.x + it.width && y in it.y..it.y + it.height }
    }?.cues?.firstOrNull()

    internal fun playCue(index: Int) {
        val cue = cues.getOrNull(index) ?: return
        invalidate()
        start(AudioPoint(cue.track, cue.beginMs))
    }

    fun play() {
        val session = reader ?: return
        val player = player ?: return
        when {
            // Past the last narrated page it goes on from its own place.
            browsing || at == null -> locate(null) { if (it == null) player.play(session.bookId) else start(it) }
            // It goes on where it stands, or from the start once it played out.
            playback() != null -> player.play(session.bookId)
            else -> player.play(session.bookId, at)
        }
    }

    fun playOrPause() {
        if (playback()?.active == true) player?.pause() else play()
    }

    fun skipBack() = skip { it.skipBack() }

    fun skipForward() = skip { it.skipForward() }

    private fun skip(step: (AudioPlayer) -> Unit) {
        if (playback() != null) player?.let(step)
    }

    /** Stops the narration and closes the player. The page stays. */
    fun stop() {
        val player = player?.takeIf { playback() != null } ?: return
        scope.launch { player.close() }
    }

    /**
     * Opens the book in the player for listening only, then [show]s that. Playing, it goes on. Otherwise it is
     * paused at the reader's place: the audio's, or the page's once the reader was browsed.
     */
    fun listen(show: () -> Unit) {
        val session = reader ?: return
        val player = player ?: return
        val here = at
        fun open(at: AudioPoint?) {
            player.open(session.bookId)
            at?.let(player::seekTo)
            show()
        }
        when {
            playback()?.active == true || playback() != null && !browsing -> show()
            !browsing && here != null -> open(here)
            !locate(null, ::open) -> open(null)
        }
    }

    /** The player's state, if it has this book. */
    private fun playback(): PlaybackState? = player?.state?.value?.takeIf { it.bookId == reader?.bookId }

    internal fun located(answer: ReaderEvent.CueLocated) {
        val session = reader ?: return
        val page = shown ?: return
        if (!foreground || previewing || answer.requestId != request || answer.generation != page.generation ||
            session.layout.value?.generation != page.generation
        ) return
        val found = starting
        if (found != null) {
            starting = null
            found(answer.cue?.let(cues::getOrNull)?.let { AudioPoint(it.track, it.beginMs) })
        } else if (!browsing && !held && answer.cue == locatedCue && answer.page != null && answer.page != page.page) {
            session.followCue(page.generation, answer.page)
        }
    }

    private fun ReaderPage.shows(cue: Int?) = cue != null && cueRects.any { cue in it.cues }

    /** The clip that plays at [point]; null between clips. */
    private fun active(point: AudioPoint): Int? = nearest(point)?.takeIf {
        point.positionMs >= cues[it].beginMs && point.positionMs < (cues[it].endMs ?: Long.MAX_VALUE)
    }

    /** The clip marked at [point]: the one that plays, or in a short silence the one before, so the mark doesn't blink. */
    private fun markedAt(point: AudioPoint): Int? {
        active(point)?.let { return it }
        val before = nearest(point) ?: return null
        val end = cues[before].endMs?.takeIf { point.positionMs >= it } ?: return null
        val indices = tracks.getValue(point.track)
        val next = indices.getOrNull(indices.indexOf(before) + 1) ?: return null
        return before.takeIf { cues[next].beginMs - end <= HELD_GAP_MS }
    }

    /** The clip whose page [point] belongs to: the last one begun, or the track's first before that. */
    private fun nearest(point: AudioPoint): Int? {
        val indices = tracks[point.track] ?: return null
        var low = 0
        var high = indices.size
        while (low < high) {
            val mid = (low + high) / 2
            if (cues[indices[mid]].beginMs <= point.positionMs) low = mid + 1 else high = mid
        }
        return indices[(low - 1).coerceAtLeast(0)]
    }

    private fun update() {
        val session = reader ?: return
        val page = shown
        if (page != null) {
            heard?.let { place -> if (at == null && !browsing && page.shows(active(place))) at = place }
            heard = null
        }
        val target = at?.let(::nearest)
        if (page != null && readSince && at != null) {
            readSince = false
            if (!page.shows(target)) browsing = true
        }
        val cue = at?.let(::active)
        val marked = at?.let(::markedAt)
        val geometry = if (previewing || marked == null) null else page?.cueRects?.firstOrNull { marked in it.cues }
        mutable.value = ReadaloudState(
            cue, geometry, browsing && at != null, page?.generation, page?.page, playback(),
        )
        if (!foreground || previewing || held || starting != null || browsing || page == null) return
        if (target == null || page.shows(target)) {
            if (locatedCue != null) invalidate()
        } else if (locatedCue != target) {
            locatedCue = target
            session.locateCue(page.generation, ++request, target, null)
        }
    }
}

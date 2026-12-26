package app.versoreader.shared.playback

import app.versoreader.shared.core.AudioChapter
import app.versoreader.shared.core.AudioPoint
import app.versoreader.shared.core.AudioTrack

/** Pauses up to this long go on exactly where they stopped. */
internal const val SHORT_PAUSE_MS = 15_000L

private const val LEAST_REWIND_MS = 2_000L

/** A pause this many times as long as the rewind: 5 minutes give 15 seconds. */
private const val PAUSE_PER_REWIND = 20

/** How close to a chapter's start "previous" still means the chapter before. */
private const val CHAPTER_JUST_STARTED_MS = 3_000L

/** How far to go back after a pause of [pausedMs], at most [mostSecs]; 0 turns it off. */
internal fun rewindMs(pausedMs: Long, mostSecs: Int): Long {
    if (mostSecs <= 0 || pausedMs <= SHORT_PAUSE_MS) return 0
    val most = maxOf(mostSecs * 1_000L, LEAST_REWIND_MS)
    return (pausedMs / PAUSE_PER_REWIND).coerceIn(LEAST_REWIND_MS, most)
}

/**
 * [from] moved by [byMs], into neighboring tracks where the durations on the way are known. Stops at
 * the ends of the book, and at a track's start when the one before has no duration.
 */
internal fun moved(from: AudioPoint, byMs: Long, tracks: List<AudioTrack>): AudioPoint {
    var track = from.track
    var position = from.positionMs + byMs
    while (position < 0) {
        val before = tracks.getOrNull(track - 1)?.durationMs ?: 0
        if (before <= 0) return AudioPoint(track, 0)
        track--
        position += before
    }
    while (true) {
        val duration = tracks.getOrNull(track)?.durationMs ?: 0
        if (duration <= 0 || position < duration) return AudioPoint(track, position)
        if (track >= tracks.lastIndex) return AudioPoint(track, duration)
        track++
        position -= duration
    }
}

/** Where chapters start; a book without any has its tracks instead. */
private fun starts(chapters: List<AudioChapter>, tracks: List<AudioTrack>): List<AudioPoint> =
    if (chapters.isEmpty()) tracks.indices.map { AudioPoint(it, 0) } else chapters.map { AudioPoint(it.track, it.startMs) }

private fun AudioPoint.isAfter(other: AudioPoint) =
    track > other.track || (track == other.track && positionMs > other.positionMs)

internal fun previousStart(at: AudioPoint, chapters: List<AudioChapter>, tracks: List<AudioTrack>): AudioPoint {
    val passed = starts(chapters, tracks).filterNot { it.isAfter(at) }
    val current = passed.lastOrNull() ?: return AudioPoint(0, 0)
    val justStarted = current.track == at.track && at.positionMs - current.positionMs < CHAPTER_JUST_STARTED_MS
    return if (justStarted) passed.getOrNull(passed.lastIndex - 1) ?: current else current
}

/** Null in the last chapter. */
internal fun nextStart(at: AudioPoint, chapters: List<AudioChapter>, tracks: List<AudioTrack>): AudioPoint? =
    starts(chapters, tracks).firstOrNull { it.isAfter(at) }

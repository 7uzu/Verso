package app.versoreader.shared.library

import app.versoreader.shared.core.BookAudio
import app.versoreader.shared.core.BookStatus
import app.versoreader.shared.core.Strings
import app.versoreader.shared.i18n.isolateBidi
import app.versoreader.shared.i18n.safeDisplayName
import app.versoreader.shared.stats.duration

/** "Read by Jane Doe", or null when the file names no narrator. */
internal fun Strings.narratedBy(audio: BookAudio?): String? {
    val name = safeDisplayName(audio?.narrator.orEmpty())
    return if (name.isEmpty()) null else fmt("book-narrator", mapOf("narrator" to isolateBidi(name)))
}

/** To the nearest minute, so a book barely started has as much left as it is long. */
private fun minutes(ms: Long): Long = ((ms + 30_000) / 60_000).coerceAtLeast(1)

/** The book's length, "5 h 12 min"; null when unknown. */
internal fun Strings.audioLength(audio: BookAudio?): String? {
    val ms = audio?.durationMs ?: 0
    return if (ms > 0) duration(minutes(ms)) else null
}

/** "3 h 5 min left" to play; null while that reads as the whole length, without a length and once finished. */
internal fun Strings.audioTimeLeft(audio: BookAudio?, status: BookStatus): String? {
    val ms = audio?.timeLeftMs ?: 0
    if (status == BookStatus.Finished || ms <= 0 || minutes(ms) >= minutes(audio?.durationMs ?: 0)) return null
    return fmt("book-time-left", mapOf("duration" to duration(minutes(ms))))
}

/** What a list says of an audio book's length: the time left once started, else all of it. */
internal fun Strings.audioTime(audio: BookAudio?, status: BookStatus): String? =
    audioTimeLeft(audio, status) ?: audioLength(audio)

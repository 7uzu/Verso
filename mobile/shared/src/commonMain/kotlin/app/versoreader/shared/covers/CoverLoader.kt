package app.versoreader.shared.covers

import app.versoreader.shared.core.StorytellerCoverResult
import app.versoreader.shared.core.VersoCore
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Loads cover PNG bytes from the core with a short timeout. */
class CoverLoader(private val core: VersoCore) {
    /** Loads the cached cover PNG (full or small) for [key], or null when unavailable. */
    suspend fun load(key: String, small: Boolean = false): ByteArray? =
        bounded { core.library.requestCover(key, small) }

    /** Loads the player's large cover of [bookId], or null when unavailable. */
    suspend fun loadPlayer(bookId: String): ByteArray? = bounded { core.library.requestPlayerCover(bookId) }

    /** Loads a Storyteller catalog cover thumbnail for [bookUuid], or null when unavailable. */
    suspend fun loadStoryteller(bookUuid: String, audiobook: Boolean, size: Int): ByteArray? =
        bounded {
            when (val result = core.storyteller.fetchCover(bookUuid, audiobook, size)) {
                is StorytellerCoverResult.Image -> result.bytes
                is StorytellerCoverResult.Failed -> null
            }
        }

    private suspend fun bounded(request: suspend () -> ByteArray?): ByteArray? =
        try {
            withTimeoutOrNull(COVER_TIMEOUT_MS) { request() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    private companion object {
        const val COVER_TIMEOUT_MS = 15_000L
    }
}

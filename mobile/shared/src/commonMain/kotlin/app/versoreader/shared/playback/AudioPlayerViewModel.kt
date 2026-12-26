package app.versoreader.shared.playback

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.versoreader.shared.core.AudioBookmark
import app.versoreader.shared.core.AudioBookmarkChange
import app.versoreader.shared.core.AudioFinish
import app.versoreader.shared.core.AudioPlayer
import app.versoreader.shared.core.AudioPoint
import app.versoreader.shared.core.AudioSession
import app.versoreader.shared.core.AudioTrack
import app.versoreader.shared.core.LibrarySnapshot
import app.versoreader.shared.core.PhoneSettings
import app.versoreader.shared.core.PlaybackState
import app.versoreader.shared.core.PlaybackStatus
import app.versoreader.shared.core.VersoCore
import app.versoreader.shared.i18n.safeDisplayName
import app.versoreader.shared.reader.FinishedListening
import app.versoreader.shared.reader.ReaderFinish
import app.versoreader.shared.reader.finishRead
import app.versoreader.shared.settings.SettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The quick sheets over the player; [PlayerSheetHost] draws them. */
enum class PlayerSheet { Chapters, Speed, SleepTimer, Bookmarks }

/** Where the audio was before a jump, for the button that goes back there. */
data class ReturnPlace(
    val at: AudioPoint,
    /** Into its chapter, as the scrubber showed it. */
    val chapterMs: Long,
    /** Null in a book without chapters. */
    val chapterIndex: Int?,
    val chapterTitle: String,
)

/** A short message over the player, shown once. */
data class PlayerNotice(
    val id: Long,
    val messageId: String,
    /** The bookmark just added, for Undo. */
    val bookmark: String? = null,
)

data class AudioPlayerUiState(
    val visible: Boolean = false,
    /** Book details were opened from the player, which returns once they close. */
    val showsDetails: Boolean = false,
    val returnTo: ReturnPlace? = null,
    val sheet: PlayerSheet? = null,
    val notice: PlayerNotice? = null,
    /** The open book's, in playing order; null until they are read. */
    val bookmarks: List<AudioBookmark>? = null,
    val bookmarksFailed: Boolean = false,
    /** The bookmark whose note is being written, over the sheet. */
    val editing: AudioBookmark? = null,
    /** The finish page over the player; null without a finish that waits to be looked at. */
    val finish: ReaderFinish? = null,
)

/**
 * The player's screen: whether it shows, and what it keeps beside [AudioPlayer.state], which has the
 * book. It shows the open book, whichever that is, and closes with it, also from the notification or
 * when the book is deleted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayerViewModel(
    private val core: VersoCore,
    private val player: AudioPlayer,
    private val settings: SettingsStore = SettingsStore(core),
) : ViewModel() {
    private val _state = MutableStateFlow(AudioPlayerUiState())
    val state: StateFlow<AudioPlayerUiState> = _state.asStateFlow()

    private var forgetting: Job? = null
    private var listing: Job? = null
    private var noting: Job? = null
    private var notices = 0L

    /** The book to show again after Android ended the app; null when the player isn't open. */
    val shownBookId: String? get() = player.state.value?.bookId?.takeIf { _state.value.visible }

    init {
        viewModelScope.launch {
            player.state.map { it?.bookId }.distinctUntilChanged().collect { bookId ->
                listing?.cancel()
                _state.update {
                    if (bookId == null) {
                        AudioPlayerUiState()
                    } else {
                        it.withoutSheet().copy(returnTo = null, notice = null, bookmarks = null, bookmarksFailed = false)
                    }
                }
            }
        }
        viewModelScope.launch {
            player.finished.collectLatest(::showFinish)
        }
        viewModelScope.launch {
            var before: LibrarySnapshot? = null
            core.library.librarySnapshot.collect { now ->
                val failed = player.state.value?.takeIf { it.status == PlaybackStatus.Failed }?.bookId
                // A failed book has no session to tell that it was deleted.
                if (failed != null && now?.partial == false && before.lists(failed) && !now.lists(failed)) player.close()
                before = now
            }
        }
    }

    private fun LibrarySnapshot?.lists(bookId: String) = this?.books?.any { it.id == bookId } == true

    /** Shows a book at its saved place without playing it, or as it is when it is the open one. */
    fun open(bookId: String) {
        player.open(bookId)
        show()
    }

    /** Plays a book from [at], or from where it stands, and shows it. */
    fun play(bookId: String, at: AudioPoint? = null) {
        player.play(bookId, at)
        show()
    }

    /** Shows the open book. */
    fun show() {
        if (player.state.value == null) return
        _state.update { it.copy(visible = true, showsDetails = false) }
    }

    /** After Android ended the app: [bookId] again, unless another book was opened since. */
    fun restore(bookId: String?) {
        if (bookId == null || _state.value.visible) return
        if (player.state.value == null) player.open(bookId)
        show()
    }

    /** Back to where the player was opened from; the audio stays as it is. A notice cut short doesn't come back. */
    fun collapse() = _state.update { it.withoutSheet().copy(visible = false, showsDetails = false, notice = null) }

    /** The book's details open over the player. */
    fun showDetails() = _state.update { it.withoutSheet().copy(showsDetails = true, notice = null) }

    /** Settings open over the player; as in [collapse], a notice cut short doesn't come back. */
    fun leaveForSettings() = _state.update { it.withoutSheet().copy(notice = null) }

    fun openSheet(sheet: PlayerSheet) {
        _state.update { it.copy(sheet = sheet) }
        if (sheet == PlayerSheet.Chapters || sheet == PlayerSheet.Bookmarks) loadBookmarks()
    }

    fun closeSheet() = _state.update { it.withoutSheet() }

    fun editNote(mark: AudioBookmark) = _state.update { it.copy(editing = mark) }

    fun closeNote() = _state.update { it.copy(editing = null) }

    fun playOrPause() {
        if (player.state.value?.active == true) player.pause() else player.play()
    }

    /** Jumps to a place chosen on the scrubber or in a list, with a way back. */
    fun jumpTo(at: AudioPoint) = jump { player.seekTo(at) }

    /** A place picked in a sheet: the sheet closes over the way back. */
    fun jumpFromSheet(at: AudioPoint) {
        closeSheet()
        jumpTo(at)
    }

    fun previousChapter() = jump(player::previousChapter)

    fun nextChapter() = jump(player::nextChapter)

    private fun jump(command: () -> Unit) {
        val before = player.state.value ?: return
        val from = before.copy(at = player.position() ?: before.at)
        command()
        val to = player.position() ?: return
        // Several jumps in search of a place still lead back to where the listening was.
        val origin = _state.value.returnTo ?: returnPlace(from)
        _state.update { it.copy(returnTo = origin.takeUnless { near(origin.at, to, from.tracks) }) }
        forgetting?.cancel()
        forgetting = viewModelScope.launch {
            player.state.map { it?.status == PlaybackStatus.Playing }.distinctUntilChanged()
                .transformLatest { playing ->
                    if (playing) {
                        delay(RETURN_MS)
                        emit(Unit)
                    }
                }.first()
            dismissReturn()
        }
    }

    /** Back to where the listening was before the jump. */
    fun goBack() {
        val place = _state.value.returnTo ?: return
        dismissReturn()
        player.seekTo(place.at)
    }

    fun dismissReturn() = _state.update { it.copy(returnTo = null) }

    /** Bookmarks the place that plays now. */
    fun addBookmark() {
        val at = player.position()
        val session = session()
        if (at == null || session == null) return notify(BOOKMARK_FAILED)
        viewModelScope.launch {
            // One already at this second answers as added; Undo must not take that away.
            val before = session.bookmarks()?.map { it.id }
            val change = session.addBookmark(at.track, at.positionMs)
            // Over another book opened meanwhile, Undo would look for the bookmark there.
            if (player.state.value?.bookId != session.bookId) return@launch
            when (change) {
                is AudioBookmarkChange.Added ->
                    notify("reader-bookmark-added", change.id.takeIf { before != null && it !in before })
                else -> notify(BOOKMARK_FAILED)
            }
        }
    }

    fun undoBookmark(id: String) {
        val session = session() ?: return notify(UNDO_FAILED)
        viewModelScope.launch {
            if (session.removeBookmark(id) != AudioBookmarkChange.Removed) notify(UNDO_FAILED)
            // Undo can be tapped over the list.
            if (_state.value.sheet != null) loadBookmarks()
        }
    }

    private fun session(): AudioSession? = core.audio.value?.takeIf { it.bookId == player.state.value?.bookId }

    fun loadBookmarks() {
        listing?.cancel()
        _state.update { it.copy(bookmarksFailed = false) }
        listing = viewModelScope.launch {
            val list = session()?.bookmarks()
            _state.update { it.copy(bookmarks = list ?: it.bookmarks, bookmarksFailed = list == null) }
        }
    }

    /** Saves the note being written; a blank one takes it away. The draft stays until it is saved. */
    fun setBookmarkNote(note: String) {
        val id = _state.value.editing?.id ?: return
        // A second tap would ask for the record the first one replaces.
        if (noting?.isActive == true) return
        val session = session() ?: return notify(EDIT_FAILED)
        noting = viewModelScope.launch {
            val change = session.setBookmarkNote(id, note.trim().takeIf { it.isNotEmpty() })
            if (player.state.value?.bookId != session.bookId) return@launch
            if (change == AudioBookmarkChange.Edited) {
                _state.update { if (it.editing?.id == id) it.copy(editing = null) else it }
                loadBookmarks()
            } else {
                notify(EDIT_FAILED)
            }
        }
    }

    fun removeBookmark(id: String) {
        val session = session() ?: return notify(EDIT_FAILED)
        viewModelScope.launch {
            if (session.removeBookmark(id) != AudioBookmarkChange.Removed) notify(EDIT_FAILED)
            loadBookmarks()
        }
    }

    /** Changes the speed where it comes from: this book's own, or the one of every book without one. */
    fun setSpeed(speed: Float) {
        if (player.state.value?.ownSpeed == true) {
            player.setSpeed(speed)
        } else {
            edit { it.copy(playbackSpeed = speed) }
        }
    }

    /** Gives the book the speed it plays at as its own, or takes it back to the phone's. */
    fun setOwnSpeed(own: Boolean) {
        val state = player.state.value ?: return
        if (own != state.ownSpeed) player.setSpeed(state.speed.takeIf { own })
    }

    fun setSkipSilence(on: Boolean) = edit { it.copy(skipSilence = on) }

    fun setVolumeBoost(on: Boolean) = edit { it.copy(volumeBoost = on) }

    fun setShakeExtend(on: Boolean) = edit { it.copy(sleepShakeExtend = on) }

    private fun edit(transform: (PhoneSettings) -> PhoneSettings) {
        viewModelScope.launch { settings.edit(transform) }
    }

    /** Shows the finish page and fills it in. Nothing of an earlier one stays. */
    private suspend fun showFinish(finish: AudioFinish?) {
        if (finish == null) {
            _state.update { it.copy(finish = null) }
            return
        }
        val bookId = finish.bookId
        val book = core.library.listedBook(bookId)
        val page = ReaderFinish(
            notesFollow = false,
            coverKey = book?.coverKey,
            listening = FinishedListening(player.state.value?.durationMs ?: 0),
        )
        _state.update { it.withoutSheet().copy(finish = page) }
        fun put(change: (ReaderFinish) -> ReaderFinish) =
            _state.update { it.copy(finish = it.finish?.let(change)) }
        val notes = session()?.bookmarks()?.isNotEmpty() == true
        put { it.copy(listening = it.listening?.copy(notes = notes)) }
        // The finish must be written before the statistics and the library are asked.
        player.flush()
        val read = core.stats.thisRead(bookId)?.let(::finishRead)
        put { it.copy(read = read, readLoaded = true) }
        val next = core.library.nextBook(bookId)
        put { it.copy(next = next, nextLoaded = true) }
    }

    fun dismissFinish() = player.dismissFinish()

    /** Marks the book unfinished again and returns to the player. */
    fun undoFinish() {
        viewModelScope.launch {
            notify(if (player.undoFinish()) "finish-listening-undone" else EDIT_FAILED)
        }
    }

    private fun notify(messageId: String, bookmark: String? = null) =
        _state.update { it.copy(notice = PlayerNotice(++notices, messageId, bookmark)) }

    fun noticeShown(id: Long) = _state.update { if (it.notice?.id == id) it.copy(notice = null) else it }

    private companion object {
        const val BOOKMARK_FAILED = "reader-error-bookmark-failed"
        const val UNDO_FAILED = "notes-edit-failed"
        const val EDIT_FAILED = "notes-edit-failed"

        /** Listening on for this long without a pause means that the jump was meant. */
        const val RETURN_MS = 60_000L
    }
}

private fun AudioPlayerUiState.withoutSheet() = copy(sheet = null, editing = null)

private fun returnPlace(state: PlaybackState): ReturnPlace {
    val chapter = state.chapter
    return ReturnPlace(
        at = state.at,
        chapterMs = chapter?.positionMs ?: state.at.positionMs,
        chapterIndex = chapter?.index,
        chapterTitle = safeDisplayName(chapter?.chapter?.title.orEmpty()),
    )
}

/** Too close for a way back to be worth a button; the skip buttons go as far. */
private const val NEAR_MS = 10_000L

private fun near(a: AudioPoint, b: AudioPoint, tracks: List<AudioTrack>): Boolean {
    val (from, to) = if (a.isAfter(b)) b to a else a to b
    val between = if (from.track == to.track) to.positionMs - from.positionMs else timeBetween(from, to, tracks)
    return between != null && between < NEAR_MS
}

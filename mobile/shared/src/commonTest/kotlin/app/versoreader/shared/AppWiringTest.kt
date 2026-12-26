package app.versoreader.shared

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import app.versoreader.shared.settings.SettingsStore
import app.versoreader.shared.core.BatteryReading
import app.versoreader.shared.core.BookItem
import app.versoreader.shared.core.BookStatus
import app.versoreader.shared.core.FinishUndo
import app.versoreader.shared.core.LibrarySnapshot
import app.versoreader.shared.core.LocaleInfo
import app.versoreader.shared.core.ReaderScreen
import app.versoreader.shared.core.Strings
import app.versoreader.shared.dictionaries.DictionariesViewModel
import app.versoreader.shared.library.BookActionsViewModel
import app.versoreader.shared.library.LibraryViewModel
import app.versoreader.shared.notes.NotesViewModel
import app.versoreader.shared.reader.LookupTool
import app.versoreader.shared.reader.ReaderActions
import app.versoreader.shared.reader.ReaderViewModel
import app.versoreader.shared.reader.testSelection
import app.versoreader.shared.settings.SettingIds
import app.versoreader.shared.settings.SettingsViewModel
import app.versoreader.shared.settings.StorytellerSettingsViewModel
import app.versoreader.shared.settings.SyncSettingsViewModel
import app.versoreader.shared.stats.StatsViewModel
import app.versoreader.shared.test.FakeFileSaver
import app.versoreader.shared.test.FakeLanguagePlatform
import app.versoreader.shared.test.FakePageDecoder
import app.versoreader.shared.test.FakeReaderSession
import app.versoreader.shared.test.FakeSharing
import app.versoreader.shared.test.FakeVersoCore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Headless Compose tests for [App]'s extracted helper wiring. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppWiringTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    private object ImmediateFrameClock : MonotonicFrameClock {
        private var frameNanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frameNanos += 16_000_000L
            return onFrame(frameNanos)
        }
    }

    private val strings = object : Strings {
        override val code: String = "en"
        override val name: String = "English"
        override fun t(id: String): String = id
        override fun fmt(id: String, args: Map<String, String>): String =
            "$id:${args.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }}"
        override fun count(id: String, count: Long): String = "$id:$count"
    }

    private suspend fun TestScope.runHeadless(content: @Composable () -> Unit, block: suspend () -> Unit) {
        val recomposer = Recomposer(coroutineContext + ImmediateFrameClock)
        val runner = launch(ImmediateFrameClock) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier(), recomposer)
        try {
            composition.setContent(content)
            advanceUntilIdle()
            block()
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.cancel()
        }
    }

    @Test
    fun finishNoticeWaitsAcrossNotesAndShowsUndoSnackbarOnceHomeIsShown() = runTest(dispatcher) {
        val core = FakeVersoCore()
        core.library.librarySnapshot.value = LibrarySnapshot(
            books = listOf(
                BookItem(
                    id = "book",
                    title = "Dune",
                    authors = "Frank Herbert",
                    series = "",
                    seriesIndex = "",
                    seriesNumber = "",
                    format = "EPUB",
                    coverKey = null,
                    available = true,
                    status = BookStatus.Reading,
                    progress = 9900,
                ),
            ),
            revision = 1L,
            partial = false,
            cached = false,
        )
        val snackbar = SnackbarHostState()
        val bookActionsVm = BookActionsViewModel(core)
        val libraryVm = LibraryViewModel(core, SettingsStore(core))
        val settingsVm = SettingsViewModel(core, FakeLanguagePlatform())
        val syncVm = SyncSettingsViewModel(core)
        val storytellerVm = StorytellerSettingsViewModel(core)
        val notesVm = NotesViewModel(core, FakeSharing(), FakeFileSaver())
        val statsVm = StatsViewModel(core)
        val dictionariesVm = DictionariesViewModel(core) { BatteryReading(percent = 80, charging = false) }
        val readerVm = ReaderViewModel(core, FakePageDecoder(), FakeSharing())

        var readerVisible by mutableStateOf(true)
        var tab by mutableStateOf(Tab.Notes)
        var playerVisible by mutableStateOf(true)

        try {
            runHeadless(
                content = {
                    AppNoticeEffects(
                        core = core,
                        currentStrings = strings,
                        actionSnackbar = snackbar,
                        bookActionsState = bookActionsVm.state.value,
                        bookActionsViewModel = bookActionsVm,
                        libraryState = libraryVm.state.value,
                        libraryViewModel = libraryVm,
                        settingsViewModel = settingsVm,
                        syncViewModel = syncVm,
                        storytellerViewModel = storytellerVm,
                        notesState = notesVm.state.value,
                        notesViewModel = notesVm,
                        statsState = statsVm.state.value,
                        statsViewModel = statsVm,
                        dictionariesState = dictionariesVm.state.value,
                        dictionariesViewModel = dictionariesVm,
                        readerVisible = readerVisible,
                        readerViewModel = readerVm,
                        playerVisible = playerVisible,
                        tab = tab,
                    )
                },
            ) {
                readerVm.open("book", ReaderScreen(400, 600, 160))
                advanceUntilIdle()
                val session = core.reader.value as FakeReaderSession
                val undo = FinishUndo("book", finishedAt = 200, rereadSince = 100)
                session.unseenFinish.value = undo
                readerVm.leave()
                advanceUntilIdle()

                // Reader closed onto Notes: finishNotice must stay queued until Home or Library is shown.
                readerVisible = false
                Snapshot.sendApplyNotifications()
                advanceUntilIdle()
                assertEquals(undo, readerVm.finishNotice.value)
                assertNull(snackbar.currentSnackbarData)

                // Switching from Notes to Home must wake snapshotFlow and show the undo snackbar.
                tab = Tab.Home
                Snapshot.sendApplyNotifications()
                advanceUntilIdle()
                assertNull(snackbar.currentSnackbarData, "the player lies over Home")

                playerVisible = false
                Snapshot.sendApplyNotifications()
                advanceUntilIdle()
                val shown = snackbar.currentSnackbarData
                assertNotNull(shown, "expected finish undo snackbar after switching to Home")
                assertEquals("common-undo", shown.visuals.actionLabel)

                shown.performAction()
                advanceUntilIdle()
                assertNull(readerVm.finishNotice.value)
                assertEquals(listOf(undo), core.bookActions.undoneFinishes)
            }
        } finally {
            bookActionsVm.viewModelScope.cancel()
            libraryVm.viewModelScope.cancel()
            settingsVm.viewModelScope.cancel()
            syncVm.viewModelScope.cancel()
            notesVm.viewModelScope.cancel()
            statsVm.viewModelScope.cancel()
            dictionariesVm.viewModelScope.cancel()
            readerVm.viewModelScope.cancel()
        }
    }

    @Test
    fun readerLookupTabReadsUpdatedAppLanguageAfterRuntimeLanguageChange() = runTest(dispatcher) {
        val core = FakeVersoCore().apply {
            locales = listOf(LocaleInfo("en", "English"), LocaleInfo("fr", "Français"))
        }
        val languagePlatform = FakeLanguagePlatform(phoneTags = listOf("en"))
        val settingsVm = SettingsViewModel(core, languagePlatform)
        val dictionariesVm = DictionariesViewModel(core) { BatteryReading(percent = 80, charging = false) }
        val notesVm = NotesViewModel(core, FakeSharing(), FakeFileSaver())
        val readerVm = ReaderViewModel(core, FakePageDecoder(), FakeSharing())

        var actions: ReaderActions? = null

        try {
            runHeadless(
                content = {
                    actions = rememberReaderActions(
                        readerViewModel = readerVm,
                        dictionariesViewModel = dictionariesVm,
                        settingsViewModel = settingsVm,
                        notesViewModel = notesVm,
                        rotates = false,
                        onListen = {},
                        onListenOnly = {},
                    )
                },
            ) {
                assertEquals("en", settingsVm.language.value.effective)
                val captured = requireNotNull(actions)

                // Change the app language after rememberReaderActions has already been created.
                settingsVm.onChoice(SettingIds.AppLanguage, "fr")
                advanceUntilIdle()
                assertEquals("fr", settingsVm.language.value.effective)

                readerVm.open("book", ReaderScreen(400, 600, 160))
                advanceUntilIdle()
                val session = core.reader.value as FakeReaderSession
                session.showSelection(testSelection("bonjour"))
                advanceUntilIdle()
                readerVm.lookupSelection()
                advanceUntilIdle()

                captured.lookup.onTab(LookupTool.Translate)
                advanceUntilIdle()

                assertEquals("fr", core.online.translations.single().target)
            }
        } finally {
            settingsVm.viewModelScope.cancel()
            dictionariesVm.viewModelScope.cancel()
            notesVm.viewModelScope.cancel()
            readerVm.viewModelScope.cancel()
        }
    }
}

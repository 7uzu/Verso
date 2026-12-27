package app.versoreader.shared

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.versoreader.shared.core.AppLanguageState
import app.versoreader.shared.core.AppearanceMode
import app.versoreader.shared.core.AppearancePalette
import app.versoreader.shared.core.AudioKind
import app.versoreader.shared.core.AudioPlayer
import app.versoreader.shared.core.AudioPoint
import app.versoreader.shared.core.BatteryMonitor
import app.versoreader.shared.core.BookAction
import app.versoreader.shared.core.BookFont
import app.versoreader.shared.core.BookItem
import app.versoreader.shared.core.CollectionPreviews
import app.versoreader.shared.core.TranslationProvider
import app.versoreader.shared.core.EnglishLanguagePlatform
import app.versoreader.shared.core.FileSaver
import app.versoreader.shared.core.LanguagePlatform
import app.versoreader.shared.core.LibraryBrowse
import app.versoreader.shared.core.LibraryGroup
import app.versoreader.shared.core.NoteEntry
import app.versoreader.shared.core.NotesBook
import app.versoreader.shared.core.NotesJump
import app.versoreader.shared.core.NotesScope
import app.versoreader.shared.core.PhoneSettings
import app.versoreader.shared.core.notesJump
import app.versoreader.shared.core.Rotation
import app.versoreader.shared.core.Sharing
import app.versoreader.shared.core.SleepTimer
import app.versoreader.shared.core.Strings
import app.versoreader.shared.core.TextSettingsLimits
import app.versoreader.shared.core.VersoCore
import app.versoreader.shared.design.AlertDialog
import app.versoreader.shared.design.InterfaceMode
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Palette
import app.versoreader.shared.design.PressIndication
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.TextButton
import app.versoreader.shared.design.reducedMotion
import app.versoreader.shared.design.rippleConfiguration
import app.versoreader.shared.design.toAppearancePalette
import app.versoreader.shared.design.toPalette
import app.versoreader.shared.design.VersoNoticeHost
import app.versoreader.shared.design.VersoTheme
import app.versoreader.shared.design.showUndo
import app.versoreader.shared.dictionaries.DefinitionOptions
import app.versoreader.shared.dictionaries.DictionariesActions
import app.versoreader.shared.dictionaries.DictionariesScreen
import app.versoreader.shared.dictionaries.DictionariesUiState
import app.versoreader.shared.dictionaries.DictionariesViewModel
import app.versoreader.shared.dictionaries.DictionaryGroupScreen
import app.versoreader.shared.dictionaries.TranslationOptions
import app.versoreader.shared.dictionaries.manageErrorSpec
import app.versoreader.shared.discovery.DiscoveryNotice
import app.versoreader.shared.discovery.DiscoveryUiState
import app.versoreader.shared.discovery.DiscoveryViewModel
import app.versoreader.shared.design.VersoConfirmation
import app.versoreader.shared.core.FirstLaunchStep
import app.versoreader.shared.firstlaunch.FirstLaunchChoices
import app.versoreader.shared.firstlaunch.FirstLaunchPage
import app.versoreader.shared.firstlaunch.FirstLaunchScreen
import app.versoreader.shared.firstlaunch.FirstLaunchViewModel
import app.versoreader.shared.home.HomeScreen
import app.versoreader.shared.home.HomeSearchScreen
import app.versoreader.shared.home.HomeUiState
import app.versoreader.shared.home.HomeViewModel
import app.versoreader.shared.i18n.DisplayStrings
import app.versoreader.shared.i18n.LocalStrings
import app.versoreader.shared.i18n.isolateBidi
import app.versoreader.shared.i18n.safeDisplayName
import app.versoreader.shared.i18n.tr
import app.versoreader.shared.imports.FolderPick
import app.versoreader.shared.imports.ImportDialogs
import app.versoreader.shared.imports.ImportStatus
import app.versoreader.shared.imports.ImportUiState
import app.versoreader.shared.imports.ImportViewModel
import app.versoreader.shared.imports.Importer
import app.versoreader.shared.library.BookActionsSheets
import app.versoreader.shared.library.BookActionsUiState
import app.versoreader.shared.library.BookActionsViewModel
import app.versoreader.shared.library.BookDetailsScreen
import app.versoreader.shared.library.CompanionActions
import app.versoreader.shared.library.CompanionViewModel
import app.versoreader.shared.library.LibraryScreen
import app.versoreader.shared.library.LibrarySegment
import app.versoreader.shared.library.LibraryTileActions
import app.versoreader.shared.library.LibraryUiState
import app.versoreader.shared.library.LibraryViewModel
import app.versoreader.shared.library.LocalBookPresses
import app.versoreader.shared.library.LocalNewerPlaces
import app.versoreader.shared.library.UndoKind
import app.versoreader.shared.library.isLinkedFolderPath
import app.versoreader.shared.library.newerPlaces
import app.versoreader.shared.notes.NotesActions
import app.versoreader.shared.notes.NotesScreen
import app.versoreader.shared.notes.NotesUiState
import app.versoreader.shared.notes.NotesViewModel
import app.versoreader.shared.notes.ScopedNotesScreen
import app.versoreader.shared.notes.plainText
import app.versoreader.shared.playback.AudioPlayerActions
import app.versoreader.shared.playback.AudioPlayerScreen
import app.versoreader.shared.playback.AudioPlayerViewModel
import app.versoreader.shared.playback.MiniPlayer
import app.versoreader.shared.playback.PlayerOptions
import app.versoreader.shared.playback.PlayerSheetActions
import app.versoreader.shared.playback.listedBook
import app.versoreader.shared.reader.FooterTarget
import app.versoreader.shared.reader.LinkOpener
import app.versoreader.shared.reader.LookupActions
import app.versoreader.shared.reader.ReadaloudActions
import app.versoreader.shared.reader.TranslationActions
import app.versoreader.shared.reader.WikipediaActions
import app.versoreader.shared.reader.PageDecoder
import app.versoreader.shared.reader.ReaderActions
import app.versoreader.shared.reader.ReaderDisplay
import app.versoreader.shared.reader.ReaderFinishActions
import app.versoreader.shared.reader.ReaderFinishHost
import app.versoreader.shared.reader.ReaderScreen
import app.versoreader.shared.reader.ReaderUiState
import app.versoreader.shared.reader.ReaderViewModel
import app.versoreader.shared.reader.ReaderViewport
import app.versoreader.shared.reader.isLight
import app.versoreader.shared.reader.paper
import app.versoreader.shared.reader.readerFailureSpec
import app.versoreader.shared.reader.volumeButtonsTurn
import app.versoreader.shared.settings.SettingIds
import app.versoreader.shared.settings.SettingsActions
import app.versoreader.shared.settings.SettingsPage
import app.versoreader.shared.settings.SettingsScreen
import app.versoreader.shared.settings.SettingsSearchScreen
import app.versoreader.shared.settings.SettingsTarget
import app.versoreader.shared.settings.SettingsUiState
import app.versoreader.shared.settings.SettingsViewModel
import app.versoreader.shared.settings.StorytellerPageData
import app.versoreader.shared.settings.StorytellerSettingsViewModel
import app.versoreader.shared.settings.SyncPageData
import app.versoreader.shared.settings.SyncSettingsViewModel
import app.versoreader.shared.settings.TextPreviewData
import app.versoreader.shared.settings.TypefacePage
import app.versoreader.shared.settings.readingDirectionFromSettingValue
import app.versoreader.shared.settings.resolve
import app.versoreader.shared.settings.PageLayoutPreviewData
import app.versoreader.shared.stats.BookStatisticsScreen
import app.versoreader.shared.stats.StatsActions
import app.versoreader.shared.stats.StatsScreen
import app.versoreader.shared.stats.StatsSheets
import app.versoreader.shared.stats.StatsUiState
import app.versoreader.shared.stats.StatsViewModel
import app.versoreader.shared.storyteller.StorytellerBrowserActions
import app.versoreader.shared.storyteller.StorytellerBrowserScreen
import app.versoreader.shared.storyteller.StorytellerBrowserViewModel
import coil3.ImageLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Whether movement is off: by the Animations setting, the phone or the debug mode. */
val LocalReducedMotion = staticCompositionLocalOf { false }

/** The app's root screen: strings, error state and the navigation shell. */
@Composable
fun App(
    core: VersoCore,
    importer: Importer,
    sharing: Sharing,
    fileSaver: FileSaver,
    imageLoader: ImageLoader,
    pageDecoder: PageDecoder,
    linkOpener: LinkOpener,
    readerDisplay: ReaderDisplay,
    battery: BatteryMonitor,
    audioPlayer: AudioPlayer,
    sleepTimer: SleepTimer,
    mode: InterfaceMode? = null,
    /** The phone's own choice; [onReducedMotion] hears what it comes to with the Animations setting. */
    reducedMotion: Boolean = false,
    onReducedMotion: (Boolean) -> Unit = {},
    languagePlatform: LanguagePlatform = EnglishLanguagePlatform,
    appVersion: String = "",
    /** A layout direction to use instead of the app language's. */
    rightToLeft: Boolean? = null,
    onReady: () -> Unit = {},
) {
    val strings = core.strings.collectAsState().value
    val openError = core.openError.collectAsState().value
    val viewport = readerDisplay.viewport()
    val rotates = readerDisplay.rotates()
    val coreKey = core.hashCode()
    val settingsViewModel: SettingsViewModel = viewModel(
        key = "settings:$coreKey",
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(core, languagePlatform)
            }
        },
    )
    val phoneSettings by settingsViewModel.settings.collectAsState()
    val language by settingsViewModel.language.collectAsState()
    val syncOffers by core.sync.offers.collectAsState()
    val autoMove = phoneSettings?.syncAuto == true
    val newerPlaces = remember(syncOffers, autoMove) { newerPlaces(syncOffers, autoMove) }
    val currentStrings = strings
    // Draw nothing until settings and language are ready, so the first frame already
    // has the saved palette, mode and strings instead of flashing defaults.
    // Settings that can't be read still leave a usable app with the default look.
    if (currentStrings == null || (openError == null && !language.ready)) return
    SideEffect(onReady)
    val stillness = reducedMotion(phoneSettings?.animations, phone = reducedMotion)
    SideEffect { onReducedMotion(stillness) }
    val palette = (phoneSettings?.appPalette ?: AppearancePalette.Modern).toPalette()
    val resolvedMode = mode ?: when (phoneSettings?.appMode ?: AppearanceMode.System) {
        AppearanceMode.System -> InterfaceMode.System
        AppearanceMode.Light -> InterfaceMode.Light
        AppearanceMode.Dark -> InterfaceMode.Dark
        AppearanceMode.Black -> InterfaceMode.Black
    }
    val dark = when (resolvedMode) {
        InterfaceMode.System -> isSystemInDarkTheme()
        InterfaceMode.Light -> false
        InterfaceMode.Dark, InterfaceMode.Black -> true
    }
    val direction = if (rightToLeft ?: isRtlLanguage(currentStrings.code)) LayoutDirection.Rtl else LayoutDirection.Ltr
    VersoTheme(palette = palette, mode = resolvedMode) {
        Surface(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalStrings provides currentStrings,
                LocalReducedMotion provides stillness,
                LocalRippleConfiguration provides rippleConfiguration(stillness),
                LocalIndication provides PressIndication,
                LocalNewerPlaces provides newerPlaces,
                LocalBookPresses provides core.library,
                LocalLayoutDirection provides direction,
            ) {
                if (openError != null) {
                    readerDisplay.systemBarAppearance(lightBackground = !dark)
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(text = tr("open-failed"))
                    }
                } else {
                    AppContent(
                        core = core,
                        coreKey = coreKey,
                        importer = importer,
                        sharing = sharing,
                        fileSaver = fileSaver,
                        imageLoader = imageLoader,
                        pageDecoder = pageDecoder,
                        linkOpener = linkOpener,
                        readerDisplay = readerDisplay,
                        battery = battery,
                        audioPlayer = audioPlayer,
                        sleepTimer = sleepTimer,
                        settingsViewModel = settingsViewModel,
                        currentStrings = currentStrings,
                        viewport = viewport,
                        rotates = rotates,
                        language = language,
                        palette = palette,
                        dark = dark,
                        appVersion = appVersion,
                    )
                }
            }
        }
    }
}

// Split out of App() (along with the action/notice/settings/overlay helpers below) so no
// minified DEX method approaches R8's 256-register limit (AGP 9.5.3 / R8 truncates registers
// above v255 in and-int/lit8 and causes a VerifyError at startup).
@Composable
private fun AppContent(
    core: VersoCore,
    coreKey: Int,
    importer: Importer,
    sharing: Sharing,
    fileSaver: FileSaver,
    imageLoader: ImageLoader,
    pageDecoder: PageDecoder,
    linkOpener: LinkOpener,
    readerDisplay: ReaderDisplay,
    battery: BatteryMonitor,
    audioPlayer: AudioPlayer,
    sleepTimer: SleepTimer,
    settingsViewModel: SettingsViewModel,
    currentStrings: Strings,
    viewport: ReaderViewport,
    rotates: Boolean,
    language: AppLanguageState,
    palette: Palette,
    dark: Boolean,
    appVersion: String,
) {
    // To the end of this composable, which reads the view models' states.
    beginTrace("verso.app")
    val homeViewModel: HomeViewModel = viewModel(
        key = "home:$coreKey",
        factory = viewModelFactory { initializer { HomeViewModel(core, audioPlayer.saves, settingsViewModel.store.goalCounting) } },
    )
    val libraryViewModel: LibraryViewModel = viewModel(
        key = "library:$coreKey",
        factory = viewModelFactory { initializer { LibraryViewModel(core, settingsViewModel.store) } },
    )
    val bookActionsViewModel: BookActionsViewModel = viewModel(
        key = "book-actions:$coreKey",
        factory = viewModelFactory {
            initializer {
                BookActionsViewModel(
                    core = core,
                    onActionDone = libraryViewModel::onActionDone,
                    onLinkedFilesChanged = libraryViewModel::onLinkedFileChange,
                )
            }
        },
    )
    val companionViewModel: CompanionViewModel = viewModel(
        key = "companions:$coreKey",
        factory = viewModelFactory { initializer { CompanionViewModel(core) } },
    )
    val importViewModel: ImportViewModel = viewModel(
        key = "import:$coreKey",
        factory = viewModelFactory { initializer { ImportViewModel(core, importer) } },
    )
    val discoveryViewModel: DiscoveryViewModel = viewModel(
        key = "discovery:$coreKey",
        factory = viewModelFactory {
            initializer { DiscoveryViewModel(core, importer, libraryViewModel::onFolderUnlinked) }
        },
    )
    val firstLaunchViewModel: FirstLaunchViewModel = viewModel(
        key = "first-launch:$coreKey",
        factory = viewModelFactory {
            initializer {
                FirstLaunchViewModel(core, importer, settingsViewModel.store)
            }
        },
    )
    val readerViewModel: ReaderViewModel = viewModel(
        key = "reader:$coreKey",
        factory = viewModelFactory {
            initializer {
                ReaderViewModel(
                    core, pageDecoder, sharing, linkOpener, audioPlayer = audioPlayer,
                    settingsStore = settingsViewModel.store,
                )
            }
        },
    )
    // The Text page's preview lays the open passage out through the
    // live reader session, unsaved; it ends when the page does.
    SideEffect {
        settingsViewModel.setPreviewHooks(
            preview = { typography -> readerViewModel.previewTypography(typography) },
            end = readerViewModel::endPreview,
        )
    }
    // An unsaved text preview must not outlive the app being in
    // front: the reader would come back still previewing.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { readerViewModel.readaloud.foreground(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        readerViewModel.readaloud.foreground(false)
        settingsViewModel.endTextPreview()
        // Before the app's own flush, which saves what was shown until then.
        readerViewModel.leavePlace()
    }
    val dictionariesViewModel: DictionariesViewModel = viewModel(
        key = "dictionaries:$coreKey",
        factory = viewModelFactory {
            initializer { DictionariesViewModel(core, settingsViewModel.store, battery) }
        },
    )
    val statsViewModel: StatsViewModel = viewModel(
        key = "stats:$coreKey",
        factory = viewModelFactory { initializer { StatsViewModel(core, audioPlayer.saves, settingsViewModel.store) } },
    )
    // The day may have changed while the app was away.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { statsViewModel.returned() }
    val syncViewModel: SyncSettingsViewModel = viewModel(
        key = "sync:$coreKey",
        factory = viewModelFactory { initializer { SyncSettingsViewModel(core) } },
    )
    val storytellerViewModel: StorytellerSettingsViewModel = viewModel(
        key = "storyteller:$coreKey",
        factory = viewModelFactory { initializer { StorytellerSettingsViewModel(core) } },
    )
    val storytellerBrowserViewModel: StorytellerBrowserViewModel = viewModel(
        key = "storyteller-browser:$coreKey",
        factory = viewModelFactory { initializer { StorytellerBrowserViewModel(core) } },
    )
    val notesViewModel: NotesViewModel = viewModel(
        key = "notes:$coreKey",
        factory = viewModelFactory { initializer { NotesViewModel(core, sharing, fileSaver) } },
    )
    val homeState by homeViewModel.state.collectAsState()
    val statsState by statsViewModel.state.collectAsState()
    val playerViewModel: AudioPlayerViewModel = viewModel(
        key = "player:$coreKey",
        factory = viewModelFactory { initializer { AudioPlayerViewModel(core, audioPlayer, settingsViewModel.store) } },
    )
    val playerState by playerViewModel.state.collectAsState()
    // For places that know a book only by its id: an audiobook has no pages to open.
    val openBookId: (String, Boolean) -> Unit = remember(readerViewModel, playerViewModel, viewport, dark) {
        { id, again ->
            if (core.library.listedBook(id)?.audio?.kind != AudioKind.Audiobook) {
                readerViewModel.open(id, viewport.screen, dark, reread = again)
            } else if (again) {
                playerViewModel.play(id, AudioPoint(0, 0))
            } else {
                playerViewModel.open(id)
            }
        }
    }
    // The statistics sheets and notices are hosted at the App, so the goal
    // editor opens from Settings as well as from the stats screen itself.
    val statsActions = rememberStatsActions(statsViewModel) { id -> openBookId(id, true) }
    val notesState by notesViewModel.state.collectAsState()
    val dictionariesState by dictionariesViewModel.state.collectAsState()
    val libraryState by libraryViewModel.state.collectAsState()
    val bookActionsState by bookActionsViewModel.state.collectAsState()
    val actionSnackbar = remember { SnackbarHostState() }
    val importState by importViewModel.state.collectAsState()
    val discoveryState by discoveryViewModel.state.collectAsState()
    val firstLaunchState by firstLaunchViewModel.state.collectAsState()
    val readerState by readerViewModel.state.collectAsState()
    val annotationState by readerViewModel.annotations.collectAsState()
    val wikipediaState by readerViewModel.wikipedia.collectAsState()
    val translationState by readerViewModel.translation.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    val syncState by syncViewModel.state.collectAsState()
    val storytellerState by storytellerViewModel.state.collectAsState()
    val storytellerSignInToken by storytellerViewModel.signInSuccessToken.collectAsState()
    val storytellerBrowserState by storytellerBrowserViewModel.state.collectAsState()
    val phoneSettings by settingsViewModel.settings.collectAsState()
    val availableFonts by settingsViewModel.fonts.collectAsState()
    val textLimits by settingsViewModel.limits.collectAsState()
    val readerLimits by readerViewModel.limits.collectAsState()
    val readaloudState = readerViewModel.readaloud.state.collectAsState()
    val readaloud = remember(readaloudState) { { readaloudState.value } }
    val narrated by remember(readaloudState) { derivedStateOf { readaloudState.value != null } }
    val switchToAudiobook: (String) -> Unit = remember(readerViewModel, playerViewModel) {
        { audiobook ->
            // Closed rather than left under the player: opened again, the ebook offers what was heard.
            readerViewModel.leave()
            playerViewModel.switchTo(audiobook)
        }
    }
    val readerActions = rememberReaderActions(
        readerViewModel = readerViewModel,
        dictionariesViewModel = dictionariesViewModel,
        settingsViewModel = settingsViewModel,
        notesViewModel = notesViewModel,
        rotates = rotates,
        onListen = switchToAudiobook,
        // The reader closes once the player is on top.
        onListenOnly = playerViewModel::show,
    )
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val playBookmark: (String, AudioPoint) -> Unit = remember(playerViewModel) {
        { bookId, at -> playerViewModel.play(bookId, at) }
    }
    val openBook: (BookItem) -> Unit = { book ->
        if (book.audio?.kind == AudioKind.Audiobook) {
            playerViewModel.open(book.id)
        } else {
            // Another app may hand over an ebook while the player shows.
            playerViewModel.collapse()
            readerViewModel.open(book.id, viewport.screen, dark)
        }
    }
    var miniPlayerHeight by remember { mutableStateOf(0.dp) }
    val pages = rememberSaveableStateHolder()
    val selectTab: (Tab) -> Unit = { next ->
        if (next != tab) {
            if (next != Tab.Library) libraryViewModel.dismissDrill()
            if (next != Tab.Home) homeViewModel.closeSearch()
        }
        tab = next
    }
    AppNoticeEffects(
        core = core,
        currentStrings = currentStrings,
        actionSnackbar = actionSnackbar,
        bookActionsState = bookActionsState,
        bookActionsViewModel = bookActionsViewModel,
        libraryState = libraryState,
        libraryViewModel = libraryViewModel,
        settingsViewModel = settingsViewModel,
        syncViewModel = syncViewModel,
        storytellerViewModel = storytellerViewModel,
        notesState = notesState,
        notesViewModel = notesViewModel,
        statsState = statsState,
        statsViewModel = statsViewModel,
        dictionariesState = dictionariesState,
        dictionariesViewModel = dictionariesViewModel,
        readerVisible = readerState.visible,
                playerVisible = playerState.visible,
        readerViewModel = readerViewModel,
        tab = tab,
    )
    // Here, so that a failure is told also when Details was left before the answer.
    LaunchedEffect(companionViewModel, currentStrings) {
        companionViewModel.state.map { it.failure }.distinctUntilChanged().filterNotNull().collect { message ->
            actionSnackbar.currentSnackbarData?.dismiss()
            actionSnackbar.showSnackbar(currentStrings.t(message), duration = SnackbarDuration.Short)
            companionViewModel.failureShown()
        }
    }
    LaunchedEffect(settingsState.page) {
        if (settingsState.page != SettingsPage.Storyteller) {
            storytellerViewModel.clearReauth()
        }
    }
    LaunchedEffect(storytellerSignInToken) {
        if (storytellerSignInToken > 0L) {
            storytellerBrowserViewModel.onReauthenticated()
        }
    }
    LaunchedEffect(importer) {
        importer.lateFolders.collect { pick ->
            when (pick) {
                is FolderPick.Linked -> {
                    discoveryViewModel.onFolderPicked(pick)
                    firstLaunchViewModel.folderLinked()
                }
                is FolderPick.Temporary -> {
                    if (firstLaunchViewModel.state.value.show == true) {
                        firstLaunchViewModel.folderTemporary(pick.name)
                    } else {
                        discoveryViewModel.onFolderPicked(pick)
                    }
                }
            }
        }
    }
    LaunchedEffect(homeState.search.active) {
        if (!homeState.search.active) pages.removeState(Destination.HomeSearch.name)
    }
    val detailsBook = libraryState.detailsBook
    val target = navTarget(
        destination(
            tab, libraryState.path.isNotEmpty(), libraryState.searchActive,
            statsState.visible, detailsBook != null, readerState.visible, dictionariesState.visible,
            settingsState.page,
            homeSearch = tab == Tab.Home && homeState.search.active,
            notesBook = notesState.scoped != null,
            notesBookOnTop = notesState.scoped?.onTop == true,
            dictionariesGroup = dictionariesState.editingGroupId,
            bookStats = statsState.bookPage != null,
            player = playerState.visible,
            playerDetails = playerState.visible && playerState.showsDetails && detailsBook != null,
            storytellerBrowser = storytellerBrowserState.visible,
        ),
        settingsState.page,
        settingsState.depth,
        libraryState.path.size,
        dictionariesState.editingGroupId,
    )
    val importing = importState.progress != null || importState.summary != null ||
        importState.notice != null || importState.reconnect != null
    val modal = importing || readerState.failure != null || bookActionsState.sheet != null
    val firstLaunchShow = firstLaunchState.show
    val covered = modal || firstLaunchShow != false || target.destination == Destination.Dictionaries ||
        target.destination == Destination.DictionaryGroup ||
        target.destination.isSettings ||
        (target.destination == Destination.NotesBook && readerState.visible) ||
        playerState.visible
    SideEffect { readerViewModel.setAppScreenCovered(covered) }
    SideEffect { readerViewModel.setAppDark(dark) }
    readerDisplay.systemBarAppearance(
        when {
            firstLaunchShow == true && !importing &&
                firstLaunchState.step == FirstLaunchStep.Welcome -> true
            target.destination == Destination.Reader ->
                if (readerState.finish != null) !dark else readerState.paper.isLight
            else -> !dark
        },
    )
    readerDisplay.immersive(
        target.destination == Destination.Reader && !covered && !readerState.barsVisible,
    )
    readerDisplay.readingEffects(
        active = target.destination == Destination.Reader && !covered,
        rotation = phoneSettings?.rotation ?: Rotation.FollowPhone,
        keepScreenOn = phoneSettings?.keepScreenOn ?: true,
        volumeButtons = phoneSettings?.volumeButtons == true &&
            volumeButtonsTurn(readerState, annotationState, narrated),
        onTurn = { forward -> readerViewModel.turn(forward) },
    )
    val notesActions = rememberNotesActions(
        notesViewModel = notesViewModel,
        libraryViewModel = libraryViewModel,
        homeViewModel = homeViewModel,
        readerViewModel = readerViewModel,
        sharing = sharing,
        viewport = viewport,
        dark = dark,
        selectTab = selectTab,
        playBookmark = playBookmark,
    )
    var linkFailed by remember { mutableStateOf(false) }
    val settingsScrollKeys = rememberSaveable(
        saver = listSaver<MutableSet<String>, String>({ it.toList() }, { it.toMutableSet() }),
    ) { mutableSetOf() }
    LaunchedEffect(settingsState.path) {
        val keys = settingsState.path.mapIndexed { index, page ->
            settingsScrollKey(page, index + 1)
        }.toSet()
        (settingsScrollKeys - keys).forEach(pages::removeState)
        settingsScrollKeys.clear()
        settingsScrollKeys += keys
    }

    // These pages list the unreadable books, so opening them any way counts as opening the line.
    LaunchedEffect(settingsState.page, discoveryState.importStatus) {
        if (settingsState.page == SettingsPage.FilesAndDiscovery ||
            settingsState.page == SettingsPage.SkippedFiles
        ) {
            discoveryViewModel.dismissUnreadable()
        }
    }

    // Read the live request at save time, including a Back before recomposition.
    val restore = rememberSaveable(saver = Saver<ReaderRestore, String>(
        save = { readerViewModel.requestedBookId },
        restore = { ReaderRestore(it) },
    )) { ReaderRestore(null) }
    LaunchedEffect(Unit) {
        if (importState.openBook == null) readerViewModel.restore(restore.bookId, viewport.screen, dark)
    }
    val restorePlayer = rememberSaveable(saver = Saver<PlayerRestore, String>(
        save = { playerViewModel.shownBookId },
        restore = { PlayerRestore(it) },
    )) { PlayerRestore(null) }
    LaunchedEffect(Unit) {
        if (importState.openBook == null) playerViewModel.restore(restorePlayer.bookId)
    }
    LaunchedEffect(readerState.visible, viewport.screen) {
        if (readerState.visible) readerViewModel.resize(viewport.screen)
    }
    // A readaloud can be open in both, but its reader holds the annotations,
    // so a bookmark made in the player over it would fail.
    val playerOnTop = target.destination == Destination.Player
    LaunchedEffect(playerOnTop, audioPlayer) {
        if (!playerOnTop) return@LaunchedEffect
        audioPlayer.state.map { it?.bookId }.distinctUntilChanged().collect { id ->
            if (id != null && id == readerViewModel.openBookId) readerViewModel.leave()
        }
    }
    // The reader's saved entries changed: a save, a removal or a
    // resolution finishing, so the pages it can name changed too.
    LaunchedEffect(annotationState.annotations) {
        notesViewModel.onReaderAnnotations()
    }
    LaunchedEffect(firstLaunchShow, importState.broughtBook) {
        if (firstLaunchShow == true && importState.broughtBook) firstLaunchViewModel.bookImported()
    }
    LaunchedEffect(importState.openBook?.id) {
        val book = importState.openBook ?: return@LaunchedEffect
        // A quick import can be over before first launch knows it shows.
        firstLaunchViewModel.bookImported()
        tab = tab.returnTab(importState.externalEntry)
        if (importState.externalEntry) {
            dictionariesViewModel.close()
            statsViewModel.close()
            storytellerBrowserViewModel.close()
            settingsViewModel.close()
            libraryViewModel.closeDetails()
            // One book's Notes would lie over the reader.
            notesViewModel.closeScoped()
        }
        openBook(book)
        importViewModel.openBookHandled()
    }
    when {
        firstLaunchShow == true && !importing &&
            firstLaunchState.step != FirstLaunchStep.Welcome -> {
            val books by core.library.librarySnapshot.collectAsState()
            LaunchedEffect(Unit) { settingsViewModel.store.refreshFonts() }
            FirstLaunchPage(
                step = firstLaunchState.step,
                settings = phoneSettings,
                appDark = dark,
                fonts = availableFonts,
                limits = textLimits,
                booksFound = books?.books?.size,
                choices = FirstLaunchChoices(
                    onMode = settingsViewModel::setAppMode,
                    onTheme = { theme ->
                        if (dark) settingsViewModel.setThemeDark(theme)
                        else settingsViewModel.setTheme(theme)
                    },
                    onFont = settingsViewModel::setFont,
                    onFontSizeStep = settingsViewModel::stepFontSize,
                    onVolumeButtons = settingsViewModel::setVolumeButtons,
                    onAnimations = settingsViewModel::setAnimations,
                ),
                onBack = firstLaunchViewModel::back,
                onNext = firstLaunchViewModel::next,
                onSkip = firstLaunchViewModel::skip,
            )
        }
        firstLaunchShow == true && !importing -> {
            FirstLaunchScreen(
                palette = palette,
                temporaryFolder = firstLaunchState.temporaryFolder,
                onChooseFolder = {
                    firstLaunchViewModel.chooseFolder(onLinked = { tab = Tab.Library })
                },
                onOpenBook = {
                    importViewModel.importFromPicker(
                        onPicked = { firstLaunchViewModel.booksPicked() },
                    )
                },
                onSkip = firstLaunchViewModel::skip,
                onDismissTemporary = firstLaunchViewModel::dismissTemporary,
            )
        }
        firstLaunchShow != null -> {
            NavigationSurface(target, modal, onBack = {
                when (target.destination) {
                    Destination.Dictionaries -> dictionariesViewModel.close()
                    Destination.DictionaryGroup -> dictionariesViewModel.closeGroupEditor()
                    Destination.Settings -> settingsViewModel.back()
                    Destination.Reader -> readerViewModel.onSystemBack()
                    Destination.Player ->
                        if (playerState.finish != null) playerViewModel.dismissFinish() else playerViewModel.collapse()
                    Destination.Details -> {
                        if (libraryViewModel.closeDetails()) tab = Tab.Home
                    }
                    Destination.Stats -> statsViewModel.back()
                    Destination.BookStats -> statsViewModel.back()
                    Destination.StorytellerBrowser -> storytellerBrowserViewModel.close()
                    Destination.NotesBook -> notesViewModel.closeScoped()
                    Destination.Search -> {
                        if (libraryState.selectionActive) libraryViewModel.cancelSelection()
                        else libraryViewModel.closeSearch()
                    }
                    Destination.HomeSearch -> homeViewModel.closeSearch()
                    Destination.Group -> {
                        if (libraryState.selectionActive) libraryViewModel.cancelSelection()
                        else libraryViewModel.closeGroup()
                    }
                    Destination.Library -> {
                        if (libraryState.selectionActive) libraryViewModel.cancelSelection()
                        else if (!libraryViewModel.leaveLibrary()) selectTab(Tab.Home)
                    }
                    else -> selectTab(Tab.Home)
                }
            }) { pageMotion ->
                val dictionariesActions = remember(dictionariesViewModel, settingsViewModel) {
                    DictionariesActions(
                        onBack = dictionariesViewModel::close,
                        onRefresh = dictionariesViewModel::refresh,
                        onInstall = dictionariesViewModel::install,
                        onCancel = dictionariesViewModel::cancel,
                        onAskRemove = dictionariesViewModel::askRemove,
                        onConfirmRemove = dictionariesViewModel::confirmRemove,
                        onDismissRemove = dictionariesViewModel::dismissRemove,
                        onUndoRemove = dictionariesViewModel::undoRemove,
                        onUndoDismissed = dictionariesViewModel::undoDismissed,
                        onSetEnabled = dictionariesViewModel::setEnabled,
                        onMove = dictionariesViewModel::moveDictionary,
                        onSearchDownloads = dictionariesViewModel::searchDownloads,
                        onClearDownloadLanguage = dictionariesViewModel::clearDownloadLanguage,
                        onChooseBookSet = dictionariesViewModel::chooseBookSet,
                        onOpenGroup = dictionariesViewModel::openGroupEditor,
                        onCloseGroup = dictionariesViewModel::closeGroupEditor,
                        onCreateGroup = dictionariesViewModel::createGroup,
                        onRenameGroup = dictionariesViewModel::renameGroup,
                        onDeleteGroup = dictionariesViewModel::deleteGroup,
                        onSetGroupEnabled = dictionariesViewModel::setGroupEnabled,
                        onSetGroupLanguage = dictionariesViewModel::setGroupLanguage,
                        onMoveGroup = dictionariesViewModel::moveGroupDictionary,
                        onResetGroupOrder = dictionariesViewModel::resetGroupOrder,
                        onLargeDefinitions = settingsViewModel::setLargeDefinitions,
                        onTranslateLanguage = settingsViewModel::setTranslateLanguage,
                        onTranslateProvider = settingsViewModel::setTranslateProvider,
                        onAddKey = dictionariesViewModel::addKey,
                        onSaveKey = dictionariesViewModel::saveKey,
                        onCloseKeySheet = dictionariesViewModel::closeKeySheet,
                        onAskRemoveKey = dictionariesViewModel::askRemoveKey,
                        onConfirmRemoveKey = dictionariesViewModel::confirmRemoveKey,
                        onDismissRemoveKey = dictionariesViewModel::dismissRemoveKey,
                        onKeyRemoveFailedShown = dictionariesViewModel::keyRemoveFailedShown,
                    )
                }
                when (target.destination) {
                    Destination.NotesBook -> {
                        val scoped = notesState.scoped
                        if (scoped != null) {
                            ScopedNotesScreen(
                                scoped = scoped,
                                export = notesState.export,
                                imageLoader = imageLoader,
                                actions = notesActions,
                                savedPosition = notesViewModel::savedPosition,
                                onPositionChange = notesViewModel::rememberPosition,
                                // No tab bar here, so the player keeps clear of the navigation bar itself.
                                bottomBar = {
                                    MiniPlayer(
                                        player = audioPlayer,
                                        library = core.library,
                                        skipBackSecs = phoneSettings?.skipBackSecs ?: 10,
                                        imageLoader = imageLoader,
                                        onOpen = playerViewModel::show,
                                        onHeight = { miniPlayerHeight = it },
                                        modifier = Modifier.navigationBarsPadding(),
                                    )
                                },
                            )
                        }
                    }
                    Destination.Stats -> {
                        DisplayStrings { StatsScreen(state = statsState, actions = statsActions) }
                    }
                    Destination.BookStats -> {
                        DisplayStrings { BookStatisticsScreen(state = statsState, actions = statsActions) }
                    }
                    Destination.StorytellerBrowser -> {
                        val browserActions = remember(
                            storytellerBrowserViewModel,
                            storytellerViewModel,
                            settingsViewModel,
                            openBook,
                        ) {
                            StorytellerBrowserActions(
                                onBack = storytellerBrowserViewModel::close,
                                onRefresh = storytellerBrowserViewModel::refresh,
                                onOpenSettings = {
                                    storytellerViewModel.clearReauth()
                                    settingsViewModel.openStoryteller()
                                },
                                onReauth = {
                                    storytellerViewModel.requestReauth()
                                    settingsViewModel.openStoryteller()
                                },
                                onQueryChange = storytellerBrowserViewModel::setQuery,
                                onFilterChange = storytellerBrowserViewModel::setFilter,
                                onDownload = storytellerBrowserViewModel::download,
                                onCancelDownload = storytellerBrowserViewModel::cancelDownload,
                                onOpenBook = openBook,
                                onNoticeShown = storytellerBrowserViewModel::noticeShown,
                            )
                        }
                        StorytellerBrowserScreen(
                            state = storytellerBrowserState,
                            imageLoader = imageLoader,
                            actions = browserActions,
                        )
                    }
                    Destination.Details -> {
                        requireNotNull(detailsBook)
                        LaunchedEffect(detailsBook.id) { companionViewModel.show(detailsBook.id) }
                        val companionState by companionViewModel.state.collectAsState()
                        BookDetailsScreen(
                            book = detailsBook,
                            companion = companionState,
                            companionActions = remember(companionViewModel, openBook) {
                                CompanionActions(
                                    onOpen = openBook,
                                    onLink = companionViewModel::link,
                                    onUnlink = companionViewModel::unlink,
                                    onDismiss = companionViewModel::dismiss,
                                    onChoose = companionViewModel::openPicker,
                                    onQuery = companionViewModel::setQuery,
                                    onClosePicker = companionViewModel::closePicker,
                                )
                            },
                            details = libraryState.details,
                            loading = libraryState.detailsLoading,
                            imageLoader = imageLoader,
                            audioPlayer = audioPlayer,
                            onBack = {
                                if (libraryViewModel.closeDetails()) tab = Tab.Home
                            },
                            onRead = { readerViewModel.open(detailsBook.id, viewport.screen, dark) },
                            onListen = { playerViewModel.play(detailsBook.id) },
                            onDelete = { libraryViewModel.deleteBook(detailsBook.id, detailsBook.title) },
                            onMarkFinished = { finished ->
                                bookActionsViewModel.applyBookAction(
                                    action = if (finished) BookAction.MarkFinished else BookAction.MarkUnfinished,
                                    bookIds = listOf(detailsBook.id),
                                )
                            },
                            onOpenGroup = { browse, path ->
                                tab = Tab.Library
                                playerViewModel.collapse()
                                storytellerBrowserViewModel.close()
                                // Details opened from the player may have a reader under them.
                                if (readerViewModel.state.value.visible) readerViewModel.leave()
                                libraryViewModel.openFromDetails(browse, path)
                            },
                            onMoreActions = {
                                bookActionsViewModel.openBookMenu(
                                    book = libraryState.details?.book ?: detailsBook,
                                    fromDetails = true,
                                    collectionId = libraryState.currentCollectionId,
                                )
                            },
                            onNotes = {
                                val noted = libraryState.details?.book ?: detailsBook
                                notesViewModel.openScoped(
                                    NotesScope.LibraryBook(noted.id),
                                    NotesBook(
                                        key = noted.id,
                                        bookId = noted.id,
                                        available = noted.available,
                                        title = noted.title,
                                        authors = noted.authors,
                                    ),
                                )
                            },
                            onStatistics = {
                                val noted = libraryState.details?.book ?: detailsBook
                                statsViewModel.showBookById(noted.id, noted.title, noted.authors)
                            },
                        )
                    }
                    Destination.Player -> {
                        // Leaves everything under the finish page too, for the page it names.
                        val leaveTo: (Tab) -> Unit = { next ->
                            playerViewModel.dismissFinish()
                            playerViewModel.collapse()
                            if (readerViewModel.state.value.visible) readerViewModel.leave()
                            statsViewModel.close()
                            storytellerBrowserViewModel.close()
                            libraryViewModel.closeDetails()
                            notesViewModel.closeScoped()
                            selectTab(next)
                        }
                        PlayerDestination(
                            core = core,
                            audioPlayer = audioPlayer,
                            sleepTimer = sleepTimer,
                            playerViewModel = playerViewModel,
                            settingsViewModel = settingsViewModel,
                            notesViewModel = notesViewModel,
                            libraryViewModel = libraryViewModel,
                            readerViewModel = readerViewModel,
                            phoneSettings = phoneSettings,
                            imageLoader = imageLoader,
                            appearance = palette.toAppearancePalette(),
                            dark = dark,
                            onHome = { leaveTo(Tab.Home) },
                            onOpenLibrary = { leaveTo(Tab.Library) },
                            onRead = { id ->
                                // A book's Notes may lie over a reader.
                                notesViewModel.readerRaised()
                                readerViewModel.open(id, viewport.screen, dark, switching = true)
                            },
                            onReadAlong = { id ->
                                notesViewModel.readerRaised()
                                readerViewModel.open(id, viewport.screen, dark, alongAudio = true)
                            },
                            onNext = { id ->
                                playerViewModel.dismissFinish()
                                // A book's pages would open under the player.
                                if (core.library.listedBook(id)?.audio?.kind != AudioKind.Audiobook) {
                                    playerViewModel.collapse()
                                }
                                openBookId(id, false)
                            },
                        )
                    }
                    Destination.Reader -> {
                        Box(Modifier.fillMaxSize()) {
                            // Screen readers would otherwise reach the book under the finish page.
                            Box(if (readerState.finish != null) Modifier.clearAndSetSemantics {} else Modifier) {
                                ReaderScreen(
                                    state = readerState,
                                    annotations = annotationState,
                                    viewport = viewport,
                                    fixedPlace = readerViewModel.fixedPlace,
                                    actions = readerActions,
                                    display = readerDisplay,
                                    limits = readerLimits,
                                    wikipedia = wikipediaState,
                                    translation = translationState,
                                    readaloud = readaloud,
                                )
                            }
                            val finishActions = remember(readerViewModel, statsViewModel, selectTab, openBookId) {
                                ReaderFinishActions(
                                    onBack = readerViewModel::closeFinish,
                                    onUndo = readerViewModel::undoFinish,
                                    onContinueToNotes = readerViewModel::continueToNotes,
                                    onNext = { id -> openBookId(id, false) },
                                    onHome = {
                                        readerViewModel.leave()
                                        storytellerBrowserViewModel.close()
                                        selectTab(Tab.Home)
                                    },
                                    onOpenLibrary = {
                                        readerViewModel.leave()
                                        storytellerBrowserViewModel.close()
                                        selectTab(Tab.Library)
                                    },
                                    onStatistics = {
                                        val id = readerViewModel.openBookId
                                        if (id != null) {
                                            val layout = readerViewModel.state.value.layout
                                            statsViewModel.showBookById(
                                                id,
                                                layout?.title.orEmpty(),
                                                layout?.authors.orEmpty(),
                                            )
                                        }
                                    },
                                )
                            }
                            DisplayStrings {
                                ReaderFinishHost(
                                    finish = readerState.finish,
                                    title = readerState.layout?.title.orEmpty(),
                                    authors = readerState.layout?.authors.orEmpty(),
                                    appearance = palette.toAppearancePalette(),
                                    dark = dark,
                                    imageLoader = imageLoader,
                                    actions = finishActions,
                                )
                            }
                        }
                    }
                    Destination.Dictionaries ->
                        DictionariesScreen(
                            state = dictionariesState,
                            definitions = DefinitionOptions(
                                phoneSettings?.largeDefinitions == true,
                            ),
                            translation = TranslationOptions(
                                language = phoneSettings?.translateLanguage,
                                provider = phoneSettings?.translateProvider
                                    ?: TranslationProvider.Google,
                                appLanguage = language.effective,
                            ),
                            actions = dictionariesActions,
                        )
                    Destination.DictionaryGroup ->
                        DictionaryGroupScreen(state = dictionariesState, actions = dictionariesActions)
                    Destination.Settings -> {
                        AppSettingsDestination(
                            page = requireNotNull(target.page),
                            depth = requireNotNull(target.settings).depth,
                            pages = pages,
                            settingsViewModel = settingsViewModel,
                            settingsState = settingsState,
                            phoneSettings = phoneSettings,
                            availableFonts = availableFonts,
                            textLimits = textLimits,
                            language = language,
                            appVersion = appVersion,
                            discoveryState = discoveryState,
                            discoveryViewModel = discoveryViewModel,
                            dictionariesViewModel = dictionariesViewModel,
                            readerState = readerState,
                            readerViewModel = readerViewModel,
                            readerDisplay = readerDisplay,
                            rotates = rotates,
                            dark = dark,
                            statsState = statsState,
                            statsViewModel = statsViewModel,
                            syncState = syncState,
                            syncViewModel = syncViewModel,
                            storytellerState = storytellerState,
                            storytellerViewModel = storytellerViewModel,
                            linkOpener = linkOpener,
                            onLinkFailed = { linkFailed = true },
                        )
                    }
                    else -> {
                        val pagerState = rememberPagerState(initialPage = tab.ordinal) { Tab.entries.size }
                        Scaffold(
                            contentWindowInsets = WindowInsets(0, 0, 0, 0),
                            bottomBar = {
                                Column {
                                    MiniPlayer(
                                        player = audioPlayer,
                                        library = core.library,
                                        skipBackSecs = phoneSettings?.skipBackSecs ?: 10,
                                        imageLoader = imageLoader,
                                        onOpen = playerViewModel::show,
                                        onHeight = { miniPlayerHeight = it },
                                    )
                                    TabBar(
                                        tab = tab,
                                        position = if (target.destination == Destination.HomeSearch) {
                                            null
                                        } else {
                                            {
                                                pagerTabPosition(
                                                    pagerState.currentPage,
                                                    pagerState.currentPageOffsetFraction,
                                                    Tab.entries.size,
                                                )
                                            }
                                        },
                                        select = selectTab,
                                    )
                                }
                            },
                        ) { padding ->
                            // Consumed, so a page's imePadding doesn't add the tab bar's height again.
                            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).then(pageMotion)) {
                                if (target.destination == Destination.HomeSearch) {
                                    pages.SaveableStateProvider(Destination.HomeSearch.name) {
                                        HomeSearchScreen(
                                            search = homeState.search,
                                            imageLoader = imageLoader,
                                            showFormatBadges = phoneSettings?.formatBadges ?: true,
                                            onBack = homeViewModel::closeSearch,
                                            onQueryChange = homeViewModel::setSearchQuery,
                                            onOpenBook = openBook,
                                            onShowDetails = { book ->
                                                bookActionsViewModel.openBookMenu(
                                                    book = book,
                                                    fromHome = true,
                                                )
                                            },
                                        )
                                    }
                                } else {
                                    TabPager(
                                        state = pagerState,
                                        tab = tab,
                                        userScrollEnabled = canSwipeTabs(
                                            tab = tab,
                                            homeSearchActive = homeState.search.active,
                                            libraryPathNotEmpty = libraryState.path.isNotEmpty(),
                                            librarySearchActive = libraryState.searchActive,
                                            librarySelectionActive = libraryState.selectionActive,
                                            modal = modal,
                                        ),
                                        onTabSettled = selectTab,
                                    ) { page ->
                                        pages.SaveableStateProvider(page.name) {
                                            TabContent(
                                                page, homeState, libraryState, discoveryState.importStatus, imageLoader,
                                                palette = palette,
                                                showReadingStats = phoneSettings?.showReadingStats ?: true,
                                                collectionPreviews = phoneSettings?.collectionPreviews ?: CollectionPreviews.Mosaics,
                                                showSeriesBadges = phoneSettings?.seriesBadges ?: true,
                                                showFormatBadges = phoneSettings?.formatBadges ?: true,
                                                library = libraryViewModel,
                                                bookActions = bookActionsViewModel,
                                                notesState = notesState,
                                                notes = notesViewModel,
                                                notesActions = notesActions,
                                                canSwipeLibrary = !modal,
                                                openBook = openBook,
                                                onRefreshReading = homeViewModel::refreshReading,
                                                onImport = importViewModel::importFromPicker,
                                                onBrowseStoryteller = {
                                                    if (storytellerState.setup?.signedIn == true) {
                                                        storytellerBrowserViewModel.open()
                                                    } else {
                                                        settingsViewModel.openStoryteller()
                                                    }
                                                },
                                                onChooseFolder = discoveryViewModel::addFolder,
                                                onOpenLibrary = { selectTab(Tab.Library) },
                                                onSetShowReadingStats = settingsViewModel::setShowReadingStats,
                                                onOpenHomeAndLibrary = settingsViewModel::openHomeAndLibrary,
                                                onOpenStats = statsViewModel::open,
                                                onOpenDictionaries = dictionariesViewModel::open,
                                                onOpenSettings = settingsViewModel::openRoot,
                                                onOpenDiscovery = {
                                                    homeViewModel.onDiscoveryOpened()
                                                    settingsViewModel.openFilesAndDiscovery()
                                                },
                                                onDismissUnreadable = discoveryViewModel::dismissUnreadable,
                                                onOpenHomeSearch = homeViewModel::openSearch,
                                                syncRejected = syncState.status.loginRejected ||
                                                    (storytellerState.setup?.signedIn == true && storytellerState.status.authPaused),
                                                audioPlayer = audioPlayer,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        else -> Box(Modifier.fillMaxSize())
    }
    AppOverlays(
        importing = importing,
        importState = importState,
        importViewModel = importViewModel,
        linkFailed = linkFailed,
        onDismissLinkFailed = { linkFailed = false },
        discoveryState = discoveryState,
        discoveryViewModel = discoveryViewModel,
        readerState = readerState,
        readerViewModel = readerViewModel,
        statsState = statsState,
        statsActions = statsActions,
        showStatsDays = target.destination.showsStatsDays,
        bookActionsState = bookActionsState,
        bookActionsViewModel = bookActionsViewModel,
        libraryViewModel = libraryViewModel,
        imageLoader = imageLoader,
        openBook = openBook,
        actionSnackbar = actionSnackbar,
        miniPlayerHeight = miniPlayerHeight,
        audioPlayer = audioPlayer,
        playerViewModel = playerViewModel,
    )
    endTrace()
}

@Composable
private fun rememberStatsActions(
    statsViewModel: StatsViewModel,
    openAgain: (String) -> Unit,
): StatsActions = remember(statsViewModel, openAgain) {
    StatsActions(
        onBack = statsViewModel::back,
        onRetry = statsViewModel::refresh,
        onTab = statsViewModel::setTab,
        onSpan = statsViewModel::setSpan,
        onOlder = statsViewModel::older,
        onNewer = statsViewModel::newer,
        onMetric = statsViewModel::setMetric,
        onDrill = statsViewModel::drill,
        onCalendarKind = statsViewModel::setCalendarKind,
        onCalendarUnit = statsViewModel::setCalendarUnit,
        onCalendarStep = statsViewModel::stepCalendar,
        onCalendarMonth = statsViewModel::openMonth,
        onCalendarTitle = statsViewModel::openYears,
        onYear = statsViewModel::jumpToYear,
        onDay = statsViewModel::openDay,
        onDayDismiss = statsViewModel::dismissDay,
        onDayGroup = statsViewModel::setDayGroup,
        onDayBook = statsViewModel::showBookById,
        onBookFilter = statsViewModel::setBookFilter,
        onBookQuery = statsViewModel::setBookQuery,
        onBookSortSheet = statsViewModel::openSort,
        onBookSort = statsViewModel::setBookSort,
        onBook = statsViewModel::showBook,
        onSeeAllBooks = statsViewModel::seeAllBooks,
        onClearBookScope = statsViewModel::clearBookScope,
        onBookRead = statsViewModel::setBookRead,
        onBookTimelineDay = statsViewModel::openBookDay,
        onBookTimelineDayDismiss = statsViewModel::dismissBookDay,
        onBookCalendarKind = statsViewModel::setBookCalendarKind,
        onBookCalendarStep = statsViewModel::stepBookCalendar,
        onBookCalendarMonth = statsViewModel::openBookMonth,
        onBookCalendarTitle = statsViewModel::openYears,
        onBookReset = statsViewModel::askBookReset,
        onBookResetDismiss = statsViewModel::dismissBookReset,
        onBookResetConfirm = statsViewModel::confirmBookReset,
        onBookReread = statsViewModel::askBookReread,
        onBookRereadDismiss = statsViewModel::dismissBookReread,
        onBookRereadConfirm = {
            val id = statsViewModel.state.value.bookPage?.book?.bookId
            statsViewModel.dismissBookReread()
            // The reader or the player is what shows now; the page closes with it.
            statsViewModel.dismissBook()
            if (id != null) openAgain(id)
        },
        onMenu = statsViewModel::openMenu,
        onEditGoal = statsViewModel::editGoal,
        onInfo = statsViewModel::openInfo,
        onAskReset = statsViewModel::askReset,
        onResetDismiss = statsViewModel::dismissReset,
        onResetConfirm = statsViewModel::confirmReset,
        onGoalChoice = statsViewModel::setGoalChoice,
        onGoalStep = statsViewModel::stepGoal,
        onCountListening = statsViewModel::setCountListening,
        onGoalDone = statsViewModel::dismissGoal,
        onGoalDismiss = statsViewModel::dismissGoal,
        onSheetDismiss = statsViewModel::dismissSheet,
        onNoticeShown = statsViewModel::noticeShown,
    )
}

private fun readaloudActions(readerViewModel: ReaderViewModel, onListenOnly: () -> Unit): ReadaloudActions {
    val readaloud = readerViewModel.readaloud
    return ReadaloudActions(
        onPlayOrPause = readaloud::playOrPause,
        onSkipBack = readaloud::skipBack,
        onSkipForward = readaloud::skipForward,
        onListenOnly = { readaloud.listen(onListenOnly) },
        onClose = readaloud::stop,
        onSync = readaloud::syncToAudio,
        onPlaySelection = readerViewModel::playSelection,
        onMark = readerViewModel::setReadaloudMark,
    )
}

@Composable
internal fun rememberReaderActions(
    readerViewModel: ReaderViewModel,
    dictionariesViewModel: DictionariesViewModel,
    settingsViewModel: SettingsViewModel,
    notesViewModel: NotesViewModel,
    rotates: Boolean,
    onListen: (audiobook: String) -> Unit,
    /** Shows the player, which has the open readaloud. */
    onListenOnly: () -> Unit,
): ReaderActions = remember(
    readerViewModel, dictionariesViewModel, settingsViewModel, notesViewModel, rotates, onListen, onListenOnly,
) {
    // A held header or footer field opens Page layout with its row marked.
    val openFieldLayout: (String) -> Unit = { row ->
        val fixed = readerViewModel.state.value.layout?.fixed == true
        readerViewModel.dismissSheet()
        settingsViewModel.openPageLayout(markRowId = row, fixed = fixed)
    }
    val openFooterLayout: (Boolean) -> Unit = { left ->
        openFieldLayout(if (left) SettingIds.LayoutFooterLeft else SettingIds.LayoutFooterRight)
    }
    // A full page over the reader: the sheet closes, and Back returns to the book.
    val fromReader: ((fixed: Boolean) -> Unit) -> Unit = { open ->
        val fixed = readerViewModel.state.value.layout?.fixed == true
        readerViewModel.dismissSheet()
        open(fixed)
    }
    ReaderActions(
        onTap = readerViewModel::onTap,
        onTurn = readerViewModel::turn,
        onTouched = readerViewModel::onTouched,
        onSlideFrame = readerViewModel::onSlideFrame,
        onSlideFinished = readerViewModel::onSlideFinished,
        onPageRested = readerViewModel::onPageRested,
        onNeighbourDragged = readerViewModel::onNeighbourDragged,
        onBack = readerViewModel::leave,
        onGoBack = readerViewModel::goBack,
        onClearReturn = readerViewModel::clearReturnHistory,
        onSyncGo = readerViewModel::goToSyncOffer,
        onSyncStay = readerViewModel::dismissSyncOffer,
        onHandoffGo = readerViewModel::goToHandoff,
        onHandoffStay = readerViewModel::dismissHandoff,
        onSwitch = { readerViewModel.state.value.audiobook?.let(onListen) },
        readaloud = readaloudActions(readerViewModel, onListenOnly),
        onProgress = readerViewModel::goToProgress,
        onNoticeShown = readerViewModel::noticeShown,
        onContents = readerViewModel::openContents,
        onGoTo = readerViewModel::openGoTo,
        onSettings = readerViewModel::openSettingsSheet,
        onView = readerViewModel::openViewSheet,
        onFixedViewChange = readerViewModel::setFixedView,
        onFixedViewReset = readerViewModel::resetFixedView,
        onFixedPan = readerViewModel::setFixedPan,
        onFixedDoubleTap = readerViewModel::doubleTapFixed,
        onFixedPinchCommit = readerViewModel::commitFixedPinch,
        onFixedFrame = readerViewModel::onFixedFrame,
        onMore = readerViewModel::openMore,
        onDirection = readerViewModel::openDirection,
        onPageText = readerViewModel::openPageText,
        onCopyPageText = readerViewModel::copyPageText,
        onSharePageText = readerViewModel::sharePageText,
        onSavedPassages = {
            val bookId = readerViewModel.openBookId
            if (bookId != null) {
                notesViewModel.openScoped(NotesScope.LibraryBook(bookId))
            } else {
                readerViewModel.openAnnotations()
            }
        },
        onPreviousChapter = readerViewModel::previousChapter,
        onNextChapter = readerViewModel::nextChapter,
        onReadingDirection = readerViewModel::setReadingDirection,
        onAllReadingSettings = { fromReader(settingsViewModel::openReading) },
        onAppSettings = { fromReader(settingsViewModel::openRootFromReader) },
        onTypefaces = { fromReader(settingsViewModel::openTypeface) },
        onFont = readerViewModel::setFont,
        onLineSpacingStep = readerViewModel::stepLineSpacing,
        onSideMarginStep = readerViewModel::stepSideMargin,
        onRotate = settingsViewModel::setRotation.takeIf { rotates },
        onSearch = readerViewModel::openSearch,
        onSearchClose = readerViewModel::closeSearch,
        onSearchSubmit = readerViewModel::submitSearch,
        onSearchResult = readerViewModel::openSearchResult,
        onSearchShowResults = readerViewModel::showSearchResults,
        onSearchPrevious = readerViewModel::previousSearchHit,
        onSearchNext = readerViewModel::nextSearchHit,
        onBookmark = readerViewModel::toggleBookmark,
        onBookmarkConfirm = readerViewModel::confirmBookmarkRemoval,
        onBookmarkConfirmDismiss = readerViewModel::dismissBookmarkConfirm,
        onBookmarkConfirmEdit = readerViewModel::editBookmarkConfirmNote,
        onBookmarkAddNote = readerViewModel::addBookmarkNote,
        onUndoBookmarkRemoval = readerViewModel::restoreRemovedBookmark,
        onDismissSheet = readerViewModel::dismissSheet,
        onContentsEntry = readerViewModel::selectContentsEntry,
        onContentsGroup = readerViewModel::toggleContentsGroup,
        onContentsLeftOut = readerViewModel::setContentsLeftOut,
        onContentsHideNotes = readerViewModel::setContentsHideNotes,
        onAnnotationsExport = readerViewModel::exportAnnotations,
        onAnnotationSelect = readerViewModel::selectAnnotation,
        onAnnotationEditNote = readerViewModel::editAnnotationNote,
        onAnnotationShare = readerViewModel::shareAnnotation,
        onAnnotationDelete = readerViewModel::deleteAnnotation,
        onGoToPage = { readerViewModel.goToPage(it) },
        onGoToPercent = { readerViewModel.goToPercent(it) },
        onFooterCycle = readerViewModel::cycleFooter,
        onFooterHold = openFooterLayout,
        onShowControls = readerViewModel::showControls,
        onThemeChange = readerViewModel::setTheme,
        onFontSizeStep = readerViewModel::stepFontSize,
        onBrightnessChange = readerViewModel::setBrightness,
        onSelectionStart = { x, y ->
            when (readerViewModel.footerHoldTarget(x, y)) {
                FooterTarget.Left -> openFooterLayout(true)
                FooterTarget.Right -> openFooterLayout(false)
                else -> if (readerViewModel.headerHeld(y)) {
                    openFieldLayout(SettingIds.LayoutHeader)
                } else {
                    readerViewModel.startSelection(x, y)
                }
            }
        },
        onSelectionDrag = readerViewModel::dragSelection,
        onSelectionEnd = readerViewModel::endSelectionTouch,
        onSelectionCancel = readerViewModel::cancelSelectionTouch,
        onSelectionContinuePage = readerViewModel::continueSelectionPage,
        onSelectionAdjustMenu = readerViewModel::openSelectionSteps,
        onSelectionAdjust = readerViewModel::adjustSelection,
        onSelectText = readerViewModel::openSelectText,
        onSelectPageWord = readerViewModel::selectPageWord,
        onHandleDragStart = readerViewModel::beginHandleDrag,
        onSelectionDismiss = readerViewModel::dismissSelection,
        onSelectionHighlight = readerViewModel::highlightSelection,
        onSelectionHighlightHold = readerViewModel::openHighlightPalette,
        onSelectionNote = readerViewModel::openSelectionNote,
        onSelectionCopy = readerViewModel::copySelection,
        onSelectionShare = readerViewModel::shareSelection,
        onSelectionLookup = readerViewModel::lookupSelection,
        onSelectionSearch = readerViewModel::searchSelection,
        onHighlightMenuDismiss = readerViewModel::dismissHighlightMenu,
        onHighlightStyle = readerViewModel::changeHighlightStyle,
        onHighlightColor = readerViewModel::changeHighlightColor,
        onHighlightNote = readerViewModel::openHighlightNote,
        onHighlightCopy = readerViewModel::copyHighlight,
        onHighlightShare = readerViewModel::shareHighlight,
        onHighlightDelete = readerViewModel::deleteHighlight,
        onHighlightAdjust = readerViewModel::startHighlightAdjust,
        onHighlightAdjustSave = readerViewModel::saveHighlightAdjust,
        onHighlightAdjustCancel = readerViewModel::cancelHighlightAdjust,
        onPaletteStyle = readerViewModel::pickPaletteStyle,
        onPaletteColor = readerViewModel::pickPaletteColor,
        onPaletteSave = readerViewModel::paletteHighlight,
        onNoteChange = readerViewModel::updateNoteDraft,
        onNoteSave = readerViewModel::saveNote,
        onNoteCancel = readerViewModel::cancelNote,
        onNoteDiscard = readerViewModel::discardNote,
        onNoteKeepEditing = readerViewModel::keepEditingNote,
        lookup = LookupActions(
            onDictionary = readerViewModel::showLookupDictionary,
            onLookup = readerViewModel::lookupText,
            onEdit = readerViewModel::editLookup,
            onDraft = readerViewModel::draftLookup,
            onRestore = readerViewModel::restoreLookup,
            onBack = readerViewModel::lookupBack,
            onFull = readerViewModel::setLookupFull,
            onGroup = readerViewModel::chooseLookupGroup,
            onOpenDictionaries = {
                readerViewModel.manageDictionaries()
                dictionariesViewModel.open()
            },
            onGetDictionaries = { lang ->
                readerViewModel.manageDictionaries()
                dictionariesViewModel.open(lang)
            },
            onClose = readerViewModel::dismissLookup,
            onTab = { readerViewModel.showLookupTab(it, settingsViewModel.language.value.effective) },
            wikipedia = WikipediaActions(
                onSearch = readerViewModel::searchWikipedia,
                onSearchShortened = readerViewModel::searchShortenedWikipedia,
                onArticle = readerViewModel::openWikipediaArticle,
                onLanguage = readerViewModel::chooseWikipediaLanguage,
                onRetry = readerViewModel::retryWikipedia,
                onOpenInBrowser = readerViewModel::openWikipediaInBrowser,
                onBack = readerViewModel::lookupBack,
            ),
            translation = TranslationActions(
                onText = readerViewModel::editTranslation,
                onTranslate = readerViewModel::translate,
                onTranslateShortened = readerViewModel::translateShortened,
                onRetry = readerViewModel::retryTranslation,
                onRestore = readerViewModel::restoreTranslationText,
                onSource = readerViewModel::chooseTranslationSource,
                onTarget = readerViewModel::chooseTranslationTarget,
                onProvider = readerViewModel::chooseTranslationProvider,
                onSettings = {
                    readerViewModel.manageDictionaries()
                    dictionariesViewModel.open()
                },
            ),
        ),
        onLookupHighlight = readerViewModel::highlightLookup,
        onLookupNote = readerViewModel::noteLookup,
        onFootnoteDismiss = readerViewModel::dismissFootnote,
        onFootnoteGoTo = readerViewModel::goToFootnote,
        onExternalLinkOpen = readerViewModel::openExternalLink,
        onExternalLinkCopy = readerViewModel::copyExternalLink,
        onExternalLinkDismiss = readerViewModel::dismissExternalLink,
        onViewerClose = readerViewModel::closeViewer,
        onViewerImageDisposed = readerViewModel::onViewerImageDisposed,
    )
}

@Composable
private fun rememberNotesActions(
    notesViewModel: NotesViewModel,
    libraryViewModel: LibraryViewModel,
    homeViewModel: HomeViewModel,
    readerViewModel: ReaderViewModel,
    sharing: Sharing,
    viewport: ReaderViewport,
    dark: Boolean,
    selectTab: (Tab) -> Unit,
    playBookmark: (String, AudioPoint) -> Unit,
): NotesActions {
    // Opens a saved passage: in the live reader, or by opening its book there.
    val openNote: (NoteEntry) -> Unit = { entry ->
        when (val jump = notesJump(entry)) {
            NotesJump.Removed -> notesViewModel.showNotice("notes-book-removed")
            NotesJump.Unavailable -> notesViewModel.showNotice("notes-book-unavailable")
            NotesJump.NoPlace -> Unit
            // The player tells on the Mini-Player what it can't play.
            is NotesJump.Listen -> playBookmark(jump.bookId, jump.at)
            is NotesJump.Passage -> {
                notesViewModel.readerRaised()
                if (readerViewModel.openBookId == jump.bookId) {
                    readerViewModel.jumpToPassage(jump.position)
                } else {
                    readerViewModel.open(jump.bookId, viewport.screen, dark, jump.position)
                }
            }
        }
    }
    return remember(notesViewModel, libraryViewModel, homeViewModel, readerViewModel, playBookmark, viewport, dark) {
        NotesActions(
            onTab = notesViewModel::setTab,
            onToggleSearch = notesViewModel::toggleSearch,
            onQuery = notesViewModel::setQuery,
            onShow = notesViewModel::setShow,
            onColor = notesViewModel::setColor,
            onSort = notesViewModel::setSort,
            onBooksSort = notesViewModel::setBooksSort,
            onClearFilters = notesViewModel::clearFilters,
            onOpenBook = { book -> notesViewModel.openScoped(NotesScope.Book(book.key), book) },
            onJump = openNote,
            capNote = notesViewModel::capNote,
            onSetNote = notesViewModel::setNote,
            onSetStyle = notesViewModel::setStyle,
            onRemove = notesViewModel::remove,
            onCopy = { entry -> sharing.copyText(entry.plainText) },
            onShare = { entry ->
                sharing.shareText(
                    if (entry.audio != null) {
                        "${entry.book.title}\n${entry.plainText}"
                    } else {
                        entry.plainText.ifEmpty { entry.book.title }
                    },
                )
            },
            onCloseScoped = notesViewModel::closeScoped,
            onScopedToggleSearch = notesViewModel::scopedToggleSearch,
            onScopedQuery = notesViewModel::scopedSetQuery,
            onScopedShow = notesViewModel::scopedSetShow,
            onScopedColor = notesViewModel::scopedSetColor,
            onScopedSort = notesViewModel::scopedSetSort,
            onScopedClearFilters = notesViewModel::scopedClearFilters,
            onLoadMoreEntries = notesViewModel::loadMoreEntries,
            onLoadMoreBooks = notesViewModel::loadMoreBooks,
            onLoadMoreScoped = notesViewModel::loadMoreScoped,
            onRetry = notesViewModel::retry,
            onShown = notesViewModel::onShown,
            onScopedShown = notesViewModel::onScopedShown,
            onBrowseLibrary = { selectTab(Tab.Library) },
            onExport = notesViewModel::openExport,
            onExportFormat = notesViewModel::setExportFormat,
            onExportClose = notesViewModel::closeExport,
            onExportCopy = notesViewModel::exportCopy,
            onExportShare = notesViewModel::exportShare,
            onExportSave = notesViewModel::exportSave,
        )
    }
}

@Composable
internal fun AppNoticeEffects(
    core: VersoCore,
    currentStrings: Strings,
    actionSnackbar: SnackbarHostState,
    bookActionsState: BookActionsUiState,
    bookActionsViewModel: BookActionsViewModel,
    libraryState: LibraryUiState,
    libraryViewModel: LibraryViewModel,
    settingsViewModel: SettingsViewModel,
    syncViewModel: SyncSettingsViewModel,
    storytellerViewModel: StorytellerSettingsViewModel,
    notesState: NotesUiState,
    notesViewModel: NotesViewModel,
    statsState: StatsUiState,
    statsViewModel: StatsViewModel,
    dictionariesState: DictionariesUiState,
    dictionariesViewModel: DictionariesViewModel,
    readerVisible: Boolean,
    readerViewModel: ReaderViewModel,
    playerVisible: Boolean,
    tab: Tab,
) {
    val settingsNotice by settingsViewModel.notice.collectAsState()
    val syncNotice by syncViewModel.notice.collectAsState()
    val storytellerNotice by storytellerViewModel.notice.collectAsState()
    val finishNotice by readerViewModel.finishNotice.collectAsState()
    val currentReaderVisible by rememberUpdatedState(readerVisible)
    val currentPlayerVisible by rememberUpdatedState(playerVisible)
    val currentTab by rememberUpdatedState(tab)
    LaunchedEffect(bookActionsState.notice?.id) {
        val notice = bookActionsState.notice ?: return@LaunchedEffect
        val message = when {
            notice.count != null -> currentStrings.count(notice.messageId, notice.count)
            notice.args.isEmpty() -> currentStrings.t(notice.messageId)
            else -> currentStrings.fmt(notice.messageId, notice.args)
        }
        val undo = notice.undo
        if (undo != null) {
            if (actionSnackbar.showUndo(message, currentStrings.t("common-undo"))) {
                bookActionsViewModel.undo(undo)
            }
        } else {
            actionSnackbar.currentSnackbarData?.dismiss()
            actionSnackbar.showSnackbar(message, duration = SnackbarDuration.Short)
        }
        bookActionsViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(libraryState.deleteFailedTitle) {
        val failedTitle = libraryState.deleteFailedTitle ?: return@LaunchedEffect
        val message = currentStrings.fmt(
            "library-delete-failed",
            mapOf("title" to isolateBidi(failedTitle)),
        )
        actionSnackbar.currentSnackbarData?.dismiss()
        actionSnackbar.showSnackbar(message, duration = SnackbarDuration.Short)
        libraryViewModel.deleteFailureShown()
    }
    LaunchedEffect(settingsNotice?.id) {
        val notice = settingsNotice ?: return@LaunchedEffect
        val message = currentStrings.t(notice.messageId)
        val undo = notice.undo
        if (undo != null) {
            if (actionSnackbar.showUndo(message, currentStrings.t("common-undo"))) {
                settingsViewModel.undoReadingReset(undo)
            }
        } else {
            actionSnackbar.currentSnackbarData?.dismiss()
            actionSnackbar.showSnackbar(message, duration = SnackbarDuration.Short)
        }
        settingsViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(syncNotice?.id) {
        val notice = syncNotice ?: return@LaunchedEffect
        actionSnackbar.currentSnackbarData?.dismiss()
        actionSnackbar.showSnackbar(notice.message.resolve(currentStrings), duration = SnackbarDuration.Short)
        syncViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(storytellerNotice?.id) {
        val notice = storytellerNotice ?: return@LaunchedEffect
        actionSnackbar.currentSnackbarData?.dismiss()
        actionSnackbar.showSnackbar(notice.message.resolve(currentStrings), duration = SnackbarDuration.Short)
        storytellerViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(notesState.notice?.id) {
        val notice = notesState.notice ?: return@LaunchedEffect
        val message = if (notice.args.isEmpty()) {
            currentStrings.t(notice.messageId)
        } else {
            currentStrings.fmt(notice.messageId, notice.args)
        }
        val undo = notice.undo
        if (undo != null) {
            if (actionSnackbar.showUndo(message, currentStrings.t("common-undo"))) {
                notesViewModel.undo(notice)
            }
        } else {
            actionSnackbar.currentSnackbarData?.dismiss()
            actionSnackbar.showSnackbar(message, duration = SnackbarDuration.Short)
        }
        notesViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(statsState.notice?.id) {
        val notice = statsState.notice ?: return@LaunchedEffect
        actionSnackbar.currentSnackbarData?.dismiss()
        actionSnackbar.showSnackbar(currentStrings.t(notice.messageId), duration = SnackbarDuration.Short)
        statsViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(dictionariesState.notice?.id) {
        val notice = dictionariesState.notice ?: return@LaunchedEffect
        val spec = manageErrorSpec(notice.error)
        actionSnackbar.currentSnackbarData?.dismiss()
        actionSnackbar.showSnackbar(currentStrings.fmt(spec.id, spec.args), duration = SnackbarDuration.Short)
        dictionariesViewModel.noticeShown(notice.id)
    }
    LaunchedEffect(finishNotice?.bookId) {
        val undo = finishNotice ?: return@LaunchedEffect
        // The notice belongs to Home or Library: it waits for one of them, then shows once.
        snapshotFlow { Triple(currentReaderVisible, currentPlayerVisible, currentTab) }
            .first { (reader, player, front) -> !reader && !player && (front == Tab.Home || front == Tab.Library) }
        val title = core.library.librarySnapshot.value?.books?.firstOrNull { it.id == undo.bookId }?.title
        val message = if (title.isNullOrBlank()) {
            currentStrings.t("finish-marked-finished-unknown")
        } else {
            currentStrings.fmt("finish-marked-finished", mapOf("title" to isolateBidi(title)))
        }
        if (actionSnackbar.showUndo(message, currentStrings.t("common-undo"))) {
            bookActionsViewModel.undo(UndoKind.Finish(undo))
        }
        readerViewModel.dismissFinishNotice()
    }
}

@Composable
private fun AppSettingsDestination(
    page: SettingsPage,
    depth: Int,
    pages: SaveableStateHolder,
    settingsViewModel: SettingsViewModel,
    settingsState: SettingsUiState,
    phoneSettings: PhoneSettings?,
    availableFonts: List<BookFont>,
    textLimits: TextSettingsLimits?,
    language: AppLanguageState,
    appVersion: String,
    discoveryState: DiscoveryUiState,
    discoveryViewModel: DiscoveryViewModel,
    dictionariesViewModel: DictionariesViewModel,
    readerState: ReaderUiState,
    readerViewModel: ReaderViewModel,
    readerDisplay: ReaderDisplay,
    rotates: Boolean,
    dark: Boolean,
    statsState: StatsUiState,
    statsViewModel: StatsViewModel,
    syncState: SyncPageData,
    syncViewModel: SyncSettingsViewModel,
    storytellerState: StorytellerPageData,
    storytellerViewModel: StorytellerSettingsViewModel,
    linkOpener: LinkOpener,
    onLinkFailed: () -> Unit,
) {
    val textDraft by settingsViewModel.textDraft.collectAsState()
    val marginDraft by settingsViewModel.marginDraft.collectAsState()
    val syncFocus by syncViewModel.focus.collectAsState()
    val storytellerFocus by storytellerViewModel.focus.collectAsState()
    val settingsOrigin = settingsState.origin.copy(
        readingDirection = readerState.layout?.direction
            ?: settingsState.origin.readingDirection,
        automaticRtl = readerState.layout?.autoRtl
            ?: settingsState.origin.automaticRtl,
        publisherFonts = readerState.layout?.publisherFonts == true,
        rotates = rotates,
    )
    val settingsActions = remember(
        settingsViewModel, dictionariesViewModel, discoveryViewModel,
        readerViewModel, statsViewModel, syncViewModel, storytellerViewModel,
    ) {
        SettingsActions(
            onBack = settingsViewModel::back,
            onOpenPage = settingsViewModel::openPage,
            onOpenDictionaries = dictionariesViewModel::open,
            onChoice = { rowId, value ->
                if (rowId == SettingIds.ReadingDirection) {
                    readingDirectionFromSettingValue(value)
                        ?.let(readerViewModel::setReadingDirection)
                } else if (!syncViewModel.onChoice(rowId, value) && !storytellerViewModel.onChoice(rowId, value)) {
                    settingsViewModel.onChoice(rowId, value)
                }
            },
            onRange = settingsViewModel::onRange,
            onRangePreview = settingsViewModel::previewTextRange,
            onRangeDropped = settingsViewModel::dropDrafts,
            onStep = settingsViewModel::onStep,
            onOpenSearch = { settingsViewModel.openSearch() },
            onSearchChange = settingsViewModel::setSearchQuery,
            onSearchClear = settingsViewModel::clearSearch,
            onOpenResult = { entry ->
                when (entry.target) {
                    is SettingsTarget.Page ->
                        settingsViewModel.openResult(entry.target, entry.rowId)
                    SettingsTarget.Dictionaries -> dictionariesViewModel.open()
                }
            },
            onToggle = { rowId, value ->
                if (!syncViewModel.onToggle(rowId, value) && !storytellerViewModel.onToggle(rowId, value)) {
                    settingsViewModel.onToggle(rowId, value)
                }
            },
            onOpenLink = { url -> if (!linkOpener.open(url)) onLinkFailed() },
            onMarkFinished = settingsViewModel::finishMark,
            onAction = { id ->
                when (id) {
                    SettingIds.DiscoveryAddFolder -> discoveryViewModel.addFolder()
                    SettingIds.DiscoveryRescan -> discoveryViewModel.rescan()
                    SettingIds.DiscoveryStop -> discoveryViewModel.stop()
                    SettingIds.DailyGoal -> statsViewModel.editGoal()
                    SettingIds.ResetReading -> settingsViewModel.resetReading()
                    SettingIds.FixedReset -> settingsViewModel.resetFixedDefaults()
                    else -> if (!syncViewModel.onAction(id)) storytellerViewModel.onAction(id)
                }
            },
            onField = { rowId, value ->
                if (!storytellerViewModel.fieldEdited(rowId, value)) {
                    syncViewModel.fieldEdited(rowId, value)
                }
            },
            onSyncTest = syncViewModel::testConnection,
            onStorytellerSignIn = storytellerViewModel::signIn,
            onReconnectFolder = discoveryViewModel::reconnectFolder,
            onUnlinkFolder = discoveryViewModel::askUnlink,
        )
    }
    pages.SaveableStateProvider(settingsScrollKey(page, depth)) {
        when (page) {
            SettingsPage.Search -> SettingsSearchScreen(
                query = settingsState.searchQuery,
                focusToken = settingsState.searchFocusToken,
                settings = phoneSettings,
                fonts = availableFonts,
                origin = settingsOrigin,
                actions = settingsActions,
                language = language,
                version = appVersion,
                discovery = discoveryState.settings,
                limits = textLimits,
                goal = statsState.goal,
                sync = syncState,
                storyteller = storytellerState,
            )
            SettingsPage.Typeface -> TypefacePage(
                fonts = availableFonts,
                selected = phoneSettings?.typography?.font.orEmpty(),
                onSelect = settingsViewModel::setFont,
                onBack = settingsViewModel::back,
                publisherFonts = settingsOrigin.publisherFonts,
            )
            else -> SettingsScreen(
                page = page,
                settings = phoneSettings,
                fonts = availableFonts,
                actions = settingsActions,
                origin = settingsOrigin,
                language = language,
                version = appVersion,
                mark = settingsState.mark?.takeIf {
                    it.page == page && it.depth == depth
                },
                discovery = discoveryState.settings,
                preview = if (
                    settingsOrigin.fromReader && readerState.visible
                ) {
                    readerState.layout?.let { layout ->
                        PageLayoutPreviewData(
                            bitmap = readerState.page
                                ?.takeIf { it.page.generation == layout.generation }
                                ?.bitmap,
                            chrome = readerState.chrome
                                ?.takeIf { it.generation == layout.generation },
                            paper = readerState.paper,
                            title = layout.title,
                            authors = layout.authors,
                            rtl = layout.rtl,
                            linesRtl = layout.autoRtl,
                            fixed = layout.fixed,
                        )
                    }
                } else {
                    null
                },
                display = readerDisplay,
                appDark = dark,
                limits = textLimits,
                textDraft = textDraft,
                marginDraft = marginDraft,
                goal = statsState.goal,
                sync = syncState,
                focus = syncFocus,
                onFocusShown = syncViewModel::focusShown,
                storyteller = storytellerState,
                storytellerFocus = storytellerFocus,
                onStorytellerFocusShown = storytellerViewModel::focusShown,
                textPreview = readerState.layout?.let { layout ->
                    if (
                        settingsOrigin.fromReader &&
                        readerState.visible &&
                        !layout.fixed
                    ) {
                        TextPreviewData(
                            bitmap = readerState.textPreview?.bitmap
                                ?: readerState.page
                                    ?.takeIf { it.page.generation == layout.generation }
                                    ?.bitmap,
                        )
                    } else {
                        null
                    }
                },
            )
        }
    }
}

@Composable
private fun AppOverlays(
    importing: Boolean,
    importState: ImportUiState,
    importViewModel: ImportViewModel,
    linkFailed: Boolean,
    onDismissLinkFailed: () -> Unit,
    discoveryState: DiscoveryUiState,
    discoveryViewModel: DiscoveryViewModel,
    readerState: ReaderUiState,
    readerViewModel: ReaderViewModel,
    statsState: StatsUiState,
    statsActions: StatsActions,
    showStatsDays: Boolean,
    bookActionsState: BookActionsUiState,
    bookActionsViewModel: BookActionsViewModel,
    libraryViewModel: LibraryViewModel,
    imageLoader: ImageLoader,
    openBook: (BookItem) -> Unit,
    actionSnackbar: SnackbarHostState,
    /** Notices sit above it and the tab bar. */
    miniPlayerHeight: Dp,
    audioPlayer: AudioPlayer,
    playerViewModel: AudioPlayerViewModel,
) {
    if (importing) {
        ImportDialogs(
            state = importState,
            onDismissSummary = importViewModel::dismissSummary,
            onCancelProgress = importViewModel::cancelBatch,
            onNoticeShown = importViewModel::noticeShown,
            onReconnect = importViewModel::reconnect,
            onCancelReconnect = importViewModel::cancelReconnect,
        )
    }
    if (linkFailed) {
        AlertDialog(
            onDismissRequest = onDismissLinkFailed,
            text = { Text(tr("reader-error-external-link-failed")) },
            confirmButton = {
                TextButton(shape = Layout.controlShape, onClick = onDismissLinkFailed) { Text(tr("common-done")) }
            },
        )
    }
    discoveryState.pendingUnlink?.let { folder ->
        val label = safeDisplayName(folder.label).ifBlank { tr("discovery-folder-unnamed") }
        VersoConfirmation(
            title = tr("discovery-unlink-title"),
            message = tr("discovery-unlink-body", mapOf("name" to isolateBidi(label))),
            confirmLabel = tr("discovery-unlink-confirm"),
            cancelLabel = tr("common-cancel"),
            onDismiss = discoveryViewModel::cancelUnlink,
            onConfirm = discoveryViewModel::confirmUnlink,
        )
    }
    discoveryState.notice?.let { notice ->
        val (title, body) = when (notice) {
            is DiscoveryNotice.TemporaryFolder -> tr("first-launch-temporary-title") to tr(
                "first-launch-temporary-body",
                mapOf("name" to isolateBidi(safeDisplayName(notice.name))),
            )
            DiscoveryNotice.UnlinkFailed -> null to tr("discovery-unlink-failed")
        }
        AlertDialog(
            onDismissRequest = discoveryViewModel::dismissNotice,
            title = title?.let { { Text(it) } },
            text = { Text(body) },
            confirmButton = {
                TextButton(shape = Layout.controlShape, onClick = discoveryViewModel::dismissNotice) { Text(tr("common-done")) }
            },
        )
    }
    val failure = readerState.failure
    if (!importing && failure != null) {
        val spec = readerFailureSpec(failure)
        val message = if (spec.args.isEmpty()) tr(spec.id) else tr(spec.id, spec.args)
        AlertDialog(
            onDismissRequest = readerViewModel::dismissFailure,
            text = { Text(message) },
            confirmButton = {
                TextButton(shape = Layout.controlShape, onClick = readerViewModel::dismissFailure) {
                    Text(tr("common-done"))
                }
            },
        )
    }
    DisplayStrings {
        StatsSheets(statsState, statsActions, showDays = showStatsDays)
    }
    // The player's state changes twice a second, this only with what plays.
    val playingBookId by remember(audioPlayer) {
        audioPlayer.state.map { state -> state?.takeIf { it.active }?.bookId }.distinctUntilChanged()
    }.collectAsState(audioPlayer.state.value?.takeIf { it.active }?.bookId)
    BookActionsSheets(
        state = bookActionsState,
        imageLoader = imageLoader,
        onDismiss = bookActionsViewModel::dismissSheet,
        onOpenBook = openBook,
        onOpenDetails = { book, fromHome ->
            libraryViewModel.openBook(book, fromHome = fromHome)
        },
        playingBookId = playingBookId,
        onListen = { book -> if (book.id == playingBookId) audioPlayer.pause() else playerViewModel.play(book.id) },
        onOpenGroup = libraryViewModel::openGroup,
        onSearchInGroup = libraryViewModel::searchInGroup,
        onApplyBookAction = bookActionsViewModel::applyBookAction,
        onOpenAddToCollection = bookActionsViewModel::openAddToCollection,
        onOpenCreateCollection = bookActionsViewModel::openCreateCollection,
        onOpenRenameCollection = bookActionsViewModel::openRenameCollection,
        onOpenDeleteCollection = bookActionsViewModel::openDeleteCollection,
        onOpenDeleteBooks = bookActionsViewModel::openDeleteBooks,
        onConfirmDeleteBooks = libraryViewModel::deleteBooks,
        onToggleCollectionMembership = bookActionsViewModel::toggleCollectionMembership,
        onRemoveFromCollection = bookActionsViewModel::removeFromCollection,
        onUpdateCollectionName = bookActionsViewModel::updateCollectionName,
        onSubmitCreateCollection = bookActionsViewModel::submitCreateCollection,
        onSubmitRenameCollection = bookActionsViewModel::submitRenameCollection,
        onConfirmDeleteCollection = bookActionsViewModel::confirmDeleteCollection,
        onOpenDeleteLinked = bookActionsViewModel::openDeleteLinked,
        onNewFolder = bookActionsViewModel::openNewFolder,
        onRenameFolder = bookActionsViewModel::openRenameFolder,
        onOpenMoveFolder = bookActionsViewModel::openMoveFolder,
        onOpenMoveBook = bookActionsViewModel::openMoveBook,
        onOpenMoveSelection = { items, title, root ->
            bookActionsViewModel.openMoveSelection(items, title, root)
        },
        onNavigateMove = bookActionsViewModel::navigateMoveTo,
        onSubmitMove = bookActionsViewModel::submitMove,
        onNewFolderFromMove = bookActionsViewModel::openNewFolderFromMove,
        onUpdateNewFolderName = bookActionsViewModel::updateNewFolderName,
        onSubmitNewFolder = bookActionsViewModel::submitNewFolder,
        onUpdateRenameFolderName = bookActionsViewModel::updateRenameFolderName,
        onSubmitRenameFolder = bookActionsViewModel::submitRenameFolder,
        onConfirmLinkedDelete = bookActionsViewModel::confirmDeleteLinked,
        linkedRoots = discoveryState.roots,
        onUnlinkFolder = discoveryViewModel::askUnlink,
    )
    Box(Modifier.fillMaxSize()) {
        VersoNoticeHost(
            state = actionSnackbar,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = Space.l).padding(bottom = 88.dp + miniPlayerHeight),
        )
    }
}

/** Languages written right to left, so interface layout follows the app language. */
internal fun isRtlLanguage(code: String): Boolean =
    code.substringBefore('-').substringBefore('_').lowercase() in
        setOf("ar", "he", "fa", "ur", "ps", "sd", "ug", "yi", "dv", "ckb")

private class ReaderRestore(val bookId: String?)

private class PlayerRestore(val bookId: String?)

@Composable
private fun PlayerDestination(
    core: VersoCore,
    audioPlayer: AudioPlayer,
    sleepTimer: SleepTimer,
    playerViewModel: AudioPlayerViewModel,
    settingsViewModel: SettingsViewModel,
    notesViewModel: NotesViewModel,
    libraryViewModel: LibraryViewModel,
    readerViewModel: ReaderViewModel,
    phoneSettings: PhoneSettings?,
    imageLoader: ImageLoader,
    appearance: AppearancePalette,
    dark: Boolean,
    onHome: () -> Unit,
    onOpenLibrary: () -> Unit,
    onRead: (String) -> Unit,
    onReadAlong: (String) -> Unit,
    onNext: (String) -> Unit,
) {
    val state by playerViewModel.state.collectAsState()
    val read by rememberUpdatedState(onRead)
    val readAlong by rememberUpdatedState(onReadAlong)
    val actions = remember(
        core, audioPlayer, playerViewModel, settingsViewModel, notesViewModel, libraryViewModel, readerViewModel,
    ) {
        AudioPlayerActions(
            onCollapse = playerViewModel::collapse,
            onDetails = {
                val book = audioPlayer.state.value?.let { core.library.listedBook(it.bookId) }
                if (book != null) {
                    // A book's Notes under the player would lie over its details.
                    notesViewModel.closeScoped()
                    if (libraryViewModel.state.value.detailsBook?.id != book.id) {
                        playerViewModel.showDetails()
                        libraryViewModel.openBook(book)
                    } else if (readerViewModel.state.value.visible) {
                        // They are open, but under the reader.
                        playerViewModel.showDetails()
                    } else {
                        // They are what the player was opened from.
                        playerViewModel.collapse()
                    }
                }
            },
            onSwitch = {
                playerViewModel.state.value.ebook?.let { ebook ->
                    // The reader has no control to stop it with.
                    audioPlayer.pause()
                    playerViewModel.collapse()
                    read(ebook)
                }
            },
            onRead = {
                audioPlayer.state.value?.let { playing ->
                    playerViewModel.collapse()
                    readAlong(playing.bookId)
                }
            },
            onCoverColors = settingsViewModel::setPlayerCoverColor,
            onPlayOrPause = playerViewModel::playOrPause,
            onJump = playerViewModel::jumpTo,
            onSkipBack = {
                playerViewModel.dismissHandoff()
                audioPlayer.skipBack()
            },
            onSkipForward = {
                playerViewModel.dismissHandoff()
                audioPlayer.skipForward()
            },
            onPreviousChapter = playerViewModel::previousChapter,
            onNextChapter = playerViewModel::nextChapter,
            onReturn = playerViewModel::goBack,
            onDismissReturn = playerViewModel::dismissReturn,
            onHandoffGo = playerViewModel::goToHandoff,
            onHandoffStay = playerViewModel::dismissHandoff,
            onSyncGo = playerViewModel::goToSyncOffer,
            onSyncStay = playerViewModel::dismissSyncOffer,
            onBookmark = playerViewModel::addBookmark,
            onUndoBookmark = playerViewModel::undoBookmark,
            onNoticeShown = playerViewModel::noticeShown,
            onSheet = playerViewModel::openSheet,
            onAudioSettings = {
                playerViewModel.leaveForSettings()
                settingsViewModel.openAudio()
            },
            sheets = PlayerSheetActions(
                onDismiss = playerViewModel::closeSheet,
                onJump = playerViewModel::jumpFromSheet,
                onEditNote = playerViewModel::editNote,
                onCloseNote = playerViewModel::closeNote,
                onSetNote = playerViewModel::setBookmarkNote,
                onRemoveBookmark = playerViewModel::removeBookmark,
                capNote = notesViewModel::capNote,
                onSpeed = playerViewModel::setSpeed,
                onOwnSpeed = playerViewModel::setOwnSpeed,
                onSkipSilence = playerViewModel::setSkipSilence,
                onVolumeBoost = playerViewModel::setVolumeBoost,
                onShakeExtend = playerViewModel::setShakeExtend,
            ),
        )
    }
    val title = remember(audioPlayer) { audioPlayer.state.map { it?.title.orEmpty() to it?.authors.orEmpty() } }
        .collectAsState(audioPlayer.state.value.let { it?.title.orEmpty() to it?.authors.orEmpty() }).value
    DisplayStrings {
        Box(Modifier.fillMaxSize()) {
            // Screen readers would otherwise reach the player under the finish page.
            Box(if (state.finish != null) Modifier.clearAndSetSemantics {} else Modifier) {
                AudioPlayerScreen(
                    player = audioPlayer,
                    state = state,
                    library = core.library,
                    options = PlayerOptions(
                        skipBackSecs = phoneSettings?.skipBackSecs ?: 10,
                        skipForwardSecs = phoneSettings?.skipForwardSecs ?: 10,
                        coverColors = phoneSettings?.playerCoverColor == true,
                        playbackSpeed = phoneSettings?.playbackSpeed ?: 1f,
                        skipSilence = phoneSettings?.skipSilence == true,
                        volumeBoost = phoneSettings?.volumeBoost == true,
                        shakeExtend = phoneSettings?.sleepShakeExtend == true,
                    ),
                    imageLoader = imageLoader,
                    timer = sleepTimer,
                    actions = actions,
                )
            }
            val finishActions = ReaderFinishActions(
                onBack = playerViewModel::dismissFinish,
                onUndo = playerViewModel::undoFinish,
                onContinueToNotes = {},
                onNext = onNext,
                onHome = onHome,
                onOpenLibrary = onOpenLibrary,
                onStatistics = {},
                onNotes = {
                    val book = audioPlayer.state.value?.let { core.library.listedBook(it.bookId) }
                    if (book != null) {
                        playerViewModel.dismissFinish()
                        playerViewModel.collapse()
                        notesViewModel.openScoped(
                            NotesScope.LibraryBook(book.id),
                            NotesBook(
                                key = book.id,
                                bookId = book.id,
                                available = book.available,
                                title = book.title,
                                authors = book.authors,
                            ),
                        )
                    }
                },
            )
            ReaderFinishHost(
                finish = state.finish,
                title = title.first,
                authors = title.second,
                appearance = appearance,
                dark = dark,
                imageLoader = imageLoader,
                actions = finishActions,
            )
        }
    }
}

@Composable
private fun TabContent(
    tab: Tab,
    homeState: HomeUiState,
    libraryState: LibraryUiState,
    importStatus: ImportStatus?,
    imageLoader: ImageLoader,
    palette: Palette,
    showReadingStats: Boolean,
    collectionPreviews: CollectionPreviews,
    showSeriesBadges: Boolean,
    showFormatBadges: Boolean,
    library: LibraryViewModel,
    bookActions: BookActionsViewModel,
    notesState: NotesUiState,
    notes: NotesViewModel,
    notesActions: NotesActions,
    canSwipeLibrary: Boolean,
    openBook: (BookItem) -> Unit,
    onRefreshReading: () -> Unit,
    onImport: () -> Unit,
    onBrowseStoryteller: () -> Unit,
    onChooseFolder: () -> Unit,
    onOpenLibrary: () -> Unit,
    onSetShowReadingStats: (Boolean) -> Unit,
    onOpenHomeAndLibrary: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenDictionaries: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiscovery: () -> Unit,
    onDismissUnreadable: () -> Unit,
    onOpenHomeSearch: () -> Unit,
    syncRejected: Boolean,
    audioPlayer: AudioPlayer,
) {
    when (tab) {
        Tab.Home -> HomeScreen(
            state = homeState,
            importStatus = importStatus,
            showReadingStats = showReadingStats,
            palette = palette,
            imageLoader = imageLoader,
            audioPlayer = audioPlayer,
            onRefreshReading = onRefreshReading,
            onOpenBook = openBook,
            onShowDetails = { book ->
                bookActions.openBookMenu(book = book, fromHome = true)
            },
            onOpenSearch = onOpenHomeSearch,
            onOpenStats = onOpenStats,
            onOpenDictionaries = onOpenDictionaries,
            onOpenSettings = onOpenSettings,
            onOpenHomeAndLibrary = onOpenHomeAndLibrary,
            onOpenLibrary = onOpenLibrary,
            onSetShowReadingStats = onSetShowReadingStats,
            onOpenBookFile = onImport,
            onChooseFolder = onChooseFolder,
            onOpenDiscovery = onOpenDiscovery,
            onDismissUnreadable = onDismissUnreadable,
            syncRejected = syncRejected,
        )
        Tab.Library -> {
            val tiles = remember(library, bookActions) { LibraryTileActions(library, bookActions) }
            LibraryScreen(
                state = libraryState,
                importStatus = importStatus,
                imageLoader = imageLoader,
                onViewModeChange = library::setViewMode,
                onSortChange = library::setSort,
                onMediaChange = library::setMedia,
                onBrowseChange = library::setBrowse,
                onOpenGroup = library::openGroup,
                onCloseGroup = library::closeGroup,
                onOpenSearch = library::openSearch,
                onCloseSearch = library::closeSearch,
                onQueryChange = library::setQuery,
                onSearchAllChange = library::setSearchAll,
                onOpenBook = openBook,
                onBookActions = tiles::book,
                onGroupActions = tiles::group,
                onOpenCurrentGroupActions = {
                    // At the top of Folders with one root, the open folder is that root.
                    val segment = libraryState.path.lastOrNull()
                        ?: libraryState.currentFolder?.let { LibrarySegment(key = it, name = "") }
                    if (segment != null) {
                        bookActions.openGroupMenu(
                            group = LibraryGroup(
                                key = segment.key,
                                name = segment.name,
                                bookCount = libraryState.books?.size ?: 0,
                            ),
                            browse = libraryState.browse,
                            path = libraryState.path,
                            media = libraryState.media,
                            isCurrentOpen = true,
                        )
                    }
                },
                onNewCollection = { bookActions.openCreateCollection() },
                onNewFolder = {
                    val parent = libraryState.currentFolder
                    if (parent != null && isLinkedFolderPath(parent)) {
                        bookActions.openNewFolder(parent, libraryState.path.lastOrNull()?.name)
                    }
                },
                onStartSelection = library::startSelection,
                onCancelSelection = library::cancelSelection,
                onToggleSelectBook = library::toggleSelectBook,
                onToggleSelectGroup = library::toggleSelectGroup,
                onSelectAll = library::selectAll,
                onSelectionActions = {
                    bookActions.openSelectionActions(
                        browse = libraryState.browse,
                        path = libraryState.path,
                        selectedBooks = library.selectedBooks(),
                        selectedGroups = library.selectedGroups(),
                        media = libraryState.media,
                        collectionId = libraryState.currentCollectionId,
                        folderKey = libraryState.actionFolder,
                    )
                },
                onImport = onImport,
                onBrowseStoryteller = onBrowseStoryteller,
                onOpenSettings = onOpenSettings,
                onShown = library::onLibraryVisited,
                onOpenUnreadable = onOpenDiscovery,
                onDismissUnreadable = onDismissUnreadable,
                collectionPreviews = collectionPreviews,
                showSeriesBadges = showSeriesBadges,
                showFormatBadges = showFormatBadges,
                onGroupSortChange = library::setGroupSort,
                onGoToPath = library::goToPath,
                savedPosition = { viewKey -> library.savedPosition(viewKey) },
                onPositionChange = { viewKey, position -> library.rememberPosition(viewKey, position) },
                canSwipe = canSwipeLibrary,
                onBrowseSwipe = library::swipeBrowse,
            )
        }
        Tab.Notes -> NotesScreen(
            state = notesState,
            imageLoader = imageLoader,
            actions = notesActions,
            savedPosition = notes::savedPosition,
            onPositionChange = notes::rememberPosition,
        )
    }
}

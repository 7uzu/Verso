package app.versoreader.shared.playback

import androidx.compose.runtime.Composable

/**
 * The one place the player's quick sheets are drawn, over the player and in its colors. The bottom
 * bar, and a tap on the chapter's title, choose [sheet]; [onDismiss] closes it.
 */
@Composable
internal fun PlayerSheetHost(sheet: PlayerSheet?, onDismiss: () -> Unit) {
    // The sheets aren't built yet, so the tools open nothing.
    when (sheet) {
        null, PlayerSheet.Chapters, PlayerSheet.Speed, PlayerSheet.SleepTimer, PlayerSheet.Bookmarks -> Unit
    }
}

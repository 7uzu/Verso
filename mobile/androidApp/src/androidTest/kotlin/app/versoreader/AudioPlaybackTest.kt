package app.versoreader

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.versoreader.shared.core.AudioPlayer
import app.versoreader.shared.core.AudioPoint
import app.versoreader.shared.core.AudioSource
import app.versoreader.shared.core.ImportResult
import app.versoreader.shared.core.PlaybackStatus
import app.versoreader.shared.playback.Sound
import app.versoreader.shared.playback.VersoAudioService
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The playback service with real sound: Android shows it, and its media buttons reach the player. */
@RunWith(AndroidJUnit4::class)
class AudioPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun aBookPlaysInTheServiceAndMediaButtonsPauseIt() = inEmptyLibrary { app ->
        val file = tone(File(context.cacheDir, "tone.m4b"))
        app.core.library.librarySnapshot.filterNotNull().first()
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd()
        val book = (app.core.library.importBook(fd, "tone.m4b", "audio/mp4") as ImportResult.Imported).book
        val player = withContext(Dispatchers.Main) { app.audioPlayer.also { it.play(book.id) } }

        player.reaches(PlaybackStatus.Playing)
        withContext(Dispatchers.Main) { while (player.position()!!.positionMs < 1_000) delay(50) }
        val playing = notification { it.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 && it.actions?.size == 3 }
        assertEquals("Tone", playing.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Skip back 15 seconds", playing.actions.first().title)

        press(KeyEvent.KEYCODE_MEDIA_PAUSE)
        player.reaches(PlaybackStatus.Paused)
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        player.reaches(PlaybackStatus.Playing)

        // As another app that never gives the sound back.
        val audio = context.getSystemService(AudioManager::class.java)
        val other = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener {}.build()
        audio.requestAudioFocus(other)
        try {
            player.reaches(PlaybackStatus.Interrupted)
            press(KeyEvent.KEYCODE_MEDIA_PLAY)
            player.reaches(PlaybackStatus.Playing)
        } finally {
            audio.abandonAudioFocusRequest(other)
        }

        assertTrue("saved", withContext(Dispatchers.Main) { player.close() })
        while (notifications().isNotEmpty()) delay(50)
    }

    @Test
    fun aDocumentIsReadThroughTheFolderThatOpensIt() = inEmptyLibrary { app ->
        val file = tone(File(context.cacheDir, "share/tone.m4b").apply { parentFile!!.mkdirs() })
        val there = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
        val track = AudioSource.Document(listOf("content://app.versoreader.gone/tone", there))
        withContext(Dispatchers.Main) {
            val backend = app.audioBackend
            backend.load(listOf(track), AudioPoint(0, 10_000), Sound(boost = true))
            try {
                // Its duration is known once it was read.
                while (backend.durationMs < 59_000) delay(50)
                assertEquals(AudioPoint(0, 10_000), backend.at)
            } finally {
                backend.unload()
                file.delete()
            }
        }
    }

    private fun tone(file: File) = file.apply {
        instrumentation.context.assets.open("tone.m4b").use { from -> outputStream().use(from::copyTo) }
    }

    private suspend fun AudioPlayer.reaches(status: PlaybackStatus) {
        state.first { it?.status == status }
    }

    private fun press(key: Int) {
        // As from a headset, through Android.
        instrumentation.uiAutomation.executeShellCommand("input keyevent $key").close()
    }

    private fun notifications() = context.getSystemService(NotificationManager::class.java).activeNotifications
        .filter { it.id == VersoAudioService.NOTIFICATION }.map { it.notification }

    private suspend fun notification(match: (Notification) -> Boolean): Notification {
        while (true) {
            notifications().firstOrNull(match)?.let { return it }
            delay(50)
        }
    }

    private fun inEmptyLibrary(test: suspend (VersoApplication) -> Unit) {
        val intent = Intent(context, MainActivity::class.java)
        val empty = Intent(intent).putExtra(DebugHarness.EXTRA_SCENARIO, "empty").putExtra(DebugHarness.EXTRA_RESET, true)
        try {
            ActivityScenario.launch<MainActivity>(empty).use {
                runBlocking { withTimeout(30_000) { test(context as VersoApplication) } }
            }
        } finally {
            ActivityScenario.launch<MainActivity>(intent.putExtra(DebugHarness.EXTRA_SCENARIO, "normal")).close()
        }
    }
}

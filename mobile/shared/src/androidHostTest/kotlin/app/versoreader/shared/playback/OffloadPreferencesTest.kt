package app.versoreader.shared.playback

import androidx.annotation.OptIn
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
class OffloadPreferencesTest {
    @Test
    fun aSpeedNeedsAChipThatCanPlayIt() {
        fun asked(sound: Sound) = offloadPreferences(sound).run { audioOffloadMode to isSpeedChangeSupportRequired }
        assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED to false, asked(Sound(offload = true)))
        assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED to true, asked(Sound(1.5f, offload = true)))
        assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED to false, asked(Sound(1.5f)))
    }
}

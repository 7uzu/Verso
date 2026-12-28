package app.versoreader.shared.firstlaunch

/** One sentence of the bundled Readaloud demo clip, with its position in the clip. */
internal data class DemoCue(
    val startMs: Int,
    val endMs: Int,
    val text: String,
)

/**
 * The bundled onboarding Readaloud demo: a 13.7 s clip cut from the LibriVox
 * recording of *The Strange Case of Dr Jekyll and Mr Hyde* (read by David
 * Barnes), starting at "Mr. Enfield and the lawyer were on the other side of
 * the by-street..." (351.220 s into the first LibriVox MP3). Cue times are
 * the source EPUB's SMIL timings rebased to the clip start. The last cue runs
 * past its SMIL end (13.28 s), which cuts off the word "door".
 */
internal object ReadaloudDemo {
    const val AUDIO_ASSET = "samples/readaloud_demo.m4a"
    const val COVER_ASSET = "samples/jekyll_hyde_cover.webp"
    const val DURATION_MS = 13_700

    val cues = listOf(
        DemoCue(
            0, 11_140,
            "Mr. Enfield and the lawyer were on the other side of the by-street; but when they came abreast of the entry, the former lifted up his cane and pointed.",
        ),
        DemoCue(11_140, DURATION_MS, "\u201CDid you ever remark that door?\u201D"),
    )
}

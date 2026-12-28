package app.versoreader.shared.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import app.versoreader.shared.core.BookFont

/** A loaded book font; [lineHeight] is its own natural line height in em, line gap included, as the engine takes it. */
internal class BookFontFace(val family: FontFamily, val lineHeight: Float)

/**
 * The face for [font]'s file and face index, or null when the phone can't load it
 * (no file, a missing file or a load error). Callers then keep the app's typeface.
 */
@Composable
internal fun rememberBookFontFace(font: BookFont?): BookFontFace? {
    val file = font?.file
    val index = font?.index ?: 0
    if (file.isNullOrBlank()) return null
    val cached = remember(file, index) { cachedBookFontFace(file, index) }
    if (cached != null) return cached
    val loaded by produceState<BookFontFace?>(initialValue = null, key1 = file, key2 = index) {
        value = loadBookFontFace(file, index)
    }
    return loaded
}

/** The family of [rememberBookFontFace]. */
@Composable
internal fun rememberBookFontFamily(font: BookFont?): FontFamily? = rememberBookFontFace(font)?.family

/**
 * The reading serif (Literata), a new install's book typeface: used where the
 * interface quotes a book outside the page, like a saved passage.
 */
@Composable
internal expect fun readingFont(): FontFamily

/** Returns an already-cached book font face without disk I/O, or null on a miss. */
internal expect fun cachedBookFontFace(file: String, index: Int): BookFontFace?

/** Loads and caches a book font face off the UI thread; null when the file can't be loaded. */
internal expect suspend fun loadBookFontFace(file: String, index: Int): BookFontFace?

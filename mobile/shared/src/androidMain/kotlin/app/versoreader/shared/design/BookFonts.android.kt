package app.versoreader.shared.design

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val faceCache = mutableMapOf<String, BookFontFace?>()
private val faceLock = Any()

internal actual fun cachedBookFontFace(file: String, index: Int): BookFontFace? {
    val key = "$file#$index"
    return synchronized(faceLock) { faceCache[key] }
}

internal actual suspend fun loadBookFontFace(file: String, index: Int): BookFontFace? {
    val key = "$file#$index"
    synchronized(faceLock) {
        if (faceCache.containsKey(key)) return faceCache[key]
    }
    val loaded = withContext(Dispatchers.IO) {
        try {
            val source = File(file)
            if (!source.isFile) {
                null
            } else {
                Typeface.Builder(source).setTtcIndex(index).build()?.let { BookFontFace(FontFamily(it), naturalLineHeight(it)) }
            }
        } catch (_: Exception) {
            null
        }
    }
    synchronized(faceLock) { faceCache[key] = loaded }
    return loaded
}

/** In em. Android leaves the font's line gap out of a line of text; the engine doesn't. */
private fun naturalLineHeight(typeface: Typeface): Float {
    val paint = Paint()
    paint.typeface = typeface
    paint.textSize = 1000f
    val metrics = paint.fontMetrics
    return (metrics.descent - metrics.ascent + metrics.leading) / paint.textSize
}

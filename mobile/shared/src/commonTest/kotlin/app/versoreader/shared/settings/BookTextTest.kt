package app.versoreader.shared.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class BookTextTest {
    @Test
    fun lineSpacingScalesTheFontsNaturalHeightAsTheEngineDoes() {
        // Font pixels, natural height in em, spacing; Literata's natural height is 1.485 em.
        for ((given, line) in listOf(
            Triple(41, 1.485f, 100) to 61,
            Triple(41, 1.485f, 120) to 73,
            Triple(41, 1f, 120) to 49,
        )) assertEquals(line, bookLineHeight(given.first, given.second, given.third), "$given")
    }
}

package it.pontesalute

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeysTest {
    @Test
    fun riconosceLeChiavi() {
        assertTrue(Keys.looksLikeKey("123456"))
        assertTrue(Keys.looksLikeKey("0a1b2c3d4e5f60718293a4b5c6d7e8f901234567"))
        assertTrue(Keys.looksLikeKey("ABCD1234-efgh_5678.x"))
    }

    @Test
    fun scartaTestoNormale() {
        assertFalse(Keys.looksLikeKey("ciao"))
        assertFalse(Keys.looksLikeKey("abcdefgh"))
        assertFalse(Keys.looksLikeKey("https://www.strava.com/settings/api"))
        assertFalse(Keys.looksLikeKey("due parole 123"))
        assertFalse(Keys.looksLikeKey("12"))
        assertFalse(Keys.looksLikeKey("cìttà123"))
    }
}

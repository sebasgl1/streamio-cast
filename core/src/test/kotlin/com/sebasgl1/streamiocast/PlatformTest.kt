package com.sebasgl1.streamiocast

import com.sebasgl1.streamiocast.platform.MemoryStore
import com.sebasgl1.streamiocast.platform.urlEncode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformTest {
    @Test
    fun encodesLikeAndroidUri() {
        assertEquals("tt0944947:1:2", urlEncode("tt0944947:1:2", ":"))
        assertEquals("tt0944947%3A1%3A2", urlEncode("tt0944947:1:2"))
        assertEquals("a%20b%2Fc", urlEncode("a b/c"))
        assertEquals("%C3%B1and%C3%BA", urlEncode("ñandú"))
        assertEquals("Movie.Name_2024-(x).mkv~*!'", urlEncode("Movie.Name_2024-(x).mkv~*!'"))
    }

    @Test
    fun memoryStoreBehavesLikePreferences() {
        val store = MemoryStore()
        assertEquals("es", store.getString("audio", "es"))
        store.edit().putString("audio", "en").putInt("size", 2).putBoolean("on", true).apply()
        assertEquals("en", store.getString("audio", "es"))
        assertEquals(2, store.getInt("size", 1))
        assertTrue(store.getBoolean("on", false))
        store.edit().remove("audio").apply()
        assertFalse(store.contains("audio"))
    }
}

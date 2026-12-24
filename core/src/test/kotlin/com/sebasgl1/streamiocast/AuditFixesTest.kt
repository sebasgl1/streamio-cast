package com.sebasgl1.streamiocast

import com.sebasgl1.streamiocast.data.Addon
import com.sebasgl1.streamiocast.data.AddonRepository
import com.sebasgl1.streamiocast.data.AppJson
import com.sebasgl1.streamiocast.data.Manifest
import com.sebasgl1.streamiocast.data.detectLanguages
import com.sebasgl1.streamiocast.history.SavedStream
import com.sebasgl1.streamiocast.history.WatchEntry
import com.sebasgl1.streamiocast.history.WatchHistory
import com.sebasgl1.streamiocast.history.WatchTarget
import com.sebasgl1.streamiocast.history.continueWatching
import com.sebasgl1.streamiocast.history.finished
import com.sebasgl1.streamiocast.history.resumePosition
import com.sebasgl1.streamiocast.history.withProgress
import com.sebasgl1.streamiocast.platform.KeyValueStore
import com.sebasgl1.streamiocast.platform.verifySha256
import com.sebasgl1.streamiocast.torrent.pickFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Los errores de la auditoría de diciembre de 2026: que no vuelvan. */
class AuditFixesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val target = WatchTarget("tt1:1:1", "tt1", "series", "Serie", season = 1, episode = 1, episodeTitle = "Piloto")
    private val hour = 3_600_000L

    @Test
    fun syncKeepsTheRememberedStream() {
        val history = WatchHistory(folder.root)
        history.update(target) { it.copy(positionMs = 600_000, durationMs = hour, lastStream = SavedStream(infoHash = "abc")) }
        val remote = WatchEntry(
            target = target.copy(episodeTitle = null),
            positionMs = 700_000,
            updatedAt = System.currentTimeMillis() + 60_000,
        )
        history.mergeRemote(listOf(remote))
        val merged = history.get("tt1:1:1")!!
        assertEquals(700_000L, merged.positionMs)
        assertEquals("abc", merged.lastStream?.infoHash)
        assertEquals("Piloto", merged.target.episodeTitle)
        assertEquals(hour, merged.durationMs)
    }

    @Test
    fun rewatchingCanBeResumedAndKeepsTheMark() {
        val seen = WatchEntry(target).withProgress(3_500_000, hour)
        assertTrue(seen.watched && seen.finished)
        assertNull(resumePosition(seen))

        // Volver un poco atrás en los créditos no es empezar de nuevo.
        assertNull(resumePosition(seen.withProgress(3_000_000, hour)))

        val again = seen.withProgress(600_000, hour)
        assertTrue(again.watched)
        assertFalse(again.finished) // a Stremio no se le dice que pase al siguiente
        assertEquals(600_000L, resumePosition(again))
        assertEquals(1, continueWatching(listOf(again)).size)
        // Sigue contando al pasar de la mitad, y al terminar vuelve a quedar visto.
        assertEquals(2_500_000L, resumePosition(again.withProgress(2_500_000, hour)))
        assertTrue(again.withProgress(3_500_000, hour).finished)
    }

    @Test
    fun damagedHistoryUsesTheBackup() = runBlocking {
        val first = WatchHistory(folder.root)
        first.update(target) { it.copy(positionMs = 600_000) }
        first.flush()
        WatchHistory(folder.root) // al abrir la app se hace la copia
        File(folder.root, "seguimiento.json").writeText("[{\"target\":")
        assertEquals(600_000L, WatchHistory(folder.root).get("tt1:1:1")?.positionMs)
    }

    @Test
    fun oldHistoryFilesStillOpen() {
        File(folder.root, "seguimiento.json").writeText(
            """[{"target":{"videoId":"m","metaId":"m","type":"movie","name":"P"},"positionMs":50000,"campoViejo":1}]""",
        )
        assertEquals(50_000L, WatchHistory(folder.root).get("m")?.positionMs)
    }

    @Test
    fun seasonPackPicksTheEpisode() {
        val names = listOf("Serie.S01E01.mkv", "Serie.S01E02.mkv", "Serie.S01E12.mkv", "Extras.mkv")
        val sizes = listOf(10L, 11L, 12L, 99L)
        assertEquals(1, pickFile(names, sizes, null, null, 1, 2))
        assertEquals(0, pickFile(names, sizes, null, null, 1, 1))
        assertEquals(0, pickFile(listOf("serie 1x02.mkv", "serie 11x02.mkv"), listOf(1L, 2L), null, null, 1, 2))
        assertEquals(3, pickFile(names, sizes, null, null, 2, 2)) // no está: el más grande, como antes
        assertEquals(2, pickFile(names, sizes, 2, null, 1, 2)) // manda lo que dice el addon
    }

    @Test
    fun languageFalsePositives() {
        assertTrue(detectLanguages("Pelicula subtitulada por Juan 1080p").isEmpty())
        assertEquals(setOf("pt"), detectLanguages("Movie.2020.POR.1080p"))
        assertTrue(detectLanguages("Movie 2020 1080p Multi Subs").isEmpty())
        assertTrue(detectLanguages("Movie 2020 MULTI-SUB").isEmpty())
        assertEquals(setOf("multi"), detectLanguages("Movie.2020.MULTi.1080p"))
        assertEquals(setOf("multi"), detectLanguages("Movie 2020 multi audio"))
        assertEquals(setOf("multi"), detectLanguages("Movie 2020 MultiAudio"))
    }

    @Test
    fun logoutKeepsManualAddons() {
        fun addon(url: String) = Addon(url, Manifest(id = url, name = url))
        val list = listOf(addon(AddonRepository.CINEMETA_URL), addon("https://cuenta/manifest.json"), addon("https://mio/manifest.json"))
        val raw = AppJson.encodeToString(ListSerializer(Addon.serializer()), list)
        val store = MemoryStore(mutableMapOf("addons" to raw, "authKey" to "k", "accountAddons" to "https://cuenta/manifest.json"))
        val repo = AddonRepository(store)
        repo.logout()
        assertEquals(listOf(AddonRepository.CINEMETA_URL, "https://mio/manifest.json"), repo.addons.value.map { it.transportUrl })
        assertNull(repo.authKey)
    }

    @Test
    fun downloadsAreVerified() {
        val f = folder.newFile().apply { writeText("abc") }
        verifySha256(f, "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD")
        assertTrue(runCatching { verifySha256(f, "00") }.exceptionOrNull() is IOException)
    }

    private class MemoryStore(private val map: MutableMap<String, String>) : KeyValueStore {
        override fun getString(key: String, default: String?) = map[key] ?: default
        override fun getInt(key: String, default: Int) = map[key]?.toInt() ?: default
        override fun getLong(key: String, default: Long) = map[key]?.toLong() ?: default
        override fun getBoolean(key: String, default: Boolean) = map[key]?.toBoolean() ?: default
        override fun contains(key: String) = key in map
        override fun edit() = object : KeyValueStore.Editor {
            override fun putString(key: String, value: String?) = apply { if (value == null) map.remove(key) else map[key] = value }
            override fun putInt(key: String, value: Int) = putString(key, value.toString())
            override fun putLong(key: String, value: Long) = putString(key, value.toString())
            override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
            override fun remove(key: String) = apply { map.remove(key) }
            override fun apply() = Unit
        }
    }
}

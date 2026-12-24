package com.sebasgl1.streamiocast

import com.sebasgl1.streamiocast.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    private val sample = """
        {"tag_name":"v0.1.57","body":"- Doble toque\n- Ventana flotante","assets":[
          {"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":10},
          {"name":"Streamio-Cast.apk","browser_download_url":"https://github.com/a/b/releases/download/v0.1.57/Streamio-Cast.apk","size":33554432}
        ]}
    """.trimIndent()

    @Test
    fun readsTheReleaseAndPicksTheApk() {
        val info = Updater.parseRelease(sample)
        assertEquals(57, info.build)
        assertEquals("v0.1.57", info.tag)
        assertTrue(info.apkUrl.endsWith("/Streamio-Cast.apk"))
        assertEquals(33554432L, info.sizeBytes)
        assertEquals("- Doble toque\n- Ventana flotante", info.notes)
    }

    @Test
    fun readsTheChecksumWhenGithubSendsIt() {
        assertNull(Updater.parseRelease(sample).sha256)
        val withDigest = sample.replace("\"size\":33554432", "\"size\":33554432,\"digest\":\"sha256:abc123\"")
        assertEquals("abc123", Updater.parseRelease(withDigest).sha256)
    }

    @Test
    fun emptyNotesStayEmpty() {
        val info = Updater.parseRelease(sample.replace("\"body\":\"- Doble toque\\n- Ventana flotante\"", "\"body\":null"))
        assertEquals("", info.notes)
    }

    @Test
    fun tagNumbers() {
        assertEquals(57, Updater.buildOfTag("v0.1.57"))
        assertEquals(3, Updater.buildOfTag(" v1.2.3 "))
        assertNull(Updater.buildOfTag("ffmpeg-libs-6.1.7"))
        assertNull(Updater.buildOfTag("v0.1"))
    }

    @Test
    fun onlyNewerBuildsAreOffered() {
        val info = Updater.parseRelease(sample)
        assertTrue(Updater.isNewer(info, current = 56))
        assertFalse(Updater.isNewer(info, current = 57))
        assertFalse(Updater.isNewer(info, current = 60))
        // Compilada a mano (sin número): nunca se ofrece instalar encima.
        assertFalse(Updater.isNewer(info, current = 0))
    }
}

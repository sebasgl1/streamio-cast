package com.sebasgl1.streamiocast.desktop

import com.sebasgl1.streamiocast.desktop.platform.AppDirs
import java.io.File

/**
 * libtorrent4j trae su DLL dentro de un .jar; Java no puede cargarla desde ahí. Se copia a la
 * carpeta de la app y se le dice a libtorrent4j dónde está (propiedad "libtorrent4j.jni.path").
 */
object NativeLibs {
    private val candidates = listOf(
        "lib/x86_64/libtorrent4j.dll",
        "lib/amd64/libtorrent4j.dll",
        "lib/x64/libtorrent4j.dll",
        "lib/libtorrent4j.dll",
    )

    @Synchronized
    fun prepareLibtorrent() {
        if (System.getProperty("libtorrent4j.jni.path") != null) return
        // Copia que el workflow deja junto a la app (por si el .jar cambia de estructura).
        File(AppDirs.bundled, "libtorrent4j.dll").takeIf { it.isFile }?.let {
            System.setProperty("libtorrent4j.jni.path", it.absolutePath)
            return
        }
        val loader = NativeLibs::class.java.classLoader
        for (path in candidates) {
            val input = loader.getResourceAsStream(path) ?: continue
            val dir = File(AppDirs.data, "native").apply { mkdirs() }
            val out = File(dir, "libtorrent4j.dll")
            input.use { src ->
                val tmp = File(dir, "libtorrent4j.dll.tmp")
                tmp.outputStream().use { src.copyTo(it) }
                // Si la DLL ya está cargada por otra instancia de la app, se deja la que hay.
                if (!out.exists() || out.length() != tmp.length()) {
                    out.delete()
                    tmp.renameTo(out)
                } else {
                    tmp.delete()
                }
            }
            System.setProperty("libtorrent4j.jni.path", out.absolutePath)
            return
        }
    }
}

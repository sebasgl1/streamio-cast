package com.sebasgl1.streamiocast.desktop.platform

import java.io.File

/** Carpetas de la app en el PC. */
object AppDirs {
    /** %LOCALAPPDATA%\StreamioCast (o ~/.streamio-cast fuera de Windows, para probar). */
    val data: File by lazy {
        val local = System.getenv("LOCALAPPDATA")
        val dir = if (local != null) File(local, "StreamioCast") else File(System.getProperty("user.home"), ".streamio-cast")
        dir.apply { mkdirs() }
    }

    /** Lo que se puede borrar sin perder nada: torrents en curso, subtítulos bajados, sesiones. */
    val cache: File get() = File(data, "cache").apply { mkdirs() }

    /**
     * Los archivos que vienen con la app (mpv y su configuración). Instalada, Compose los deja en
     * la carpeta que dice "compose.application.resources.dir"; al probar desde el código, en
     * desktop/resources/windows.
     */
    val bundled: File by lazy {
        System.getProperty("compose.application.resources.dir")?.let { File(it) }
            ?: File("desktop/resources/windows").takeIf { it.isDirectory }
            ?: File("resources/windows")
    }

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("windows")
}

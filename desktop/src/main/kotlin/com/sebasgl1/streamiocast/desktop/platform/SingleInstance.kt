package com.sebasgl1.streamiocast.desktop.platform

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

/** Una sola ventana de la app a la vez. */
object SingleInstance {
    private var lock: FileLock? = null
    private val showRequest = File(AppDirs.data, "mostrar.pedido")

    /** true = esta es la única. false = ya había una abierta (y se le pidió que se muestre). */
    fun acquire(): Boolean {
        val result = runCatching {
            // El candado lo suelta Windows solo, aunque la app se cierre mal.
            RandomAccessFile(File(AppDirs.data, "app.lock"), "rw").channel.tryLock()
        }
        // Si no se pudo ni probar (carpeta sin permisos…), mejor abrir que quedarse sin app.
        if (result.isFailure) return true
        lock = result.getOrNull()
        if (lock == null) {
            runCatching { showRequest.writeText("1") }
            return false
        }
        showRequest.delete()
        return true
    }

    fun takeShowRequest(): Boolean = showRequest.isFile && showRequest.delete()
}

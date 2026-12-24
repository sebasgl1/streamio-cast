package com.sebasgl1.streamiocast.platform

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Pone [from] en el lugar de [to] de una sola vez: si la app se cierra a mitad, queda el archivo
 * viejo o el nuevo, nunca uno a medias. (En Windows, File.renameTo no reemplaza un archivo que existe.)
 */
fun replaceFile(from: File, to: File) {
    runCatching {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }.getOrElse {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Comprueba que lo bajado es exactamente lo publicado (ni dañado ni cambiado por el camino). */
fun verifySha256(file: File, expected: String) {
    if (!sha256Of(file).equals(expected, ignoreCase = true)) {
        throw IOException("el archivo bajado no coincide con el original; inténtalo de nuevo")
    }
}

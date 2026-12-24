package com.sebasgl1.streamiocast.transcode

import android.content.Context
import com.sebasgl1.streamiocast.update.FileDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * El conversor (FFmpeg) no viene dentro del APK: ocupa unos 26 MB (12 MB al bajarlo) y solo hace falta al convertir.
 * Se baja una sola vez desde los Releases del repo y se carga desde la carpeta privada de la app.
 *
 * FFmpegKit carga sus librerías con System.loadLibrary (que solo busca dentro del APK). Con la
 * propiedad "enable.ffmpeg.kit.test.mode" se salta esa carga: las cargamos nosotros con
 * System.load, en orden de dependencias, antes de usar cualquier clase de FFmpegKit.
 */
object FfmpegLibs {
    /** Debe coincidir con la versión de FFmpegKit del build.gradle y con el workflow. */
    const val VERSION = "6.1.7"
    private const val URL =
        "https://github.com/sebasgl1/streamio-cast/releases/download/ffmpeg-libs-$VERSION/ffmpeg-arm64-v8a.zip"

    /** Huella del paquete publicado. Si cambias VERSION, cámbiala también (sale en el release). */
    private const val SHA256 = "cbeb3bf2b0a24fd1918b8d3c3d1f34fcf10eec199f9e92cc92817979dccf2766"

    /** Tamaño aproximado, para avisar antes de bajarlo. */
    const val APPROX_MB = 12

    @Volatile
    private var loaded: Result<Unit>? = null

    private fun dir(context: Context) = File(context.noBackupFilesDir, "ffmpeg-$VERSION")

    private fun marker(context: Context) = File(dir(context), "libs.txt")

    fun isInstalled(context: Context): Boolean = marker(context).isFile

    fun sizeBytes(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** Baja y descomprime el conversor. [onProgress] de 0 a 100. */
    suspend fun install(context: Context, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val target = dir(context)
        val zip = File(context.cacheDir, "ffmpeg-$VERSION.zip")
        try {
            FileDownload.fetch(URL, zip, onProgress, SHA256)
            target.deleteRecursively()
            target.mkdirs()
            var order: String? = null
            ZipInputStream(zip.inputStream().buffered()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val name = File(entry.name).name
                    if (entry.isDirectory) continue
                    when {
                        name == "libs.txt" -> order = input.readBytes().decodeToString()
                        name.startsWith("lib") && name.endsWith(".so") -> {
                            val out = File(target, name)
                            out.outputStream().use { input.copyTo(it) }
                            // Solo lectura: Android pide que el código que se carga no se pueda modificar.
                            out.setReadOnly()
                        }
                    }
                }
            }
            val list = order?.trim() ?: throw IOException("el paquete del conversor está incompleto")
            // El marcador se escribe al final: si algo falló antes, se vuelve a bajar.
            marker(context).writeText(list)
        } catch (e: Exception) {
            target.deleteRecursively()
            throw e
        } finally {
            zip.delete()
        }
    }

    fun uninstall(context: Context) {
        dir(context).deleteRecursively()
    }

    /** Carga las librerías (una sola vez por proceso). Llamar antes de usar FFmpegKit. */
    @Synchronized
    fun load(context: Context): Result<Unit> {
        loaded?.let { if (it.isSuccess) return it }
        val result = runCatching {
            val folder = dir(context)
            val names = marker(context).readLines().map { it.trim() }.filter { it.isNotEmpty() }
            if (names.isEmpty()) throw IOException("el conversor no está instalado")
            System.setProperty("enable.ffmpeg.kit.test.mode", "true")
            for (name in names) System.load(File(folder, "lib$name.so").absolutePath)
            // En "modo prueba" FFmpegKit no conecta sus avisos (avance, errores): se conectan aquí.
            com.arthenica.ffmpegkit.FFmpegKitConfig.enableRedirection()
        }
        loaded = result
        return result
    }
}

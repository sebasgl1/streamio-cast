package com.sebasgl1.streamiocast.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import com.sebasgl1.streamiocast.platform.verifySha256

/** Baja un archivo grande (APK, conversor) a [dest] avisando el avance de 0 a 100. */
object FileDownload {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun fetch(url: String, dest: File, onProgress: (Int) -> Unit, sha256: String? = null) = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val temp = File(dest.path + ".part")
        val request = Request.Builder().url(url).header("User-Agent", "StreamioCast").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("el servidor respondió ${response.code}")
            val body = response.body ?: throw IOException("respuesta vacía")
            val total = body.contentLength()
            var done = 0L
            var lastPct = -1
            body.byteStream().use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("la descarga quedó incompleta")
        }
        if (sha256 != null) {
            runCatching { verifySha256(temp, sha256) }.onFailure {
                temp.delete()
                throw it
            }
        }
        dest.delete()
        if (!temp.renameTo(dest)) throw IOException("no se pudo guardar el archivo")
    }
}

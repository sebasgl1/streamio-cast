package com.sebasgl1.streamiocast.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.sebasgl1.streamiocast.BuildConfig
import com.sebasgl1.streamiocast.data.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Una versión publicada en los Releases del repo. */
data class UpdateInfo(
    val build: Int,
    val tag: String,
    val apkUrl: String,
    val sizeBytes: Long,
    /** Lo que trae (los cambios de esa compilación). */
    val notes: String,
    /** Huella SHA-256 que publica GitHub, para comprobar lo bajado (null si no la trae). */
    val sha256: String? = null,
)

/**
 * Busca versiones nuevas en los Releases de GitHub (sebasgl1/streamio-cast) y las instala con un
 * toque. Cada compilación lleva su número (el de la corrida de GitHub Actions, "v0.1.N").
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/sebasgl1/streamio-cast/releases/latest"
    private val TAG_NUMBER = Regex("""v\d+\.\d+\.(\d+)""")

    /** Número de esta compilación (0 = compilada a mano, sin número: no se compara). */
    val currentBuild: Int get() = BuildConfig.BUILD_NUMBER

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** La última versión publicada, o null si no se pudo saber. */
    suspend fun latest(): UpdateInfo = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "StreamioCast")
            .build()
        val text = client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub respondió ${r.code}")
            r.body?.string() ?: throw IOException("respuesta vacía")
        }
        parseRelease(text)
    }

    /** Lee la respuesta de GitHub ("releases/latest"). */
    fun parseRelease(text: String): UpdateInfo {
        val json = AppJson.parseToJsonElement(text).jsonObject
        val tag = json["tag_name"]?.jsonPrimitive?.content ?: throw IOException("sin versión")
        val build = buildOfTag(tag) ?: throw IOException("versión sin número: $tag")
        val asset = json["assets"]?.jsonArray?.map { it.jsonObject }
            ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
            ?: throw IOException("la versión $tag no trae APK")
        return UpdateInfo(
            build = build,
            tag = tag,
            apkUrl = asset["browser_download_url"]?.jsonPrimitive?.content ?: throw IOException("APK sin enlace"),
            sizeBytes = asset["size"]?.jsonPrimitive?.long ?: 0L,
            notes = json["body"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(),
            sha256 = asset["digest"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

    /** "v0.1.57" → 57. */
    fun buildOfTag(tag: String): Int? = TAG_NUMBER.matchEntire(tag.trim())?.groupValues?.get(1)?.toIntOrNull()

    /** ¿Es más nueva que la instalada? */
    fun isNewer(info: UpdateInfo, current: Int = currentBuild): Boolean = current in 1 until info.build

    fun apkFile(context: Context) = File(File(context.cacheDir, "updates"), "Streamio-Cast.apk")

    suspend fun download(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit): File {
        val file = apkFile(context)
        FileDownload.fetch(info.apkUrl, file, onProgress, info.sha256)
        return file
    }

    /** Android pide permiso para que una app instale otras ("instalar apps desconocidas"). */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Abre el instalador de Android con el APK bajado (se instala encima, sin perder nada). */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

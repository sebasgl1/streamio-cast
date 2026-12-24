package com.sebasgl1.streamiocast.desktop.player

import com.sebasgl1.streamiocast.data.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import com.sebasgl1.streamiocast.platform.verifySha256

/**
 * Fluidez con IA (RIFE), gratis: VapourSynth portátil + el filtro RIFE (ncnn/Vulkan, de GitHub) +
 * sus modelos. No va dentro del instalador: el workflow lo arma una vez y lo publica en los
 * Releases del repo, y la app lo baja la primera vez que eliges "IA (RIFE)".
 */
class RifePack(dataDir: File) {
    private val dir = File(dataDir, "rife-$VERSION")
    private val manifest = File(dir, "pack.json")

    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Installing : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    init {
        // Paquetes de versiones anteriores (el 1 venía sin el núcleo de VapourSynth).
        dataDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("rife-") && it != dir }?.forEach { it.deleteRecursively() }
    }

    private val _state = MutableStateFlow(if (manifest.isFile) State.Ready else State.Missing)
    val state: StateFlow<State> = _state

    val isInstalled: Boolean get() = manifest.isFile

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val installing = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun install() = withContext(Dispatchers.IO) {
        // Un segundo toque mientras ya se está bajando no hace nada.
        if (!installing.compareAndSet(false, true)) return@withContext
        val zip = File(dir.parentFile, "rife-$VERSION.zip.part")
        try {
            _state.value = State.Downloading(0)
            download(zip)
            verifySha256(zip, SHA256)
            _state.value = State.Installing
            dir.deleteRecursively()
            dir.mkdirs()
            unzip(zip, dir)
            if (!manifest.isFile) throw IOException("el paquete está incompleto")
            _state.value = State.Ready
        } catch (e: Exception) {
            dir.deleteRecursively()
            _state.value = if (e is kotlinx.coroutines.CancellationException) State.Missing else State.Failed(e.message ?: "error desconocido")
            if (e is kotlinx.coroutines.CancellationException) throw e
        } finally {
            installing.set(false)
            zip.delete()
        }
    }

    fun uninstall() {
        dir.deleteRecursively()
        _state.value = State.Missing
    }

    private suspend fun download(dest: File) {
        dest.parentFile?.mkdirs()
        val request = Request.Builder().url(URL).header("User-Agent", "StreamioCast").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub respondió ${response.code}")
            val body = response.body ?: throw IOException("respuesta vacía")
            val total = body.contentLength()
            var done = 0L
            var last = -1
            body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) {
                                last = pct
                                _state.value = State.Downloading(pct)
                            }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("la descarga quedó incompleta")
        }
    }

    private fun unzip(zip: File, target: File) {
        val root = target.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val out = File(target, entry.name).canonicalFile
                // Nada fuera de la carpeta del paquete.
                if (!out.path.startsWith(root.path)) continue
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    private fun manifestValue(key: String): String? = runCatching {
        (AppJson.parseToJsonElement(manifest.readText()).jsonObject[key] as? JsonPrimitive)?.contentOrNull
    }.getOrNull()

    /** Carpeta de VapourSynth (va en el PATH de mpv para que encuentre VSScript.dll). */
    val vapourSynthDir: File get() = File(dir, manifestValue("vsDir") ?: "vs")

    private val pluginFile: File get() = File(dir, manifestValue("plugin") ?: "rife/librife.dll")

    private val modelsDir: File get() = File(dir, manifestValue("modelsDir") ?: "rife/models")

    /** El modelo a usar: el más nuevo de los conocidos que traiga el paquete ([lite] = más liviano). */
    fun pickModel(lite: Boolean = false): File? {
        val models = modelsDir.listFiles()?.filter { it.isDirectory } ?: return null
        for (name in if (lite) LITE_MODELS else PREFERRED_MODELS) models.firstOrNull { it.name == name }?.let { return it }
        return models.filter { it.name.startsWith("rife-v4") }.maxByOrNull { it.name } ?: models.firstOrNull()
    }

    /** Escribe el script de VapourSynth que mpv usa para duplicar los cuadros. */
    fun writeScript(sessionDir: File, lite: Boolean = false): File {
        val model = pickModel(lite) ?: throw IOException("el paquete no trae modelos de RIFE")
        val script = File(sessionDir, "rife.vpy")
        script.writeText(
            """
            |# Fluidez con IA: RIFE duplica los cuadros (24 → 48 fps, 30 → 60 fps).
            |import vapoursynth as vs
            |core = vs.core
            |core.std.LoadPlugin(r"${pluginFile.absolutePath}")
            |
            |clip = video_in
            |# Los vídeos que ya van a 48-60 cuadros no se duplican: gastan mucho y no se nota.
            |fast = float(globals().get("container_fps") or 0) > 45
            |if fast:
            |    clip.set_output()
            |
            |hdr = clip.format.bits_per_sample > 8 and clip.width >= 3200
            |matrix = "2020ncl" if hdr else ("709" if clip.height >= 600 else "170m")
            |
            |# En los cortes de escena no se inventa un cuadro (saldría una mezcla de las dos escenas).
            |sc = False
            |try:
            |    if not fast:
            |        follow = core.std.Trim(clip, first=1)
            |        small = dict(width=160, height=90, format=vs.GRAY8)
            |        diff = core.std.PlaneStats(core.resize.Bilinear(clip, **small), core.resize.Bilinear(follow, **small))
            |        def mark(n, f):
            |            out = f[0].copy()
            |            out.props["_SceneChangeNext"] = 1 if f[1].props["PlaneStatsDiff"] > 0.12 else 0
            |            return out
            |        clip = core.std.ModifyFrame(clip, [clip, diff], mark)
            |        sc = True
            |except Exception:
            |    pass
            |
            |if not fast:
            |    # RIFE solo acepta RGB de 32 bits.
            |    rgb = core.resize.Bicubic(clip, format=vs.RGBS, matrix_in_s=matrix)
            |    smooth = core.rife.RIFE(rgb, model_path=r"${model.absolutePath}", factor_num=2, factor_den=1, gpu_thread=2, sc=sc)
            |    fmt = vs.YUV420P10 if clip.format.bits_per_sample > 8 else vs.YUV420P8
            |    smooth = core.resize.Bicubic(smooth, format=fmt, matrix_s=matrix)
            |    smooth.set_output()
            """.trimMargin(),
        )
        return script
    }

    companion object {
        /** Sube este número (y el del workflow) si cambia el contenido del paquete. */
        const val VERSION = 2
        const val URL = "https://github.com/sebasgl1/streamio-cast/releases/download/rife-pack-$VERSION/rife-pack-win64.zip"

        /** La huella del paquete publicado: si lo bajado no coincide, no se instala. */
        const val SHA256 = "4f2931e6e075fa48473ec3d2dd290686fb0d638955e89a2366e5366ab4cee9d6"

        /** Del más nuevo al más viejo (los nombres de carpeta del filtro RIFE ncnn). */
        val PREFERRED_MODELS = listOf(
            "rife-v4.26_ensembleFalse", "rife-v4.25_ensembleFalse", "rife-v4.22_ensembleFalse",
            "rife-v4.18_ensembleFalse", "rife-v4.6_ensembleFalse",
        )

        /** Más livianos (para la RTX 3070 o vídeos pesados). */
        val LITE_MODELS = listOf("rife-v4.22_lite_ensembleFalse", "rife-v4.25-lite_ensembleFalse", "rife-v4.6_ensembleFalse")
    }
}

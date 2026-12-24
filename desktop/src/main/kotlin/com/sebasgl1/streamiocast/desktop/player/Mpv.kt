package com.sebasgl1.streamiocast.desktop.player

import com.sebasgl1.streamiocast.data.AppJson
import com.sebasgl1.streamiocast.desktop.platform.AppDirs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import java.io.File
import java.io.IOException
import com.sebasgl1.streamiocast.platform.replaceFile

/** Un subtítulo de internet ya bajado, listo para mpv. */
data class SessionSub(val file: File, val title: String, val lang: String?, val select: Boolean, val url: String)

/** Lo que el script de mpv (streamio.lua) necesita saber de cada vídeo. */
data class MpvSession(
    val title: String,
    val subs: List<SessionSub>,
    /** Si el audio sale en este idioma, se apagan los subtítulos (salvo uno elegido antes). */
    val autoSubsUnlessAudio: String?,
    /** Subtítulo del archivo elegido antes (por idioma). */
    val embeddedSubLang: String?,
    val subsOff: Boolean,
    val vsr: Boolean,
    val hdrDisplay: Boolean,
    val rtxHdr: Boolean,
    val smooth: String,
    /** Fluidez IA + Super Resolution (experimental). */
    val aiVsr: Boolean = false,
    /** El nombre del stream dice HDR / Dolby Vision (RTX no debe tocarlo). */
    val sourceHdr: Boolean = false,
    /** Es un episodio: el reproductor muestra el botón "Siguiente episodio". */
    val series: Boolean = false,
    /** Distingue cada vídeo: el estado que manda mpv dice de cuál es. */
    val id: String = java.util.UUID.randomUUID().toString(),
) {
    fun toJson(statusFile: File, commandFile: File): String = buildJsonObject {
        put("id", id)
        put("title", title)
        putJsonArray("subs") {
            for (s in subs) addJsonObject {
                put("file", s.file.absolutePath)
                put("title", s.title)
                s.lang?.let { put("lang", it) }
                put("select", s.select)
            }
        }
        autoSubsUnlessAudio?.let { put("autoSubsUnlessAudio", it) }
        embeddedSubLang?.let { put("embeddedSubLang", it) }
        put("subsOff", subsOff)
        put("vsr", vsr)
        put("hdrDisplay", hdrDisplay)
        put("rtxHdr", rtxHdr)
        put("smooth", smooth)
        put("aiVsr", aiVsr)
        put("sourceHdr", sourceHdr)
        put("series", series)
        put("statusFile", statusFile.absolutePath)
        put("commandFile", commandFile.absolutePath)
    }.toString()
}

/** Lo que mpv cuenta cada segundo. */
data class MpvStatus(
    val positionMs: Long,
    val durationMs: Long,
    val paused: Boolean,
    val ended: Boolean,
    val quit: Boolean,
    val wantNext: Boolean,
    val path: String?,
    val subOff: Boolean,
    val subLang: String?,
    val subExternal: Boolean,
    val subFile: String?,
    val audioLang: String?,
    val cacheSec: Double,
    val notes: List<String>,
    /** De qué vídeo es este estado ([MpvSession.id]). */
    val session: String? = null,
    /** El vídeo aún no abre: la posición no vale. */
    val loading: Boolean = false,
) {
    companion object {
        fun parse(text: String): MpvStatus? = runCatching {
            val o = AppJson.parseToJsonElement(text).jsonObject
            fun num(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            fun bool(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull ?: false
            fun str(obj: JsonObject?, k: String) = (obj?.get(k) as? JsonPrimitive)?.contentOrNull
            val sub = o["sub"] as? JsonObject
            val notes = when (val n = o["notes"]) {
                is JsonObject -> n.values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonArray -> n.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                else -> emptyList()
            }
            MpvStatus(
                positionMs = (num("pos") * 1000).toLong(),
                durationMs = (num("duration") * 1000).toLong(),
                paused = bool("paused"),
                ended = bool("ended"),
                quit = bool("quit"),
                wantNext = bool("want_next"),
                path = str(o, "path"),
                subOff = (sub?.get("off") as? JsonPrimitive)?.booleanOrNull ?: (sub == null),
                subLang = str(sub, "lang"),
                subExternal = (sub?.get("external") as? JsonPrimitive)?.booleanOrNull ?: false,
                subFile = str(sub, "file"),
                audioLang = str(o, "audio_lang"),
                cacheSec = num("cache_sec"),
                notes = notes,
                session = str(o, "session"),
                loading = bool("loading"),
            )
        }.getOrNull()
    }
}

/** Una ventana de mpv abierta por la app. */
class MpvProcess private constructor(
    private val process: Process,
    val dir: File,
    private val statusFile: File,
    private val commandFile: File,
) {
    private var seq = 0

    /** Las últimas órdenes: mpv las lee cada medio segundo y así no se pierde ninguna. */
    private val recent = ArrayDeque<JsonObject>()

    val isAlive: Boolean get() = process.isAlive

    /** Con qué código terminó mpv (null si sigue abierto). 0 = lo cerraste tú. */
    val exitCode: Int? get() = if (process.isAlive) null else process.exitValue()

    val logFile: File get() = File(dir, "mpv.log")

    fun readStatus(): MpvStatus? = runCatching { statusFile.takeIf { it.isFile }?.readText() }.getOrNull()?.let { MpvStatus.parse(it) }

    /** Siguiente episodio en la misma ventana. */
    fun load(url: String, session: MpvSession, startMs: Long) {
        val sessionFile = File(dir, "session-${System.nanoTime()}.json")
        sessionFile.writeText(session.toJson(statusFile, commandFile))
        send(buildJsonObject {
            put("action", "load")
            put("url", url)
            put("session", sessionFile.absolutePath)
            put("start", startMs / 1000.0)
        })
    }

    /** Subtítulos que terminaron de bajar con el vídeo ya abierto. */
    fun addSubtitles(session: MpvSession) {
        val sessionFile = File(dir, "session-${System.nanoTime()}.json")
        sessionFile.writeText(session.toJson(statusFile, commandFile))
        send(buildJsonObject {
            put("action", "subs")
            put("session", sessionFile.absolutePath)
        })
    }

    fun osd(text: String, seconds: Int = 4) = send(buildJsonObject {
        put("action", "osd")
        put("text", text)
        put("seconds", seconds)
    })

    fun quit() {
        send(buildJsonObject { put("action", "quit") })
        // Si no responde (colgado), se cierra a la fuerza.
        Thread {
            runCatching { Thread.sleep(2_500) }
            if (process.isAlive) process.destroy()
        }.apply { isDaemon = true }.start()
    }

    fun kill() {
        runCatching { process.destroy() }
    }

    @Synchronized
    private fun send(command: JsonObject) {
        seq++
        recent.addLast(JsonObject(command + ("seq" to JsonPrimitive(seq))))
        while (recent.size > 8) recent.removeFirst()
        val text = buildJsonObject { put("commands", JsonArray(recent.toList())) }.toString()
        val tmp = File(commandFile.path + ".tmp")
        // mpv puede tener el archivo abierto justo ahora (Windows no deja reemplazarlo): se reintenta.
        for (attempt in 1..10) {
            val done = runCatching {
                tmp.writeText(text)
                replaceFile(tmp, commandFile)
            }.isSuccess
            if (done) return
            Thread.sleep(30)
        }
    }

    companion object {
        val executable: File get() = File(AppDirs.bundled, "mpv/mpv.exe")

        fun isAvailable(): Boolean = executable.isFile

        /**
         * Abre mpv con [url]. [extraArgs]: opciones de este vídeo (inicio, idiomas, fluidez…).
         * [extraPath]: carpetas que se agregan al PATH (VapourSynth para la fluidez IA).
         */
        fun launch(
            url: String,
            session: MpvSession,
            extraArgs: List<String>,
            extraPath: List<File> = emptyList(),
        ): MpvProcess {
            val exe = executable
            if (!exe.isFile) throw IOException("No encontré el reproductor (mpv) en ${exe.parentFile}. Reinstala la app.")
            val dir = File(AppDirs.cache, "sesiones/${System.currentTimeMillis()}").apply { mkdirs() }
            val statusFile = File(dir, "estado.json")
            val commandFile = File(dir, "orden.json")
            val sessionFile = File(dir, "session.json")
            sessionFile.writeText(session.toJson(statusFile, commandFile))

            val args = buildList {
                add(exe.absolutePath)
                add("--log-file=${File(dir, "mpv.log").absolutePath}")
                add("--force-media-title=${session.title}")
                addAll(extraArgs)
                add("--")
                add(url)
            }
            val pb = ProcessBuilder(args)
                .directory(exe.parentFile)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
            pb.environment()["STREAMIO_SESSION"] = sessionFile.absolutePath
            if (extraPath.isNotEmpty()) {
                val key = pb.environment().keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
                val current = pb.environment()[key].orEmpty()
                pb.environment()[key] = (extraPath.map { it.absolutePath } + current).joinToString(File.pathSeparator)
            }
            return MpvProcess(pb.start(), dir, statusFile, commandFile)
        }

        /** Borra las carpetas de sesiones viejas (subtítulos bajados, registros). */
        fun cleanOldSessions(keep: Int = 5) {
            val root = File(AppDirs.cache, "sesiones")
            val dirs = root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name } ?: return
            dirs.drop(keep).forEach { it.deleteRecursively() }
        }
    }
}

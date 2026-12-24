package com.sebasgl1.streamiocast.desktop.player

import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.PlaybackPrefs
import com.sebasgl1.streamiocast.data.ProgressInput
import com.sebasgl1.streamiocast.data.StreamFilter
import com.sebasgl1.streamiocast.desktop.DesktopApp
import com.sebasgl1.streamiocast.desktop.Smoothness
import com.sebasgl1.streamiocast.desktop.platform.AppDirs
import com.sebasgl1.streamiocast.desktop.ui.pcStreamComparator
import com.sebasgl1.streamiocast.history.SavedSubtitle
import com.sebasgl1.streamiocast.history.WatchTarget
import com.sebasgl1.streamiocast.history.isWatched
import com.sebasgl1.streamiocast.history.resumePosition
import com.sebasgl1.streamiocast.history.watchTargetFor
import com.sebasgl1.streamiocast.player.PlaybackRequest
import com.sebasgl1.streamiocast.player.nextEpisodeVideo
import com.sebasgl1.streamiocast.player.pickNextStream
import com.sebasgl1.streamiocast.player.toPlayback
import com.sebasgl1.streamiocast.player.toSaved
import com.sebasgl1.streamiocast.subtitles.ExternalSubtitle
import com.sebasgl1.streamiocast.subtitles.languageName
import com.sebasgl1.streamiocast.subtitles.normalizeLang
import com.sebasgl1.streamiocast.subtitles.toSrt
import com.sebasgl1.streamiocast.torrent.TorrentRequest
import com.sebasgl1.streamiocast.torrent.TorrentStats
import com.sebasgl1.streamiocast.torrent.TorrentStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.coroutineContext
import com.sebasgl1.streamiocast.history.withProgress
import com.sebasgl1.streamiocast.history.finished
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive

/** Lo que la ventana principal muestra del reproductor. */
sealed interface PlayerState {
    data object Idle : PlayerState
    data class Preparing(val title: String, val message: String, val stats: TorrentStats? = null) : PlayerState
    data class Playing(
        val title: String,
        val stats: TorrentStats?,
        val positionMs: Long,
        val durationMs: Long,
        val paused: Boolean,
        val notes: List<String>,
        val nextUp: String?,
        val logFile: File?,
    ) : PlayerState
    data class Failed(val title: String, val message: String, val logFile: File? = null) : PlayerState
}

/** Nombres de archivo con HDR o Dolby Vision ("DV", "DoVi", "HDR10+", "HLG"…). */
private val HDR_NAME = Regex("""(?i)(?<![a-z0-9])(hdr(10)?\+?|dv|dovi|dolby[ ._-]?vision|hlg)(?![a-z0-9])""")

/** Lo que mpv tiene abierto (o cargando): cambia de una sola vez al pasar de episodio. */
private class Current(val request: PlaybackRequest, val sessionId: String)

/** El vídeo abierto: de dónde sale (torrent o enlace) y cómo limpiarlo al terminar. */
private class OpenMedia(val url: String, val torrent: TorrentStream?, val serverPath: String?)

/**
 * Abre un stream en mpv: prepara el torrent (o el enlace), busca y baja los subtítulos de internet
 * AL MISMO TIEMPO (así ya están al abrir el vídeo), lanza mpv con la configuración de NVIDIA y
 * sigue lo que pasa para guardar dónde vas, sincronizar con Stremio y encadenar episodios.
 */
class PlayerController(private val app: DesktopApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<PlayerState>(PlayerState.Idle)
    val state: StateFlow<PlayerState> = _state

    private var job: Job? = null
    @Volatile private var mpv: MpvProcess? = null
    @Volatile private var media: OpenMedia? = null
    @Volatile private var current: Current? = null
    @Volatile private var meta: MetaItem? = null
    @Volatile private var subsInSession: List<SessionSub> = emptyList()
    @Volatile private var nextTarget: WatchTarget? = null
    private var lastPush = 0L
    private var lastSave = 0L

    /** Pistas que mpv eligió solo al abrir el vídeo: solo se recuerda lo que cambies tú. */
    @Volatile private var baseline: Pair<SavedSubtitle?, String?>? = null

    private val prefs: PlaybackPrefs get() = app.playbackPrefs

    /** Reproduce [req]. [metaItem] (la ficha) sirve para el siguiente episodio; si falta, se pide. */
    fun play(req: PlaybackRequest, metaItem: MetaItem? = null) {
        stop()
        meta = metaItem
        nextTarget = null
        baseline = null
        job = scope.launch {
            try {
                openAndPlay(req)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = PlayerState.Failed(req.title, e.message ?: "No se pudo abrir el stream.", mpv?.logFile)
                cleanup()
            }
        }
    }

    /** Cierra el reproductor y suelta el torrent. */
    fun stop() {
        job?.cancel()
        job = null
        saveLast()
        mpv?.quit()
        mpv = null
        pushSync(force = true)
        // Ya se subió: si no se olvida, más tarde se volvería a subir este avance viejo.
        current = null
        cleanup()
        _state.value = PlayerState.Idle
    }

    /**
     * Al cerrar la app: mpv se cierra ya (sin el servidor local ya no podría seguir) y se espera, como
     * mucho unos segundos, a que el avance quede guardado y subido a tu cuenta.
     */
    suspend fun shutdown() {
        job?.cancel()
        saveLast()
        mpv?.kill()
        mpv = null
        val upload = pushSync(force = true)
        current = null
        cleanup()
        withTimeoutOrNull(4_000) { upload?.join() }
        withTimeoutOrNull(2_000) { app.history.flush() }
    }

    /** Lo último que dijo mpv, antes de cerrarlo. */
    private fun saveLast() {
        val now = current ?: return
        val status = mpv?.readStatus() ?: return
        if (status.session == now.sessionId && !status.loading) saveProgress(now.request.target, status, force = true)
    }

    fun dismissError() {
        if (_state.value is PlayerState.Failed) _state.value = PlayerState.Idle
    }

    private suspend fun openAndPlay(req: PlaybackRequest) = coroutineScope {
        val title = req.title
        _state.value = PlayerState.Preparing(title, "Preparando…")
        if (!MpvProcess.isAvailable()) {
            throw IllegalStateException("No encontré el reproductor (mpv). Reinstala Streamio Cast.")
        }
        MpvProcess.cleanOldSessions()

        // Subtítulos en paralelo con el torrent: al abrir mpv ya están bajados.
        val subsDir = File(AppDirs.cache, "subs/${System.nanoTime()}")
        val subsJob = async { runCatching { prepareSubtitles(req, subsDir) }.getOrDefault(emptyList()) }
        val opened = openMedia(req)
        media = opened

        // Si el vídeo ya está listo y los subtítulos no, se esperan unos segundos más (no siempre).
        _state.update { if (it is PlayerState.Preparing) it.copy(message = "Bajando subtítulos…") else it }
        val inTime = withTimeoutOrNull(8_000) { subsJob.await() }
        val subs = inTime ?: emptyList()
        subsInSession = subs

        val entry = app.history.get(req.target.videoId)
        val resumeAt = resumePosition(entry) ?: 0L
        app.history.update(req.target) { it.copy(lastStream = req.toSaved(), hidden = false) }

        val session = buildSession(req, subs)
        val smooth = app.prefs.smoothness
        val extraPath = mutableListOf<File>()
        val args = mutableListOf<String>()
        args += "--fullscreen=${if (app.prefs.fullscreen) "yes" else "no"}"
        if (resumeAt > 0) args += "--start=+${resumeAt / 1000}"
        // Arranca cuando haya unos segundos descargados (el torrent va llegando).
        args += "--cache-pause-initial=yes"
        args += "--cache-pause-wait=${prefs.bufferSeconds.coerceIn(3, 120)}"
        audioLangs(entry?.audioLang)?.let { args += "--alang=$it" }
        subtitleLangs()?.let { args += "--slang=$it" }

        when (smooth) {
            Smoothness.OFF -> Unit
            Smoothness.SMOOTH -> {
                args += "--video-sync=display-resample"
                args += "--interpolation=yes"
                args += "--tscale=oversample"
            }
            Smoothness.AI -> {
                val rife = app.rife
                if (rife.isInstalled) {
                    val dir = File(AppDirs.cache, "rife").apply { mkdirs() }
                    val script = rife.writeScript(dir, lite = app.prefs.rifeLite)
                    // VapourSynth necesita los cuadros en la memoria del PC (decodificación con copia).
                    args += "--hwdec=d3d11va-copy"
                    args += "--vf-append=@rife:vapoursynth=file=[${script.absolutePath}]:buffered-frames=6:concurrent-frames=2"
                    extraPath += rife.vapourSynthDir
                } else {
                    // Sin el paquete: al menos el modo suave.
                    args += "--video-sync=display-resample"
                    args += "--interpolation=yes"
                }
            }
        }

        _state.value = PlayerState.Preparing(title, "Abriendo el reproductor…", media?.torrent?.let { app.torrents.stats(it) })
        val process = MpvProcess.launch(opened.url, session, args, extraPath)
        mpv = process
        val now = Current(req, session.id)
        current = now
        val nextInfo = launch { loadNextEpisodeInfo(now) }
        // Los subtítulos que no alcanzaron a bajar se agregan al menú cuando lleguen.
        val late = launch { if (inTime == null) addLateSubtitles(process, now, subsJob.await()) }
        monitor(process)
        nextInfo.cancel()
        late.cancel()
        subsJob.cancel()
    }

    private fun addLateSubtitles(process: MpvProcess, now: Current, subs: List<SessionSub>) {
        if (subs.isEmpty() || current !== now) return
        subsInSession = subs
        // El que se active ahora lo puso la app: no cuenta como elección tuya.
        baseline = null
        process.addSubtitles(buildSession(now.request, subs))
    }

    // --- Fuente del vídeo --------------------------------------------------------------

    private suspend fun openMedia(req: PlaybackRequest): OpenMedia {
        val hash = req.infoHash
        if (hash != null) {
            val stream = app.torrents.open(
                TorrentRequest(hash, req.fileIdx, req.filename, req.trackers, req.target.season, req.target.episode),
            ) { message -> _state.update { if (it is PlayerState.Preparing) it.copy(message = message) else it } }
            val path = app.server.register(stream, stream.fileName)
            return OpenMedia(app.server.localUrl(path), stream, path)
        }
        val url = req.url ?: throw IllegalStateException("Este stream no trae ni torrent ni enlace.")
        return OpenMedia(url, null, null)
    }

    private fun cleanup() {
        val m = media ?: return
        media = null
        release(m)
    }

    private fun release(m: OpenMedia) {
        m.serverPath?.let { runCatching { app.server.unregister(it) } }
        m.torrent?.let { runCatching { app.torrents.close(it) } }
    }

    // --- Subtítulos ------------------------------------------------------------------------

    /**
     * Pide la lista a los addons de subtítulos (o a OpenSubtitles) y baja unos pocos: los de tu
     * idioma, algunos en inglés y el que elegiste la vez pasada. mpv los muestra en su menú.
     */
    private suspend fun prepareSubtitles(req: PlaybackRequest, dir: File): List<SessionSub> {
        val list = app.subtitles.list(
            type = req.contentType,
            id = req.contentId,
            videoHash = req.videoHash,
            videoSize = req.videoSize,
            filename = req.filename,
            streamSubtitles = req.streamSubtitles,
        )
        if (list.isEmpty()) return emptyList()
        val saved = savedSubtitle(req)
        val pref = prefs.subtitleLang.takeIf { it != PlaybackPrefs.OFF }

        val picked = LinkedHashMap<String, ExternalSubtitle>()
        saved?.takeIf { it.kind == SavedSubtitle.EXTERNAL }?.url?.let { url ->
            list.firstOrNull { it.url == url }?.let { picked[it.url] = it }
        }
        val langs = listOfNotNull(pref, saved?.lang, "en").distinct()
        for (lang in langs) {
            list.filter { normalizeLang(it.lang) == lang }.take(if (lang == pref) 4 else 2).forEach { picked.putIfAbsent(it.url, it) }
        }
        if (picked.isEmpty()) return emptyList()

        dir.mkdirs()
        val chosenUrl = when {
            saved?.kind == SavedSubtitle.OFF -> null
            saved?.kind == SavedSubtitle.EXTERNAL -> saved.url?.takeIf { picked.containsKey(it) }
                ?: picked.values.firstOrNull { normalizeLang(it.lang) == saved.lang }?.url
            saved?.kind == SavedSubtitle.EMBEDDED -> null
            pref != null -> picked.values.firstOrNull { normalizeLang(it.lang) == pref }?.url
            else -> null
        }

        val counters = HashMap<String, Int>()
        val entries = picked.values.mapIndexed { index, sub -> index to sub }
        return coroutineScope {
            entries.map { (index, sub) ->
                async {
                    val cues = withTimeoutOrNull(12_000) { runCatching { app.subtitles.load(sub) }.getOrNull() }
                    if (cues.isNullOrEmpty()) return@async null
                    val file = File(dir, "sub-$index.srt")
                    withContext(Dispatchers.IO) { file.writeText(toSrt(cues)) }
                    file to sub
                }
            }.awaitAll().filterNotNull().map { (file, sub) ->
                val lang = normalizeLang(sub.lang)
                val n = (counters[lang ?: "?"] ?: 0) + 1
                counters[lang ?: "?"] = n
                val name = languageName(sub.lang, sub.label.takeIf { it.isNotBlank() })
                SessionSub(
                    file = file,
                    title = "$name $n · ${sub.source}",
                    lang = lang,
                    select = sub.url == chosenUrl,
                    url = sub.url,
                )
            }
        }
    }

    private fun savedSubtitle(req: PlaybackRequest): SavedSubtitle? =
        app.history.get(req.target.videoId)?.subtitle
            ?: app.history.lastForMeta(req.target.metaId)?.subtitle?.copy(url = null, offsetMs = 0)

    private fun buildSession(req: PlaybackRequest, subs: List<SessionSub>): MpvSession {
        val saved = savedSubtitle(req)
        val pref = prefs.subtitleLang.takeIf { it != PlaybackPrefs.OFF }
        val explicit = saved != null
        return MpvSession(
            title = req.title,
            subs = subs,
            // Elegido a mano antes: se respeta. Si no, como Stremio: subtítulos solo si el audio no
            // está en tu idioma.
            autoSubsUnlessAudio = if (!explicit && subs.any { it.select }) pref else null,
            embeddedSubLang = saved?.takeIf { it.kind == SavedSubtitle.EMBEDDED }?.lang,
            subsOff = saved?.kind == SavedSubtitle.OFF || (pref == null && !explicit),
            vsr = app.prefs.vsr,
            hdrDisplay = app.prefs.hdrDisplay,
            rtxHdr = app.prefs.rtxHdr,
            smooth = app.prefs.smoothness.name,
            aiVsr = app.prefs.vsr && app.prefs.aiWithVsr,
            sourceHdr = HDR_NAME.containsMatchIn(listOfNotNull(req.filename, req.title).joinToString(" ")),
            series = req.target.season != null,
        )
    }

    private fun audioLangs(saved: String?): String? {
        val pref = prefs.audioLang.takeIf { it != PlaybackPrefs.ORIGINAL }
        return listOfNotNull(saved, pref).flatMap { langCodes(it) }.distinct().joinToString(",").ifEmpty { null }
    }

    private fun subtitleLangs(): String? {
        val pref = prefs.subtitleLang.takeIf { it != PlaybackPrefs.OFF } ?: return null
        return langCodes(pref).joinToString(",")
    }

    /** "es" → "es,spa" (los archivos marcan el idioma con 2 o 3 letras). */
    private fun langCodes(lang: String): List<String> = when (lang.substringBefore('-')) {
        "es" -> listOf("es", "spa", "es-419", "es-ES")
        "en" -> listOf("en", "eng")
        "pt" -> listOf("pt", "por", "pt-BR")
        "fr" -> listOf("fr", "fre", "fra")
        "it" -> listOf("it", "ita")
        "de" -> listOf("de", "ger", "deu")
        "ja" -> listOf("ja", "jpn")
        else -> listOf(lang)
    }

    // --- Seguimiento -------------------------------------------------------------------------

    private suspend fun monitor(process: MpvProcess) = coroutineScope {
        var ticks = 0
        var opened = false
        var nextJob: Job? = null
        // Cada pedido de "siguiente" se atiende una vez; el paso automático, una vez por vídeo.
        var wantHandled = false
        var autoTriedFor: Current? = null
        while (isActive) {
            delay(1_000)
            val now = current ?: break
            val req = now.request
            // Un estado del vídeo anterior (mpv aún no lee la orden de cambiar) no cuenta.
            val status = process.readStatus()?.takeIf { it.session == now.sessionId }
            val stats = media?.torrent?.let { app.torrents.stats(it) }
            if (status != null && !status.loading) {
                opened = true
                saveProgress(req.target, status)
                rememberTracks(req.target, status)
            }
            if (status != null) {
                _state.value = PlayerState.Playing(
                    title = req.title,
                    stats = stats,
                    positionMs = status.positionMs,
                    durationMs = status.durationMs,
                    paused = status.paused,
                    notes = status.notes,
                    nextUp = nextTarget?.let { "T${it.season} E${it.episode} · ${it.episodeTitle ?: ""}" },
                    logFile = process.logFile,
                )
                val asked = status.wantNext && !wantHandled
                wantHandled = status.wantNext
                val auto = status.ended && app.prefs.autoNext && autoTriedFor !== now
                if (nextJob?.isActive != true) {
                    if (nextTarget != null && (asked || auto)) {
                        if (auto) autoTriedFor = now
                        saveProgress(req.target, status, force = true)
                        pushSync(force = true)
                        // Aparte: buscar el episodio puede tardar y mientras tanto se sigue guardando.
                        nextJob = launch { playNextInSameWindow(process, now) }
                    } else if (asked) {
                        // Pediste el siguiente pero no hay (último episodio o aún sin datos).
                        process.osd("No hay siguiente episodio disponible.", 4)
                    }
                }
            } else if (_state.value is PlayerState.Preparing) {
                _state.value = (_state.value as PlayerState.Preparing).copy(stats = stats)
            }
            if (++ticks % 120 == 0) pushSync()
            if (!process.isAlive || status?.quit == true) break
        }
        nextJob?.cancelAndJoin()
        // Cerraste mpv: se guarda y se suelta el torrent.
        saveLast()
        pushSync(force = true)
        val title = current?.request?.title.orEmpty()
        // El estado "quit" llega un instante antes de que mpv termine de cerrarse.
        for (i in 1..20) if (process.isAlive) delay(100)
        val code = process.exitCode ?: 0
        current = null
        cleanup()
        mpv = null
        _state.value = if (code != 0) {
            PlayerState.Failed(
                title,
                if (opened) "El reproductor se cerró por un error (código $code). Vuelve a abrirlo: sigue donde ibas." else
                    "El reproductor no pudo abrir este vídeo (código $code). Prueba con otro stream.",
                process.logFile,
            )
        } else {
            PlayerState.Idle
        }
    }

    /** Guarda dónde vas, como mucho cada 10 s (o ya mismo si pausas, termina o [force]). */
    private fun saveProgress(target: WatchTarget, s: MpvStatus, force: Boolean = false) {
        if (s.loading || s.positionMs < 5_000) return
        val now = System.currentTimeMillis()
        val before = app.history.get(target.videoId)
        // En pausa la posición no cambia: se escribe una sola vez.
        if (before?.positionMs == s.positionMs) return
        if (!force && !s.paused && !s.ended && now - lastSave < 10_000) return
        lastSave = now
        app.history.update(target) { it.withProgress(s.positionMs, s.durationMs) }
        if (isWatched(s.positionMs, s.durationMs)) {
            nextTarget?.let { next ->
                if (app.history.get(next.videoId) == null) app.history.update(next) { it.copy(upNext = true) }
            }
        }
    }

    /** Lo que elegiste en mpv (subtítulo y audio) se recuerda para este vídeo y la serie. */
    private fun rememberTracks(target: WatchTarget, s: MpvStatus) {
        val subtitle = when {
            s.subOff -> SavedSubtitle(kind = SavedSubtitle.OFF)
            s.subExternal -> {
                val sub = subsInSession.firstOrNull { it.file.absolutePath.equals(s.subFile, ignoreCase = true) }
                sub?.let { SavedSubtitle(kind = SavedSubtitle.EXTERNAL, lang = it.lang, url = it.url) }
            }
            else -> SavedSubtitle(kind = SavedSubtitle.EMBEDDED, lang = normalizeLang(s.subLang))
        }
        val audio = normalizeLang(s.audioLang)
        val first = baseline
        if (first == null) {
            // Lo que eligió mpv solo (con las preferencias): no se guarda como elección tuya.
            if (s.positionMs >= 3_000) baseline = subtitle to audio
            return
        }
        val changedSub = subtitle != null && subtitle != first.first
        val changedAudio = audio != null && audio != first.second
        if (!changedSub && !changedAudio) return
        baseline = subtitle to audio
        app.history.update(target) {
            it.copy(
                subtitle = if (changedSub) subtitle else it.subtitle,
                audioLang = if (changedAudio) audio else it.audioLang,
            )
        }
    }

    /** Sube a tu cuenta de Stremio dónde vas (cada 2 minutos y al cerrar). */
    private fun pushSync(force: Boolean = false): Job? {
        val req = current?.request ?: return null
        val now = System.currentTimeMillis()
        if (!force && now - lastPush < 20_000) return null
        val entry = app.history.get(req.target.videoId) ?: return null
        if (entry.positionMs < 5_000 && !entry.watched) return null
        lastPush = now
        val t = req.target
        return app.sync.push(
            ProgressInput(
                metaId = t.metaId,
                type = t.type,
                name = t.name,
                poster = t.poster,
                videoId = t.videoId,
                positionMs = entry.positionMs,
                durationMs = entry.durationMs,
                watched = entry.finished,
                nextVideoId = nextTarget?.videoId,
            ),
        )
    }

    // --- Siguiente episodio ------------------------------------------------------------------

    private suspend fun loadNextEpisodeInfo(now: Current) {
        val req = now.request
        if (req.target.season == null) return
        val m: MetaItem = meta
            ?: runCatching { app.repo.fetchMeta(req.target.type, req.target.metaId) }.getOrNull()?.also { meta = it }
            ?: return
        val next = nextEpisodeVideo(m.videos, req.target.videoId) ?: return
        // Si mientras tanto se pasó a otro episodio, este dato ya no sirve.
        if (current === now) nextTarget = watchTargetFor(m, next)
    }

    /** Busca el stream del siguiente episodio (mismo grupo de calidad) y lo carga en la misma ventana. */
    private suspend fun playNextInSameWindow(process: MpvProcess, now: Current) {
        val target = nextTarget ?: return
        process.osd("Cargando T${target.season} E${target.episode}…", 30)
        val outcome = runCatching { app.repo.fetchStreams(target.type, target.videoId) }.getOrNull()
        val sorted = outcome?.results?.sortedWith(pcStreamComparator()).orEmpty()
        val pick = pickNextStream(sorted, now.request.bingeGroup, StreamFilter.ALL)
        if (pick == null) {
            process.osd("No encontré streams para el siguiente episodio. Tecla N para intentar de nuevo.", 6)
            return
        }
        val nextReq = pick.toPlayback(target).copy(autoNext = true)
        var fresh: OpenMedia? = null
        try {
            val subsDir = File(AppDirs.cache, "subs/${System.nanoTime()}")
            val subs = coroutineScope {
                val subsJob = async { runCatching { prepareSubtitles(nextReq, subsDir) }.getOrDefault(emptyList()) }
                fresh = openMedia(nextReq)
                (withTimeoutOrNull(8_000) { subsJob.await() } ?: emptyList()).also { subsJob.cancel() }
            }
            app.history.update(nextReq.target) { it.copy(lastStream = nextReq.toSaved(), hidden = false) }
            val session = buildSession(nextReq, subs)
            val resumeAt = resumePosition(app.history.get(target.videoId)) ?: 0L
            coroutineContext.ensureActive()
            // Desde aquí todo es del episodio nuevo (sin pausas en medio: nadie ve el cambio a medias).
            val old = media
            val next = Current(nextReq, session.id)
            nextTarget = null
            baseline = null
            subsInSession = subs
            media = fresh
            fresh = null
            current = next
            process.load(media!!.url, session, resumeAt)
            // El anterior ya no se usa (si es el mismo pack de temporada, el motor lo reutiliza).
            old?.let { release(it) }
            loadNextEpisodeInfo(next)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            process.osd("No se pudo abrir el siguiente episodio: ${e.message}", 8)
        } finally {
            // Se canceló o falló antes de usarlo: no dejar el torrent abierto.
            fresh?.let { release(it) }
        }
    }
}

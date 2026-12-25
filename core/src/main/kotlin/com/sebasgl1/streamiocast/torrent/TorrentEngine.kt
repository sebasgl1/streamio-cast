package com.sebasgl1.streamiocast.torrent

import com.sebasgl1.streamiocast.stream.StreamSource
import com.sebasgl1.streamiocast.stream.mimeTypeFor
import com.sebasgl1.streamiocast.subtitles.HASH_CHUNK
import com.sebasgl1.streamiocast.subtitles.openSubtitlesHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.min

data class TorrentRequest(
    val infoHash: String,
    val fileIdx: Int?,
    val filename: String?,
    val trackers: List<String>,
    /** Temporada y episodio: para encontrar el archivo en un pack si el addon no dice cuál es. */
    val season: Int? = null,
    val episode: Int? = null,
)

data class TorrentStats(
    val peers: Int,
    val seeds: Int,
    /** Bytes por segundo. */
    val downloadRate: Long,
    /** 0..1 del archivo elegido. */
    val progress: Float,
)

/**
 * Motor de torrents (libtorrent vía libtorrent4j). Descarga solo el archivo elegido, en orden,
 * y prioriza con "deadlines" las piezas que el reproductor está pidiendo, así adelantar funciona.
 */
class TorrentEngine(
    workDir: File,
    private val posixDiskIo: Boolean = true,
    /** Cuánto pedir por adelantado de lo que se está leyendo. */
    private val readAheadBytes: Long = 16L * 1024 * 1024,
) {

    // Almacenamiento interno: el "externo" (Android/data) pasa por FUSE en muchos equipos
    // y ahí libtorrent puede fallar al escribir.
    private val saveDir = File(workDir, "torrents")
    private val session = SessionManager(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Cuántas reproducciones usan cada torrent. Los packs de temporada traen todos los episodios en
     * un mismo torrent: al pasar al siguiente, el torrent se reutiliza y no se debe borrar.
     */
    private val users = HashMap<String, Int>()

    private fun users(hash: String): Int = synchronized(users) { users[hash] ?: 0 }

    private fun ensureStarted() = synchronized(this) {
        if (!session.isRunning) {
            // Restos de una sesión anterior (la app se cerró a medias): fuera.
            saveDir.deleteRecursively()
            saveDir.mkdirs()
            // Disco "posix" en vez de archivos mapeados en memoria (mmap): la propia libtorrent4j
            // lo recomienda en Android, donde el mmap provoca cierres nativos en algunos equipos.
            session.start(SessionParams().apply { if (posixDiskIo) setPosixDiskIO() })
        }
    }

    suspend fun open(req: TorrentRequest, onProgress: (String) -> Unit): TorrentStream =
        withContext(Dispatchers.IO) {
            onProgress("Iniciando el motor de torrents…")
            ensureStarted()

            val hash = req.infoHash.lowercase()
            val sha1 = Sha1Hash.parseHex(hash)
            var returned = false
            // Se marca en uso de una vez: si el episodio anterior (mismo pack) se está cerrando,
            // así no borra el torrent que se va a reutilizar.
            synchronized(users) { users[hash] = (users[hash] ?: 0) + 1 }
            try {
                session.download(buildMagnet(hash, req.trackers), saveDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                onProgress("Buscando peers…")

                var handle: TorrentHandle? = null
                val started = System.currentTimeMillis()
                while (true) {
                    ensureActive()
                    if (handle == null) handle = session.find(sha1)
                    val h = handle
                    if (h != null && h.isValid) {
                        val status = h.status()
                        if (status.hasMetadata()) break
                        onProgress("Descargando datos del torrent… ${status.numPeers()} peers")
                    }
                    if (System.currentTimeMillis() - started > METADATA_TIMEOUT_MS) {
                        throw IOException("No se encontraron peers para este torrent. Prueba con otro stream.")
                    }
                    delay(500)
                }

                val h = handle ?: throw IOException("El torrent desapareció")
                val info = h.torrentFile() ?: throw IOException("El torrent no tiene metadatos")
                val files = info.files()
                val count = files.numFiles()
                val names = (0 until count).map { files.fileName(it) }
                val sizes = (0 until count).map { files.fileSize(it) }
                val index = pickFile(names, sizes, req.fileIdx, req.filename, req.season, req.episode)
                    ?: throw IOException("El torrent no tiene archivos de vídeo")

                // ¿Cabe? El torrent termina ocupando el vídeo entero mientras lo ves.
                val fileSize = files.fileSize(index)
                val free = saveDir.usableSpace
                if (!hasRoomFor(fileSize, free)) {
                    throw IOException(
                        "No hay espacio suficiente: el vídeo pesa ${formatBytes(fileSize)} y solo " +
                            "quedan ${formatBytes(free)} libres. Libera espacio o elige un stream más liviano.",
                    )
                }

                // Torrent reutilizado: fuera las urgencias que dejó el archivo anterior.
                h.clearPieceDeadlines()
                // Solo el archivo elegido; los demás (muestras, subtítulos, .nfo) se ignoran.
                // Prioridad normal, NO la máxima: con la máxima libtorrent ignora la descarga en orden
                // y baja piezas sueltas de todo el archivo (95 % bajado y aún con huecos al principio).
                h.prioritizeFiles(Array(count) { if (it == index) Priority.DEFAULT else Priority.IGNORE })

                val span = PieceSpan(files.fileOffset(index), files.fileSize(index), info.pieceLength())
                // Principio y final primero: los reproductores leen ahí la cabecera y el índice.
                for (p in span.firstPiece..min(span.lastPiece, span.firstPiece + 1)) h.setPieceDeadline(p, 500)
                h.setPieceDeadline(span.lastPiece, 1500)

                val file = File(files.filePath(index, saveDir.absolutePath))
                onProgress("Cargando el vídeo…")
                returned = true
                TorrentStream(h, file, span, mimeTypeFor(names[index]), names[index], hash, readAheadBytes)
            } finally {
                if (!returned) {
                    val left = synchronized(users) {
                        val n = (users[hash] ?: 1) - 1
                        if (n <= 0) users.remove(hash) else users[hash] = n
                        n
                    }
                    if (left <= 0) discard(sha1)
                }
            }
        }

    fun stats(stream: TorrentStream): TorrentStats? = runCatching {
        val h = stream.handle
        if (!h.isValid) return null
        val st = h.status()
        TorrentStats(
            peers = st.numPeers(),
            seeds = st.numSeeds(),
            downloadRate = st.downloadPayloadRate().toLong(),
            progress = st.progress(),
        )
    }.getOrNull()

    /** Detiene el torrent y borra lo descargado (no queremos llenar el celular). */
    fun close(stream: TorrentStream) {
        stream.close()
        synchronized(users) {
            val n = (users[stream.hash] ?: 1) - 1
            if (n <= 0) users.remove(stream.hash) else users[stream.hash] = n
        }
        scope.launch {
            // Da tiempo a que los hilos del servidor que aún leen vean "cerrado" y salgan
            // antes de destruir el torrent. Si otra reproducción lo tomó (pack), se deja.
            delay(2_000)
            if (users(stream.hash) > 0) return@launch
            runCatching {
                if (stream.handle.isValid) session.remove(stream.handle, SessionHandle.DELETE_FILES)
            }
        }
    }

    private fun discard(sha1: Sha1Hash) {
        runCatching { session.find(sha1)?.let { session.remove(it, SessionHandle.DELETE_FILES) } }
    }

    companion object {
        private const val METADATA_TIMEOUT_MS = 90_000L
    }
}

/** El archivo del torrent visto como algo que el servidor HTTP puede servir mientras descarga. */
class TorrentStream internal constructor(
    internal val handle: TorrentHandle,
    private val file: File,
    private val span: PieceSpan,
    override val mimeType: String,
    val fileName: String,
    internal val hash: String,
    readAheadBytes: Long,
) : StreamSource {

    override val length: Long
        get() = span.fileLength

    @Volatile
    private var closed = false

    @Volatile
    private var lastPrefetch = -1

    private var channel: FileChannel? = null

    /** Piezas a pedir por adelantado (16 MB en el celular). */
    private val window = (readAheadBytes / span.pieceLength).toInt().coerceIn(4, 48)

    override fun read(position: Long, buffer: ByteArray, offset: Int, len: Int, isCancelled: () -> Boolean): Int {
        if (position >= length) return -1
        val piece = span.pieceAt(position)
        awaitPiece(piece, isCancelled)

        val max = min(len.toLong(), span.bytesLeftInPiece(position)).toInt()
        var attempts = 0
        while (true) {
            val n = readFile(position, buffer, offset, max)
            if (n > 0) return n
            if (closed || isCancelled()) throw InterruptedIOException("Lectura cancelada")
            if (++attempts > 50) throw IOException("No se pudo leer el archivo descargado")
            Thread.sleep(100)
        }
    }

    private fun awaitPiece(piece: Int, isCancelled: () -> Boolean) {
        ensureOpen()
        if (piece != lastPrefetch) {
            val previous = lastPrefetch
            lastPrefetch = piece
            // Salto lejos (adelantaste o retomaste): las urgencias de la zona anterior ya no sirven
            // y le quitarían velocidad a la nueva.
            if (previous >= 0 && (piece < previous || piece > previous + window)) dropUrgencies(previous)
            prefetch(piece)
        }
        val limit = System.currentTimeMillis() + WAIT_LIMIT_MS
        var nextNudge = System.currentTimeMillis() + NUDGE_MS
        while (true) {
            ensureOpen()
            if (handle.havePiece(piece)) return
            if (isCancelled()) throw InterruptedIOException("Lectura cancelada")
            val now = System.currentTimeMillis()
            if (now > limit) throw SocketTimeoutException("La pieza $piece no llegó a tiempo")
            if (now >= nextNudge) {
                // Otro lector (el TV suele abrir dos conexiones) pudo borrar la urgencia: se renueva.
                nextNudge = now + NUDGE_MS
                prefetch(piece)
            }
            Thread.sleep(150)
        }
    }

    /** Nunca llamar a libtorrent sobre un torrent que ya se cerró. */
    private fun ensureOpen() {
        if (closed || !handle.isValid) throw InterruptedIOException("El torrent ya se cerró")
    }

    /**
     * Quita las urgencias de la zona que se dejó de leer. libtorrent deja esas piezas con la prioridad
     * más baja (llegarían de últimas, aunque sean el principio del vídeo): se les devuelve la normal.
     */
    private fun dropUrgencies(from: Int) {
        handle.clearPieceDeadlines()
        val zones = listOf(span.firstPiece..span.firstPiece + 1, span.lastPiece..span.lastPiece, from until from + window)
        for (p in zones.flatten().distinct()) {
            if (p in span.firstPiece..span.lastPiece && !handle.havePiece(p)) handle.piecePriority(p, Priority.DEFAULT)
        }
    }

    /** Marca con urgencia creciente las piezas siguientes a la que se está leyendo. */
    private fun prefetch(from: Int) {
        val to = min(span.lastPiece, from + window - 1)
        var k = 0
        for (p in from..to) {
            if (!handle.havePiece(p)) handle.setPieceDeadline(p, 1000 + k * 250)
            k++
        }
    }

    private fun readFile(position: Long, buffer: ByteArray, offset: Int, len: Int): Int {
        val ch = synchronized(this) {
            channel ?: if (file.exists()) RandomAccessFile(file, "r").channel.also { channel = it } else null
        } ?: return 0
        return ch.read(ByteBuffer.wrap(buffer, offset, len), position).coerceAtLeast(0)
    }

    /**
     * Hash de OpenSubtitles del archivo (para subtítulos sincronizados). Bloquea hasta tener el
     * principio y el final del archivo; se cancela interrumpiendo el hilo.
     */
    fun computeSubtitleHash(): String? {
        if (length < HASH_CHUNK) return null
        val head = readFully(0, HASH_CHUNK)
        val tail = readFully(length - HASH_CHUNK, HASH_CHUNK)
        return openSubtitlesHash(length, head, tail)
    }

    private fun readFully(position: Long, size: Int): ByteArray {
        val out = ByteArray(size)
        var done = 0
        while (done < size) {
            val n = read(position + done, out, done, size - done) { Thread.currentThread().isInterrupted }
            if (n <= 0) throw IOException("Fin inesperado del archivo")
            done += n
        }
        return out
    }

    fun close() {
        closed = true
        synchronized(this) {
            runCatching { channel?.close() }
            channel = null
        }
    }

    companion object {
        private const val WAIT_LIMIT_MS = 180_000L
        private const val NUDGE_MS = 3_000L
    }
}

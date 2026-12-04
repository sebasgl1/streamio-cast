package com.sebasgl1.streamiocast.player

import com.sebasgl1.streamiocast.data.StreamResult
import com.sebasgl1.streamiocast.data.SubtitleItem
import com.sebasgl1.streamiocast.history.WatchTarget

/** Lo que se va a reproducir: un torrent (infoHash) o un enlace directo (url). */
data class PlaybackRequest(
    val target: WatchTarget,
    val infoHash: String?,
    val fileIdx: Int?,
    val url: String?,
    val filename: String?,
    val trackers: List<String>,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    val streamSubtitles: List<SubtitleItem> = emptyList(),
    /** Grupo del stream ("torrentio|1080p|WEB-DL"): para elegir el del siguiente episodio. */
    val bingeGroup: String? = null,
    /** Lo abrió el paso automático al siguiente episodio (no espera a que le des reproducir). */
    val autoNext: Boolean = false,
    /** El episodio anterior se estaba convirtiendo en el celular: este sigue igual, sin preguntar. */
    val autoConvert: Boolean = false,
) {
    val title: String
        get() = target.displayTitle

    /** Tipo e id del vídeo, para pedir subtítulos ("series", "tt0944947:1:1"). */
    val contentType: String
        get() = target.type

    val contentId: String
        get() = target.videoId
}

fun StreamResult.toPlayback(target: WatchTarget) = PlaybackRequest(
    target = target,
    infoHash = stream.infoHash,
    fileIdx = stream.fileIdx,
    url = stream.url,
    filename = stream.behaviorHints?.filename,
    trackers = stream.sources.filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") },
    videoHash = stream.behaviorHints?.videoHash,
    videoSize = stream.behaviorHints?.videoSize,
    streamSubtitles = stream.subtitles,
    bingeGroup = stream.behaviorHints?.bingeGroup,
)

fun PlaybackRequest.toSaved() = com.sebasgl1.streamiocast.history.SavedStream(
    infoHash = infoHash,
    fileIdx = fileIdx,
    url = url,
    filename = filename,
    trackers = trackers,
    videoHash = videoHash,
    videoSize = videoSize,
    bingeGroup = bingeGroup,
)

/** Retomar con el mismo stream con el que lo venías viendo (sin pasar por la lista). */
fun com.sebasgl1.streamiocast.history.WatchEntry.resumeRequest(): PlaybackRequest? {
    val s = lastStream ?: return null
    if (s.infoHash == null && s.url == null) return null
    return PlaybackRequest(
        target = target,
        infoHash = s.infoHash,
        fileIdx = s.fileIdx,
        url = s.url,
        filename = s.filename,
        trackers = s.trackers,
        videoHash = s.videoHash,
        videoSize = s.videoSize,
        bingeGroup = s.bingeGroup,
    )
}

/** ¿Es el mismo stream (mismo torrent y archivo, o mismo enlace)? */
fun PlaybackRequest.sameStreamAs(other: PlaybackRequest): Boolean =
    target.videoId == other.target.videoId &&
        infoHash?.lowercase() == other.infoHash?.lowercase() &&
        fileIdx == other.fileIdx &&
        url == other.url
